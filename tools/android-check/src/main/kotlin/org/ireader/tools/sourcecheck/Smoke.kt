package org.ireader.tools.sourcecheck

import android.app.Activity
import android.app.Instrumentation
import android.graphics.BitmapFactory
import android.os.Bundle
import dalvik.system.InMemoryDexClassLoader
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import ireader.core.http.BrowserEngine
import ireader.core.http.CookieSynchronizer
import ireader.core.http.HttpClientsInterface
import ireader.core.http.WebViewCookieJar
import ireader.core.http.WebViewManger
import ireader.core.prefs.PreferenceStore
import ireader.core.source.CatalogSource
import ireader.core.source.Dependencies
import ireader.core.source.HttpSource
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArraySet
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/** Runs in its own empty app sandbox, without access to the reader's library or session. */
class Smoke : Instrumentation() {
    private lateinit var engine: BrowserEngine
    private val requestedClients = CopyOnWriteArraySet<String>()

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        var code = Activity.RESULT_CANCELED
        var web: WebViewManger? = null
        try {
            val sample = JSONObject(context.assets.open("sample.json").bufferedReader().use { it.readText() })
            if (sample.optBoolean("browser")) {
                runOnMainSync { web = WebViewManger(targetContext).also { it.init() } }
            }
            HttpClient(OkHttp) { install(HttpTimeout) { requestTimeoutMillis = 60000 } }.use { client ->
                val catalog = sample.optJSONArray("catalog")
                if (catalog != null) {
                    check(catalog.length() > 0)
                    for (index in 0 until catalog.length()) {
                        val entry = catalog.getJSONObject(index)
                        result.putString("checking", entry.getString("apk"))
                        val source = loadSource(client, null, "catalog/" + entry.getString("apk"))
                        check(source.id.toString() == entry.getString("id"))
                        check(source.lang == entry.getString("lang"))
                        source.getFilters()
                        source.getListings()
                        source.getCommands()
                    }
                    result.remove("checking")
                    result.putInt("loaded", catalog.length())
                } else {
                    val source = loadSource(client, web)
                    result.putString("source", source.name)
                    runBlocking {
                        withTimeout(180000) { readChapter(source, client, sample, result) }
                    }
                }
            }
            result.putString("result", "PASS")
            code = Activity.RESULT_OK
        } catch (failure: Throwable) {
            val cause = generateSequence(failure) { it.cause }.last()
            // Avoid logging chapter content, cookies or complete request URLs.
            result.putString("failure", cause.javaClass.simpleName)
            result.putString("location", cause.stackTrace.take(4).joinToString(" ") { "${it.fileName}:${it.lineNumber}" })
        } finally {
            runOnMainSync { web?.destroy() }
            finish(code, result)
        }
    }

    private fun loadSource(client: HttpClient, web: WebViewManger?, asset: String = "extension.apk"): CatalogSource {
        val dex = ZipInputStream(context.assets.open(asset)).use { zip ->
            while (requireNotNull(zip.nextEntry).name != "classes.dex") zip.closeEntry()
            zip.readBytes()
        }
        val loader = InMemoryDexClassLoader(ByteBuffer.wrap(dex), javaClass.classLoader)
        val type = loader.loadClass("tachiyomix.extension.Extension").asSubclass(CatalogSource::class.java)
        val cookies = AcceptAllCookiesStorage()
        val jar = WebViewCookieJar(cookies)
        val synchronizer = CookieSynchronizer(jar, cookies)
        engine = if (web != null) BrowserEngine(web, jar, synchronizer) else BrowserEngine()
        val clients = object : HttpClientsInterface {
            override val default get() = client.also { requestedClients.add("Ktor") }
            override val cloudflareClient get() = default
            override val cookieSynchronizer = synchronizer
            override val browser get() = engine.also { requestedClients.add("WebView") }
            override val config get() = error("No app configuration")
            override val sslConfig get() = error("No app SSL configuration")
        }
        val prefs = Proxy.newProxyInstance(
            PreferenceStore::class.java.classLoader, arrayOf(PreferenceStore::class.java)
        ) { _, _, _ -> error("No app preferences") } as PreferenceStore
        return type.getConstructor(Dependencies::class.java).newInstance(Dependencies(clients, prefs))
    }

    private suspend fun selectChapter(
        source: CatalogSource, client: HttpClient, sample: JSONObject, result: Bundle,
    ): ChapterInfo {
        val chapterPath = sample.optString("chapterPath")
        if (chapterPath.isNotEmpty()) {
            val site = (source as HttpSource).baseUrl.trimEnd('/')
            require(site.startsWith("https://") && chapterPath.startsWith("/") && !chapterPath.startsWith("//"))
            return ChapterInfo(key = site + chapterPath, name = "Sample")
        }
        val path = sample.optString("path")
        val book = if (path.isNotEmpty()) {
            MangaInfo(key = path, title = "Sample")
        } else {
            result.putString("stage", "browse")
            val browse = source.getMangaList(source.getListings().firstOrNull(), 1).mangas
            result.putInt("browse", browse.size)
            check(browse.isNotEmpty())
            val query = sample.optString("query").ifBlank { browse.first().title }
            result.putString("stage", "search")
            val hits = source.getMangaList(listOf(Filter.Title().apply { value = query }), 1).mangas
            result.putInt("search", hits.size)
            hits.firstOrNull { it.title.equals(query, true) } ?: hits.first()
        }
        result.putString("stage", "details")
        val details = source.getMangaDetails(book, emptyList())
        check(details.title.isNotBlank())
        if (sample.optBoolean("cover")) {
            result.putString("stage", "cover")
            result.putString("cover", dimensions(client, details.cover))
        }
        result.putString("stage", "chapters")
        val chapters = source.getChapterList(details, emptyList())
        result.putInt("chapters", chapters.size)
        check(chapters.all { it.key.isNotBlank() } && chapters.distinctBy { it.key }.size == chapters.size)
        val chapter = if (sample.has("number")) {
            chapters.first { it.number == sample.getDouble("number").toFloat() }
        } else chapters.first()
        result.putFloat("chapter", chapter.number)
        return chapter
    }

    private suspend fun readChapter(source: CatalogSource, client: HttpClient, sample: JSONObject, result: Bundle) {
        val chapter = selectChapter(source, client, sample, result)
        val selector = sample.optString("captureSelector")
        val commands = if (selector.isNotBlank()) {
            result.putString("stage", "capture")
            val capture = engine.fetch(chapter.key, selector = selector)
            check(capture.isSuccess && capture.responseBody.isNotBlank())
            result.putBoolean("captured", true)
            listOf(Command.Content.Fetch(chapter.key, capture.responseBody))
        } else emptyList()
        result.putString("stage", "read")
        // Report only which dependencies the reader asks for. No request data leaves the device.
        requestedClients.clear()
        val pages = try {
            source.getPageList(chapter, commands)
        } finally {
            result.putString("chapterClients", requestedClients.joinToString(" -> ").ifEmpty { "none" })
        }
        val chars = pages.filterIsInstance<Text>().sumOf { it.text.trim().length }
        val images = pages.filterIsInstance<ImageUrl>()
        result.putInt("characters", chars)
        result.putInt("images", images.size)
        check(chars > 0 || images.isNotEmpty())
        if (sample.getBoolean("image")) {
            result.putString("stage", "image")
            result.putString("bitmap", dimensions(client, images.first().url))
        }
        result.remove("stage")
    }

    private suspend fun dimensions(client: HttpClient, url: String): String {
        check(url.startsWith("https://"))
        val bytes = client.get(url).bodyAsBytes()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        check(options.outWidth > 0 && options.outHeight > 0)
        return "${options.outWidth}x${options.outHeight}"
    }
}
