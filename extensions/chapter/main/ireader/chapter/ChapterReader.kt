package ireader.chapter

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.plugins.ResponseException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import ireader.core.http.BrowserEngineInterface
import ireader.core.source.model.Command
import ireader.core.source.model.Page
import ireader.core.source.model.Text
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Opt-in for chapter pages with a known HTML reader. Only browser loads are serialized. */
internal class ChapterReader(
    private val site: String,
    private val browserLock: Mutex = Mutex(),
    private val browser: () -> BrowserEngineInterface,
) {
    suspend fun read(
        url: String,
        commands: List<Command<*>>,
        selector: String,
        request: suspend () -> HttpResponse,
        parse: (Document) -> List<Page>,
    ): List<Page> {
        fun pages(html: String): List<Page> {
            if (html.isBlank()) return emptyList()
            val doc = Ksoup.parse(html, url)
            doc.select("script, style, noscript, [aria-busy=true]").remove()
            return parse(doc)
        }

        // A captured page can contain user-visible text missing from the guest response.
        // Even an incomplete manual capture must never trigger a second request.
        commands.filterIsInstance<Command.Content.Fetch>().firstOrNull { it.html.isNotBlank() }?.let {
            return pages(it.html)
        }

        val html = try {
            requestHtml(request)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }
        if (html != null) {
            val direct = pages(html)
            if (direct.isNotEmpty()) return direct
        }

        // Never send a stale or third-party link to the app's signed-in browser.
        check(url.startsWith("$site/")) { "Open this chapter manually in WebView" }
        val rendered = browserLock.withLock {
            val engine = browser()
            check(engine.isAvailable()) { "This chapter needs a JavaScript-enabled WebView" }
            val result = engine.fetch(url, selector = selector)
            check(result.isSuccess) { "Could not load the chapter in WebView" }
            result.responseBody
        }
        val content = pages(rendered)
        check(content.isNotEmpty()) { "Open the chapter in WebView and fetch it after the text loads" }
        return content
    }

    private suspend fun requestHtml(request: suspend () -> HttpResponse): String? {
        val response = try {
            request()
        } catch (e: ResponseException) {
            // The host may configure Ktor to throw on non-2xx responses.
            e.response
        }
        if (response.status.isSuccess()) return response.bodyAsText()
        val status = response.status.value
        if ((status in 400..499 && status != 403) || response.headers[HttpHeaders.RetryAfter] != null) {
            error("Chapter request returned HTTP $status")
        }
        return null
    }
}

/** Look only inside a known reader. Never save navigation or a full error page as text. */
internal fun Document.chapterParagraphs(selector: String): List<Page> {
    val reader = selectFirst(selector) ?: return emptyList()
    val paragraphs = reader.select("p").eachText()
    return paragraphs.ifEmpty { reader.text().lines() }.filter { it.isNotBlank() }.map { Text(it) }
}
