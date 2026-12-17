package ireader.chapter

import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import ireader.core.http.BrowserEngineInterface
import ireader.core.http.BrowserResult
import ireader.core.source.model.Command
import ireader.core.source.model.Text
import ireader.test.withSource
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterReaderTest {
    private val site = "https://reader.example"
    private val chapter = "$site/book/chapter-2"
    private val selector = "#chapter p"
    private val events = mutableListOf<String>()
    private val browser = object : BrowserEngineInterface {
        var available = true
        var result = BrowserResult("""<main id="chapter"><p>Rendered</p></main>""")

        override fun isAvailable() = available

        override suspend fun fetch(
            url: String,
            selector: String?,
            headers: Map<String, String>,
            timeout: Long,
            userAgent: String,
        ): BrowserResult {
            events += "WebView"
            assertEquals(chapter, url)
            assertEquals(this@ChapterReaderTest.selector, selector)
            return result
        }
    }
    private val reader = ChapterReader(site) { browser }

    private suspend fun read(
        url: String = chapter,
        commands: List<Command<*>> = emptyList(),
        request: suspend () -> HttpResponse,
    ) = reader.read(url, commands, selector, {
        events += "Ktor"
        request()
    }) { doc -> doc.select(selector).eachText().map { Text(it) } }

    @Test
    fun emptyReaderLoadsTheSameChapterOnceInWebView() = withSource(
        { it.httpClients.default },
        { respond("""<nav>Home</nav><main id="chapter"><noscript><p>Enable JS</p></noscript><p aria-busy="true">Loading</p></main>""") },
    ) { client ->
        assertEquals(listOf(Text("Rendered")), read { client.get(chapter) })
        assertEquals(listOf("Ktor", "WebView"), events)
    }

    @Test
    fun anErrorResponseIsNotSavedEvenWhenItContainsReaderMarkup() = withSource(
        { it.httpClients.default },
        { respond("""<main id="chapter"><p>Unavailable</p></main>""", HttpStatusCode.ServiceUnavailable) },
    ) { client ->
        assertEquals(listOf(Text("Rendered")), read { client.get(chapter) { expectSuccess = true } })
        assertEquals(listOf("Ktor", "WebView"), events)
    }

    @Test
    fun manualCaptureTakesPriorityOverAnEmptyDefaultCommand() = runBlocking {
        val manual = Command.Content.Fetch(chapter, "<nav>Only navigation</nav>")
        assertTrue(read(commands = listOf(Command.Content.Fetch(), manual)) { error("HTTP") }.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test
    fun requestFailureCanRecoverButCancellationNeverOpensWebView() = runBlocking {
        assertEquals(listOf(Text("Rendered")), read { throw IOException("Connection lost") })
        val failure = runCatching { read { throw CancellationException("Stopped") } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(listOf("Ktor", "WebView", "Ktor"), events)
    }

    @Test
    fun noRetriesForRateLimitsOrMissingAndRestrictedChapters() = withSource(
        { it.httpClients.default },
        { request ->
            val code = request.url.parameters["status"]!!.toInt()
            val headers = if (code == 503) headersOf("Retry-After", "30") else headersOf()
            respond("Unavailable", HttpStatusCode.fromValue(code), headers)
        },
    ) { client ->
        for (code in listOf(401, 402, 404, 410, 429, 451, 503)) {
            val failure = runCatching { read { client.get("$chapter?status=$code") } }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("HTTP $code"))
        }
        assertEquals(List(7) { "Ktor" }, events)
    }

    @Test
    fun staleHostsAndMissingEnginesDoNotLaunchTheBrowser() = runBlocking {
        val stale = runCatching { read("$site.invalid/chapter") { throw IOException() } }
        assertTrue(stale.isFailure)
        browser.available = false
        val disabled = runCatching { read { throw IOException() } }
        assertTrue(disabled.exceptionOrNull()?.message.orEmpty().contains("WebView"))
        assertEquals(listOf("Ktor", "Ktor"), events)
    }

    @Test
    fun failedOrIncompleteRenderingIsNeverReturnedAsChapterText() = runBlocking {
        browser.result = BrowserResult("<title>Loading</title>")
        assertTrue(runCatching { read { throw IOException() } }.isFailure)
        browser.result = BrowserResult("""<main id="chapter"><p>Error</p></main>""", statusCode = 500)
        assertTrue(runCatching { read { throw IOException() } }.isFailure)
        assertEquals(listOf("Ktor", "WebView", "Ktor", "WebView"), events)
    }
}
