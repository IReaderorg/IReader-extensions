package ireader.novelgecesi

import com.fleeksoft.ksoup.Ksoup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelGecesiTest {
    private val series = "https://www.novelgecesi.com/series"

    private fun episode(n: Int) = """
        <div class="episode-item">
            <a class="episode-link" href="/series/$n">
                <h3 class="episode-title">Bölüm $n: Başlık</h3><span>01.01.2026</span>
            </a>
        </div>
    """

    @Test
    fun `eight chapter preview is replaced by the entire paginated index`() = runBlocking {
        val preview = ((1..4) + (997..1000)).joinToString("") { episode(it) }
        val detail = Ksoup.parse("""$preview<a href="/series?chaptersPage=1">Tüm Bölümleri Yükle</a>""")
        var pages = 0
        val chapters = novelGecesiChapters(series, detail) { url ->
            val page = ++pages
            assertTrue(page <= 10)
            assertEquals("$series?chaptersPage=$page", url)
            Ksoup.parse(buildString {
                if (page > 1) append("""<a href="?chaptersPage=${page - 1}">Önceki sayfa</a>""")
                for (n in (page - 1) * 100 + 1..page * 100) append(episode(n))
                if (page < 10) append("""<a href="$series?chaptersPage=${page + 1}">Sonraki sayfa</a>""")
            })
        }
        assertEquals(10, pages)
        assertEquals((1000 downTo 1).map { "$series/$it" }, chapters.map { it.key })
        assertEquals("Bölüm 500: Başlık", chapters[500].name)
        assertEquals(500f, chapters[500].number)
    }

    @Test
    fun `complete WebView pages need no requests and keep the prologue`() = runBlocking {
        val detail = Ksoup.parse("""
            <a href="/series/0">İlk Bölümü Oku</a>
            ${episode(0)}${episode(1)}
            <a href="$series/1">Bölüm 1: Başlık</a>
            <a href="/another-series/77">Bölüm 77</a>
            <a href="$series/1.5">Bölüm 1,5: Ekstra</a>
        """)
        val chapters = novelGecesiChapters(series, detail) { error("Unexpected request to $it") }
        assertEquals(listOf(1.5f, 1f, 0f), chapters.map { it.number })
    }

    @Test(expected = IllegalStateException::class)
    fun `repeated chapter pages cannot silently truncate a library refresh`() {
        runBlocking {
            val detail = Ksoup.parse("""<a href="?chaptersPage=1">Tüm Bölümleri Yükle</a>""")
            novelGecesiChapters(series, detail) {
                Ksoup.parse("""${episode(1)}<a href="?chaptersPage=2">Sonraki sayfa</a>""")
            }
        }
    }
}
