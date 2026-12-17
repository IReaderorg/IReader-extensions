package ireader.testserver

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import ireader.core.source.model.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlin.system.measureTimeMillis

@Serializable
private data class ActionResult(
    val message: String,
    val success: Boolean = true,
    val watching: Boolean? = null,
    val available: Boolean? = null,
    val source: SourceInfo? = null,
)

fun Application.configureRouting(workspace: ServerWorkspace = ServerWorkspace()) {
    val sourceManager = workspace.manager
    val scanner = SourceScanner()
    val watcher = workspace.watcher
    monitor.subscribe(ApplicationStopped) { workspace.close() }
    configureMockServer(sourceManager)
    routing {
        get("/") { call.respondText(getIndexHtml(), ContentType.Text.Html) }

        route("/api") {
            get("/sources") {
                call.respond(sourceManager.getAllSources().map(sourceManager::getSourceInfo))
            }
            get("/targets") { call.respond(withContext(Dispatchers.IO) { workspace.inventory() }) }
            get("/available-sources") { call.respond(withContext(Dispatchers.IO) { scanner.scanAvailableSources() }) }
            get("/source-files") { call.respond(withContext(Dispatchers.IO) { scanner.scanSourceFiles() }) }
            get("/dex2jar-status") {
                call.respond(ActionResult("dex2jar available", available = true))
            }
            get("/logs") {
                val raw = call.request.queryParameters["limit"]
                val limit = if (raw == null) 100 else raw.toIntOrNull()
                if (limit == null || limit !in 1..500) {
                    return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Limit must be 1 to 500"))
                }
                call.respond(LogCapture.getLogs(call.request.queryParameters["level"], limit))
            }
            post("/logs/clear") {
                LogCapture.clearLogs()
                call.respond(ActionResult("Logs cleared"))
            }
            post("/reload") { call.respond(withContext(Dispatchers.IO) { workspace.scan() }) }
            post("/reload-all") { call.respond(withContext(Dispatchers.IO) { workspace.scan(force = true) }) }
            post("/reload/{name}") {
                val target = workspace.resolve(call) ?: return@post call.unknownTarget()
                val source = withContext(Dispatchers.IO) { workspace.reload(target) }
                call.respond(ActionResult("Reloaded ${source.name}", source = sourceManager.getSourceInfo(source)))
            }
            post("/build/{name}") {
                val target = workspace.resolve(call) ?: return@post call.unknownTarget()
                call.respond(HttpStatusCode.Accepted, workspace.builds.start(target))
            }
            get("/builds") { call.respond(workspace.builds.recent()) }
            get("/builds/{id}") {
                val job = workspace.builds.status(call.parameters["id"].orEmpty())
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Build not found"))
                call.respond(job)
            }
            post("/builds/{id}/cancel") {
                if (!workspace.builds.cancel(call.parameters["id"].orEmpty())) {
                    return@post call.respond(HttpStatusCode.Conflict, ApiError("Inactive", "Build is not running"))
                }
                call.respond(ActionResult("Cancellation requested"))
            }
            post("/watch/start") {
                watcher.startWatching()
                call.respond(ActionResult("Watching for changes", watching = watcher.isWatching))
            }
            post("/watch/stop") {
                watcher.stopWatching()
                call.respond(ActionResult("Stopped watching", watching = false))
            }
            get("/watch/status") {
                call.respond(ActionResult(if (watcher.isWatching) "Watching" else "Stopped", watching = watcher.isWatching))
            }

            // Get source info
            get("/sources/{id}") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Invalid source ID"))

                val source = sourceManager.getSource(id)
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Source not found"))

                call.respond(sourceManager.getSourceInfo(source))
            }

            // Search/Browse
            get("/sources/{id}/search") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Invalid source ID"))

                val source = sourceManager.getSource(id)
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Source not found"))

                val query = call.request.queryParameters["q"] ?: ""
                val page = call.request.queryParameters["page"]?.toIntOrNull() ?: 1

                var result: MangasPageInfo
                val timing = measureTimeMillis {
                    result = if (query.isNotBlank()) {
                        val filters = listOf(Filter.Title().apply { value = query })
                        source.getMangaList(filters, page)
                    } else {
                        val listing = source.getListings().firstOrNull()
                        source.getMangaList(listing, page)
                    }
                }

                call.respond(SearchResponse(
                    source = source.name,
                    query = query,
                    page = page,
                    hasNextPage = result.hasNextPage,
                    results = result.mangas.map { it.toResult() },
                    timing = timing
                ))
            }

            // Get manga details
            get("/sources/{id}/details") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Invalid source ID"))

                val source = sourceManager.getSource(id)
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Source not found"))

                val url = call.request.queryParameters["url"]
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "URL parameter required"))

                var manga: MangaInfo
                val timing = measureTimeMillis {
                    manga = source.getMangaDetails(MangaInfo(key = url, title = ""), emptyList())
                }

                call.respond(DetailsResponse(
                    source = source.name,
                    url = url,
                    manga = manga.toResult(),
                    timing = timing
                ))
            }

            // Get chapters
            get("/sources/{id}/chapters") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Invalid source ID"))

                val source = sourceManager.getSource(id)
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Source not found"))

                val url = call.request.queryParameters["url"]
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "URL parameter required"))

                val html = call.request.queryParameters["html"] ?: ""

                val commands = if (html.isNotBlank()) {
                    listOf(Command.Chapter.Fetch(html = html))
                } else {
                    emptyList()
                }

                var chapters: List<ChapterInfo>
                val timing = measureTimeMillis {
                    chapters = source.getChapterList(MangaInfo(key = url, title = ""), commands)
                }

                call.respond(ChaptersResponse(
                    source = source.name,
                    url = url,
                    chapters = chapters.map { it.toResult() },
                    timing = timing
                ))
            }

            // Get chapter content
            get("/sources/{id}/content") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Invalid source ID"))

                val source = sourceManager.getSource(id)
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Source not found"))

                val url = call.request.queryParameters["url"]
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "URL parameter required"))

                val html = call.request.queryParameters["html"] ?: ""

                val commands = if (html.isNotBlank()) {
                    listOf(Command.Content.Fetch(html = html))
                } else {
                    emptyList()
                }

                var pages: List<Page>
                val timing = measureTimeMillis {
                    pages = source.getPageList(ChapterInfo(key = url, name = ""), commands)
                }

                val content = pages.mapNotNull { page ->
                    when (page) {
                        is Text -> page.text
                        else -> null
                    }
                }

                call.respond(ContentResponse(
                    source = source.name,
                    url = url,
                    content = ContentResult(content = content),
                    timing = timing
                ))
            }

            // Run test suite for a source
            get("/sources/{id}/test") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Invalid source ID"))

                val source = sourceManager.getSource(id)
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Source not found"))

                val tests = mutableListOf<TestResult>()

                // Test 1: Browse/Latest
                tests.add(runTest("Browse Latest") {
                    val listing = source.getListings().firstOrNull()
                    val result = source.getMangaList(listing, 1)
                    val count = result.mangas.size
                    if (count == 0) throw Exception("No manga found - source may be broken")
                    "Found $count manga(s), hasNextPage: ${result.hasNextPage}"
                })

                // Test 2: Search (if supported)
                if (source.getFilters().any { it is Filter.Title }) {
                    tests.add(runTest("Search") {
                        val filters = listOf(Filter.Title().apply { value = "test" })
                        val result = source.getMangaList(filters, 1)
                        "Found ${result.mangas.size} result(s)"
                    })
                }

                // Test 3: Get details (if browse returned results)
                val firstManga = try {
                    val listing = source.getListings().firstOrNull()
                    source.getMangaList(listing, 1).mangas.firstOrNull()
                } catch (e: Exception) { null }

                if (firstManga != null) {
                    tests.add(runTest("Get Details") {
                        val details = source.getMangaDetails(firstManga, emptyList())
                        if (details.title.isBlank()) throw Exception("Title is empty")
                        "Title: ${details.title}, Author: ${details.author}"
                    })

                    // Test 4: Get chapters
                    val chapters = try {
                        source.getChapterList(firstManga, emptyList())
                    } catch (e: Exception) { emptyList() }

                    tests.add(runTest("Get Chapters") {
                        if (chapters.isEmpty()) throw Exception("No chapters found - source may be broken")
                        if (chapters.size < 3) throw Exception("Only ${chapters.size} chapters found - likely insufficient data")
                        "Found ${chapters.size} chapter(s)"
                    })

                    // Test 5: Get content (if chapters exist)
                    val firstChapter = chapters.firstOrNull()

                    if (firstChapter != null) {
                        tests.add(runTest("Get Content") {
                            val pages = source.getPageList(firstChapter, emptyList())
                            val textPages = pages.filterIsInstance<Text>()
                            val textCount = textPages.size
                            if (textCount == 0) throw Exception("No text content found - source may require JavaScript or be broken")
                            val totalChars = textPages.sumOf { it.text.length }
                            if (totalChars < 50) throw Exception("Content too short ($totalChars chars) - likely not actual content")
                            "Found $textCount paragraphs, $totalChars characters"
                        })
                    }
                }

                call.respond(SourceTestSuite(source = source.name, tests = tests))
            }
        }
    }
}

private suspend fun runTest(name: String, block: suspend () -> String): TestResult {
    return try {
        var data: String
        val timing = measureTimeMillis {
            data = block()
        }
        TestResult(success = true, message = name, timing = timing, data = data)
    } catch (e: Exception) {
        TestResult(success = false, message = "$name: ${e.message}", timing = 0)
    }
}

// Extension functions to convert models
private fun MangaInfo.toResult() = MangaResult(
    key = key,
    title = title,
    cover = cover,
    author = author,
    description = description,
    genres = genres,
    status = when (status) {
        MangaInfo.ONGOING -> "Ongoing"
        MangaInfo.COMPLETED -> "Completed"
        MangaInfo.LICENSED -> "Licensed"
        MangaInfo.CANCELLED -> "Cancelled"
        MangaInfo.ON_HIATUS -> "On Hiatus"
        else -> "Unknown"
    }
)

private fun ChapterInfo.toResult() = ChapterResult(
    key = key,
    name = name,
    number = number,
    dateUpload = dateUpload,
    scanlator = scanlator
)

private fun ServerWorkspace.resolve(call: ApplicationCall) = find(
    call.request.queryParameters["target"], call.parameters["name"], call.request.queryParameters["lang"]
)

private suspend fun ApplicationCall.unknownTarget() = respond(
    HttpStatusCode.BadRequest, ApiError("Invalid", "Choose a registered source and language or a unique target")
)
