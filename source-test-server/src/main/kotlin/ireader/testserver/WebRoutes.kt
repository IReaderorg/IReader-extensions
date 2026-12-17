package ireader.testserver

import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

/** A fixed allowlist keeps the local server independent of checkout and working directory. */
internal fun Routing.webRoutes() {
    fun asset(name: String) = checkNotNull(BuildTarget::class.java.getResource("/web/$name")) {
        "Missing bundled tester resource $name"
    }.readBytes()

    val html = asset("index.html")
    for (path in listOf("/", "/browse", "/browse/", "/browse/{sourceId}", "/browse/{sourceId}/search",
        "/browse/{sourceId}/novel", "/browse/{sourceId}/read")) {
        get(path) {
            call.response.header("Content-Security-Policy",
                "default-src 'self'; img-src 'self' https: http: data:; object-src 'none'; " +
                    "base-uri 'none'; frame-ancestors 'none'; form-action 'self'")
            call.response.header("Referrer-Policy", "no-referrer")
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondBytes(html, ContentType.Text.Html.withCharset(Charsets.UTF_8))
        }
    }

    for (name in listOf("styles.css", "app.js", "ui.js", "checks.js", "logs.js", "reader.js", "mark.svg")) {
        val bytes = asset(name)
        val type = when (name.substringAfterLast('.')) {
            "css" -> ContentType.Text.CSS
            "svg" -> ContentType.parse("image/svg+xml")
            else -> ContentType.parse("text/javascript")
        }
        get("/assets/$name") {
            call.response.header("X-Content-Type-Options", "nosniff")
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.respondBytes(bytes, type.withCharset(Charsets.UTF_8))
        }
    }
}
