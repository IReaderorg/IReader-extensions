package ireader.testserver

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable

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
    val scanner = SourceScanner(workspace)
    val watcher = workspace.watcher
    monitor.subscribe(ApplicationStopped) { workspace.close() }
    routing {
        webRoutes()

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

            sourceRoutes(sourceManager)
        }
    }
}

private fun ServerWorkspace.resolve(call: ApplicationCall) = find(
    call.request.queryParameters["target"], call.parameters["name"], call.request.queryParameters["lang"]
)

private suspend fun ApplicationCall.unknownTarget() = respond(
    HttpStatusCode.BadRequest, ApiError("Invalid", "Choose a registered source and language or a unique target")
)
