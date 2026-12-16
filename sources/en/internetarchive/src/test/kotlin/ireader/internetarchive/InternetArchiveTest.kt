package ireader.internetarchive

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class InternetArchiveTest {
    private val book = MangaInfo(key = "https://archive.org/details/west", title = "West")

    @Test
    fun searchQuotesTitlesAndReadsMetadataArrays() = withSource(::Extension, { request ->
        val params = request.url.parameters
        assertEquals("2", params["page"])
        assertTrue(params["q"].orEmpty().contains("-access-restricted-item:true"))
        assertTrue(params["q"].orEmpty().contains("title:\"East & \\\"West\\\"\""))
        respond("""{"response":{"start":20,"numFound":22,"docs":[
            {"title":"West","identifier":"west","creator":["A","B"],"description":"<p>Travel</p>"}
        ]}}""")
    }) { source ->
        val page = source.getMangaList(listOf(Filter.Title().apply { value = "East & \"West\"" }), 2)
        assertTrue(page.hasNextPage)
        assertEquals(book.key, page.mangas.single().key)
        assertEquals("A, B", page.mangas.single().author)
        assertEquals("Travel", page.mangas.single().description)
    }

    @Test
    fun prefersOnePublicReadableFileAndSplitsTheWholeBook() = withSource(::Extension, { request ->
        when (request.url.encodedPath) {
            "/metadata/west" -> respond("""{
                "metadata":{"identifier":"west","mediatype":"texts","title":"West","creator":"Author"},
                "files":[
                  {"name":"pgprivate.txt","format":"Text","size":"10","private":"true"},
                  {"name":"pg_meta.txt","format":"Metadata","size":20},
                  {"name":"scan_djvu.txt","format":"DjVuTXT","size":"80"},
                  {"name":"pg west.txt","format":"Text","size":90}
                ]}""")
            "/download/west/pg%20west.txt" -> respond("\uFEFFFirst\r\nline\r\n\r\nSecond\u000cThird")
            else -> error("Unexpected URL ${request.url}")
        }
    }) { source ->
        assertEquals("Author", source.getMangaDetails(book, emptyList()).author)
        val part = source.getChapterList(book, emptyList()).single()
        assertEquals(listOf(Text("First\nline"), Text("Second"), Text("Third")), source.getPageList(part, emptyList()))
    }

    @Test
    fun skipsBorrowOnlyItemsAndLoginResponses() = withSource(::Extension, { request ->
        if (request.url.encodedPath.startsWith("/metadata")) {
            respond("""{"metadata":{"identifier":"west","mediatype":"texts","access-restricted-item":"true"},
                "files":[{"name":"west_djvu.txt","format":"DjVuTXT","size":"20"}]}""")
        } else respond("<!doctype html><title>Sign in</title>")
    }) { source ->
        assertTrue(source.getChapterList(book, emptyList()).isEmpty())
        val chapter = ChapterInfo(key = "https://archive.org/download/west/old.txt", name = "Book")
        assertTrue(source.getPageList(chapter, emptyList()).isEmpty())
    }

    @Test
    fun scansUsePublicOcrAndStopAtTheLastPage() = withSource(::Extension, { request ->
        if (request.url.encodedPath == "/advancedsearch.php") {
            assertTrue(request.url.parameters["q"].orEmpty().contains("DjVuTXT"))
            respond("""{"response":{"numFound":1,"start":0,"docs":[{"identifier":"west","title":"West"}]}}""")
        } else {
            respond("""{"metadata":{"mediatype":"texts","identifier":"west"},
               "files":[{"name":"west_djvu.txt","format":"DjVuTXT","size":128}]}""")
        }
    }) { source ->
        val page = source.getMangaList(source.getListings().last(), 1)
        assertFalse(page.hasNextPage)
        assertEquals("https://archive.org/download/west/west_djvu.txt",
            source.getChapterList(page.mangas.single(), emptyList()).single().key)
    }
}
