package ireader.readwn

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import ireader.core.source.model.Filter
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Test
import tachiyomix.extension.Extension

class ReadwnSearchTest {
    private val results = (1..20).joinToString("") {
        """<li class="novel-item"><a href="/novel/book-$it.html"><h4>Book $it</h4></a></li>"""
    }

    @Test
    fun searchResultsHaveDistinctBookKeys() {
        withSource(::Extension, { respond(results) }) { source ->
            val title = Filter.Title().apply { value = "chaotic" }
            val books = source.getMangaList(listOf(title), 1).mangas
            assertEquals((1..20).map { "${source.baseUrl}/novel/book-$it.html" }, books.map { it.key })
        }
    }

    @Test
    fun searchRejectsOffSiteRedirects() {
        var requests = 0
        withSource(::Extension, {
            requests++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "//other.example/result"))
        }) { source ->
            val title = Filter.Title().apply { value = "chaotic" }
            kotlin.test.assertFailsWith<IllegalArgumentException> {
                source.getMangaList(listOf(title), 1)
            }
            assertEquals(1, requests)
        }
    }

    @Test
    fun searchFollowsRelativeRedirectUsingGet() {
        withSource(::Extension, { request ->
            when (request.url.encodedPath) {
                "/e/search/index.php" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "result/?searchid=42"))
                }
                "/e/search/result/" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("42", request.url.parameters["searchid"])
                    respond(results)
                }
                else -> error("Unexpected request: ${request.url}")
            }
        }) { source ->
            val title = Filter.Title().apply { value = "chaotic" }
            assertEquals(20, source.getMangaList(listOf(title), 1).mangas.size)
        }
    }
}
