package ireader.testserver

import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.response.*
import ireader.core.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--check-catalog") {
        require(args.size == 2) { "Usage: --check-catalog <directory>" }
        checkCatalog(java.io.File(args[1]))
        return
    }
    LogCapture.initialize()
    Log.enableVerboseLogging()
    val port = (System.getenv("IREADER_TEST_PORT") ?: "8080").toInt()
    require(port in 1..65535) { "IREADER_TEST_PORT must be between 1 and 65535" }
    val workspace = ServerWorkspace()
    val summary = workspace.scan()
    println("Loaded ${summary.total} / ${workspace.targets.size} registered targets")
    summary.failures.forEach { System.err.println(it) }
    println("IReader Source Test Server http://127.0.0.1:$port")
    embeddedServer(Netty, port = port, host = "127.0.0.1") {
        configurePlugins()
        configureRouting(workspace)
    }.start(wait = true)
}

fun Application.configurePlugins() {
    install(ContentNegotiation) {
        json(Json { encodeDefaults = true })
    }
    // This local tool can run Gradle. Reject requests from other web pages, including cross-site forms.
    intercept(ApplicationCallPipeline.Plugins) {
        val host = call.request.headers[HttpHeaders.Host] ?: "localhost"
        val origin = call.request.headers[HttpHeaders.Origin]
        if (host.substringBefore(':') !in setOf("localhost", "127.0.0.1") ||
            (origin != null && origin != "http://$host") ||
            call.request.headers["Sec-Fetch-Site"] == "cross-site") {
            call.respond(HttpStatusCode.Forbidden, ApiError("Forbidden", "Local requests only"))
            finish()
        }
    }
    install(StatusPages) {
        exception<Throwable> { call, cause ->
            if (cause is CancellationException || (cause !is Exception && cause !is LinkageError)) throw cause
            call.respond(
                HttpStatusCode.InternalServerError,
                ApiError(cause.javaClass.simpleName, redact(cause.message ?: "Request failed").take(512))
            )
        }
    }
}
