package ireader.testserver

import co.touchlab.kermit.Severity
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import ireader.core.source.CatalogSource
import ireader.core.source.model.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.test.*

private class SampleSource : CatalogSource {
    override val id = 9007199254740993L
    override val name = "Story <preview>"
    override val lang = "en"
    var search = true
    var listings = 0
    var searches = 0
    var chapters = 0
    var content = 0
    var beforeBrowse: suspend () -> Unit = {}
    var beforeChapters: () -> Unit = {}
    var book = MangaInfo(key = "/book", title = "One")
    var pages: List<Page> = listOf(Text("A short chapter."))

    override fun getFilters(): FilterList = if (search) listOf(Filter.Title()) else emptyList()
    override fun getCommands(): CommandList = emptyList()
    override fun getListings(): List<Listing> = emptyList()

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo {
        listings++
        beforeBrowse()
        return MangasPageInfo(listOf(book), page == 1)
    }

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        searches++
        return MangasPageInfo(listOf(book), false)
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: CommandList) =
        MangaInfo(key = manga.key, title = "One")

    override suspend fun getChapterList(manga: MangaInfo, commands: CommandList): List<ChapterInfo> {
        chapters++
        beforeChapters()
        return listOf(ChapterInfo(key = "/chapter", name = "Chapter 1"))
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: CommandList): List<Page> {
        content++
        return pages
    }
}

class SourceChecksTest {
    @Test
    fun oneShortChapterIsReadableAndEachStepRunsOnce() = runBlocking {
        val source = SampleSource()
        val results = runSourceChecks(source, "").tests
        assertEquals(5, results.size)
        assertTrue(results.all { it.status == "passed" && it.success })
        assertEquals(listOf(1, 1, 1, 1), listOf(source.listings, source.searches, source.chapters, source.content))
    }

    @Test
    fun browsingWorksWithoutSearchAndAcceptsImages() = runBlocking {
        val source = SampleSource().apply {
            search = false
            pages = listOf(ImageUrl("https://example.org/image.png"))
        }
        val tests = runSourceChecks(source, "").tests
        assertEquals("unsupported", tests[1].status)
        assertEquals("passed", tests.last().status)
        assertEquals(0, source.searches)
    }

    @Test
    fun nonemptyListsOfUnusableBooksFailBeforeDetails() = runBlocking {
        val source = SampleSource().apply { book = MangaInfo(key = "", title = "No URL") }
        val results = runSourceChecks(source, "book").tests
        assertEquals(listOf("failed", "failed", "skipped", "skipped", "skipped"), results.map { it.status })
        assertEquals(0, source.chapters)
    }

    @Test
    fun chapterFailureIsNotReportedAsAnEmptyList() = runBlocking {
        val source = SampleSource().apply { beforeChapters = { error("invalid markup") } }
        val tests = runSourceChecks(source, "book").tests
        assertEquals("invalid markup", tests[3].data)
        assertEquals("failed", tests[3].status)
        assertEquals("skipped", tests[4].status)
        assertEquals(0, source.content)
    }

    @Test
    fun aLimitedSiteIsNotRetried() = runBlocking {
        val source = SampleSource().apply { beforeBrowse = { throw CheckIssue("rate_limited", "Slow down") } }
        val tests = runSourceChecks(source, "book").tests
        assertEquals("rate_limited", tests.first().status)
        assertTrue(tests.drop(1).all { it.status == "skipped" })
        assertEquals(0, source.searches)
    }

    @Test
    fun expiredStepIsDistinctFromCallerCancellation() = runBlocking {
        val source = SampleSource().apply { beforeBrowse = { awaitCancellation() } }
        assertEquals("timeout", runSourceChecks(source, "book", timeoutMillis = 25).tests.first().status)
        source.beforeBrowse = { throw CancellationException("cancelled") }
        assertFailsWith<CancellationException> { runSourceChecks(source, "") }
        Unit
    }

    @Test
    fun logFilteringAndRedaction() {
        LogCapture.clearLogs()
        LogCapture.log(Severity.Warn, "https://example.org/?token=private&clear=visible\nCookie: session=secret", "test", null)
        LogCapture.log(Severity.Info, "Authorization: Bearer private", "test", null)
        val entries = LogCapture.getLogs("warn")
        assertEquals(1, entries.size)
        assertContains(entries.single().message, "clear=visible")
        assertFalse(LogCapture.getLogs().any { "private" in it.message || "secret" in it.message })
        LogCapture.clearLogs()
    }

    @Test
    fun requestValidationAndFlowUseStringIds() = testApplication {
        val source = SampleSource()
        application {
            configurePlugins()
            val workspace = ServerWorkspace(targets = emptyList())
            workspace.manager.registerSource(source)
            configureRouting(workspace)
        }
        val path = "/api/sources/${source.id}"
        val info = Json.parseToJsonElement(client.get(path).bodyAsText()).jsonObject
        assertTrue(info.getValue("id").jsonPrimitive.isString)
        for (suffix in listOf("/search?page=0", "/search?page=abc", "/search?listing=missing", "/content?url=", "/details", "/chapters")) {
            assertEquals(HttpStatusCode.BadRequest, client.get(path + suffix).status, suffix)
        }
        assertEquals(0, source.listings)
        assertEquals(0, source.chapters)
        assertContains(client.get("$path/search").bodyAsText(), "/book")
        assertContains(client.get("$path/details?url=book").bodyAsText(), "One")
        assertContains(client.get("$path/chapters?url=book").bodyAsText(), "/chapter")
        assertContains(client.get("$path/content?url=chapter").bodyAsText(), "A short chapter.")
        val suite = Json.parseToJsonElement(client.get("$path/test").bodyAsText()).jsonObject
        assertEquals(5, suite.getValue("tests").jsonArray.size)
    }
}
