package ireader.testserver

import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import ireader.core.source.CatalogSource
import ireader.core.source.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.measureTimedValue

private class BadRequest(message: String) : IllegalArgumentException(message)

/** Source keys can be relative paths, identifiers or absolute URLs. Keep them opaque. */
private fun RoutingCall.key(): String = request.queryParameters["url"]
    ?.takeIf { it.isNotBlank() } ?: throw BadRequest("A nonempty book or chapter key is required.")

private fun RoutingCall.query() = request.queryParameters["q"].orEmpty().trim().also {
    if (it.length > 512) throw BadRequest("Use a search query of at most 512 characters.")
}

private fun RoutingCall.page(): Int {
    val raw = request.queryParameters["page"] ?: return 1
    return raw.toIntOrNull()?.takeIf { it > 0 } ?: throw BadRequest("Page must be a positive integer.")
}

private suspend inline fun <reified T : Any> RoutingContext.respondFrom(
    manager: SourceManager,
    timeout: Long = 45_000L,
    crossinline work: suspend (CatalogSource) -> T
) {
    val id = call.parameters["id"]?.toLongOrNull()
        ?: return call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", "Invalid source ID"))
    val source = manager.getSource(id)
        ?: return call.respond(HttpStatusCode.NotFound, ApiError("NotFound", "Source not loaded"))
    val result = try {
        withTimeoutOrNull(timeout) { withContext(Dispatchers.IO) { work(source) } }
            ?: throw CheckIssue("timeout", "The request timed out.")
    } catch (error: BadRequest) {
        return call.respond(HttpStatusCode.BadRequest, ApiError("Invalid", error.message.orEmpty()))
    } catch (error: Throwable) {
        val problem = failureOf(error)
        val status = when (problem.status) {
            "timeout" -> HttpStatusCode.GatewayTimeout
            "rate_limited" -> HttpStatusCode.TooManyRequests
            "unsupported" -> HttpStatusCode.NotImplemented
            else -> HttpStatusCode.BadGateway
        }
        return call.respond(status, ApiError(problem.status, problem.message.orEmpty()))
    }
    call.respond(result)
}

internal fun Route.sourceRoutes(manager: SourceManager) {
    route("/sources/{id}") {
        get { respondFrom(manager) { manager.getSourceInfo(it) } }
        get("/search") {
            respondFrom(manager) { source ->
                val query = call.query()
                val page = call.page()
                val (result, duration) = measureTimedValue {
                    if (query.isNotBlank()) {
                        source.getMangaList(listOf(Filter.Title().apply { value = query }), page)
                    } else {
                        val listings = source.getListings()
                        val selected = call.request.queryParameters["listing"]
                        val listing = if (selected == null) listings.firstOrNull()
                        else listings.firstOrNull { it.name == selected } ?: throw BadRequest("Unknown listing")
                        source.getMangaList(listing, page)
                    }
                }
                SearchResponse(source.name, query, page, result.hasNextPage,
                    result.mangas.map { it.toResult() }, duration.inWholeMilliseconds)
            }
        }
        get("/details") {
            respondFrom(manager) { source ->
                val url = call.key()
                val (details, duration) = measureTimedValue {
                    source.getMangaDetails(MangaInfo(key = url, title = ""), emptyList())
                }
                DetailsResponse(source.name, url, details.toResult(), duration.inWholeMilliseconds)
            }
        }
        get("/chapters") {
            respondFrom(manager) { source ->
                val url = call.key()
                val html = call.request.queryParameters["html"].orEmpty()
                val commands = if (html.isNotBlank()) listOf(Command.Chapter.Fetch(html = html)) else emptyList()
                val (chapters, duration) = measureTimedValue {
                    source.getChapterList(MangaInfo(key = url, title = ""), commands)
                }
                ChaptersResponse(source.name, url, chapters.map { it.toResult() }, duration.inWholeMilliseconds)
            }
        }
        get("/content") {
            respondFrom(manager) { source ->
                val url = call.key()
                val html = call.request.queryParameters["html"].orEmpty()
                val commands = if (html.isNotBlank()) listOf(Command.Content.Fetch(html = html)) else emptyList()
                val (pages, duration) = measureTimedValue {
                    source.getPageList(ChapterInfo(key = url, name = ""), commands)
                }
                val content = ContentResult(
                    content = pages.filterIsInstance<Text>().map { it.text }.filter { it.isNotBlank() },
                    images = pages.filterIsInstance<ImageUrl>().map { it.url }.filter { it.isNotBlank() },
                    embeddedImages = pages.count { it is ImageBase64 && it.data.isNotBlank() },
                )
                ContentResponse(source.name, url, content, duration.inWholeMilliseconds)
            }
        }
        get("/test") {
            respondFrom(manager, timeout = 160_000L) { source -> runSourceChecks(source, call.query()) }
        }
    }
}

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
    number = number.takeIf { it.isFinite() } ?: -1f,
    dateUpload = dateUpload,
    scanlator = scanlator
)
