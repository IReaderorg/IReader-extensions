package ireader.test

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import ireader.core.source.model.Filter
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.Text
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import tachiyomix.extension.Extension

/** Opt-in, public, anonymous requests. No account, WebView or app storage. */
class SourceSmokeTest {
    @Test
    fun readOnePublicChapter() {
        val client = HttpClient(OkHttp) {
            install(HttpTimeout) { requestTimeoutMillis = 25_000 }
            expectSuccess = true
        }
        client.use {
            val source = Extension(testDependencies(client))
            runBlocking {
                withTimeout(120_000L) {
                    val listing = source.getListings().firstOrNull()
                    val books = source.getMangaList(listing, 1).mangas
                    check(books.isNotEmpty()) { "Browse returned no books" }
                    val query = System.getProperty("source.query").orEmpty().ifBlank {
                        books.first().title.trim().split(Regex("\\s+")).take(3).joinToString(" ")
                    }
                    check(query.isNotBlank()) { "Missing book title" }
                    val matches = source.getMangaList(listOf(Filter.Title().apply { value = query }), 1).mangas
                    check(matches.isNotEmpty()) { "Search returned no books" }
                    check(matches.all { it.key.isNotBlank() && it.title.isNotBlank() }) {
                        "Search returned an empty title or key"
                    }
                    check(matches.size == 1 || matches.map { it.key }.distinct().size > 1) {
                        "All search results point to one book"
                    }
                    val hit = matches.firstOrNull { it.title.equals(query, ignoreCase = true) } ?: matches.first()
                    val book = source.getMangaDetails(hit, emptyList())
                    check(book.title.isNotBlank() && book.key.isNotBlank()) { "Missing book details" }
                    val chapters = source.getChapterList(book, emptyList())
                    check(chapters.isNotEmpty()) { "No accessible chapters" }
                    check(chapters.all { it.key.isNotBlank() } && chapters.distinctBy { it.key }.size == chapters.size) {
                        "Blank or repeated chapter keys"
                    }
                    val pages = source.getPageList(chapters.first(), emptyList())
                    val characters = pages.filterIsInstance<Text>().sumOf { it.text.trim().length }
                    val images = pages.filterIsInstance<ImageUrl>().count { it.url.startsWith("http") }
                    check(characters > 0 || images > 0) { "No chapter content" }
                    println("${source.name} browse=${books.size} search=${matches.size} chapters=${chapters.size} chars=$characters images=$images")
                }
            }
        }
    }
}
