package ireader.test

import io.ktor.client.engine.mock.respond
import ireader.core.source.CatalogSource
import ireader.core.source.Dependencies
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** A complete HTTP response needs no browser. A manual capture needs no HTTP request. */
fun checkChapterFetch(create: (Dependencies) -> CatalogSource, url: String, html: String) {
    var requests = 0
    withSource(create, { request ->
        assertEquals(url, request.url.toString())
        requests++
        respond(html)
    }) { source ->
        assertTrue(source.getCommands().any { it is Command.Content.Fetch })
        val chapter = ChapterInfo(url, "Sample")
        val direct = source.getPageList(chapter, listOf(Command.Content.Fetch()))
        assertEquals(listOf(Text("Chapter text")), direct)
        assertEquals(1, requests)
        val capture = Command.Content.Fetch(url, html.replace("Chapter text", "Rendered text"))
        assertEquals(listOf(Text("Rendered text")), source.getPageList(chapter, listOf(capture)))
        val shell = Command.Content.Fetch(url, "<h1>Loading</h1><nav>Next chapter</nav>")
        assertTrue(source.getPageList(chapter, listOf(shell)).isEmpty())
        assertEquals(1, requests)
    }
}
