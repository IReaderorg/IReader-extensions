package ireader.testserver

import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpStatusCode
import ireader.core.source.CatalogSource
import ireader.core.source.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.time.TimeSource

internal class CheckIssue(val status: String, message: String) : Exception(message)

internal fun failureOf(cause: Throwable): CheckIssue {
    if (cause is CancellationException) throw cause
    if (cause is CheckIssue) return cause
    if (cause !is Exception && cause !is LinkageError && cause !is NotImplementedError) throw cause
    val chain = generateSequence(cause) { it.cause }.take(8).toList()
    val response = chain.filterIsInstance<ResponseException>().firstOrNull()?.response
    val message = redact(cause.message ?: cause.javaClass.simpleName).take(512)
    return when {
        response?.status == HttpStatusCode.TooManyRequests ->
            CheckIssue("rate_limited", "The site returned HTTP 429. Wait before retrying.")
        response?.status == HttpStatusCode.Unauthorized ->
            CheckIssue("login_required", "The site requires a login (HTTP 401).")
        response?.status == HttpStatusCode.Forbidden ->
            CheckIssue("blocked", "The site refused this request (HTTP 403).")
        chain.any { it is SocketTimeoutException } ->
            CheckIssue("timeout", "The site did not respond in time.")
        chain.any { it is UnknownHostException } ->
            CheckIssue("network", "The host could not be resolved. Check the connection and domain.")
        chain.any { it is NotImplementedError || it is UnsupportedOperationException } ->
            CheckIssue("unsupported", message)
        "webview" in message.lowercase() -> CheckIssue("webview", message)
        else -> CheckIssue("failed", message)
    }
}

private fun List<MangaInfo>.usableBook() = firstOrNull { it.key.isNotBlank() && it.title.isNotBlank() }

private val stopStates = setOf("blocked", "rate_limited", "login_required", "webview", "network", "timeout")

/** One explicit live run. Every dependent step consumes the result of its predecessor. */
internal suspend fun runSourceChecks(
    source: CatalogSource,
    query: String,
    timeoutMillis: Long = 30_000
): SourceTestSuite {
    val tests = mutableListOf<TestResult>()
    var halted: String? = null

    fun skip(step: String, reason: String, status: String = "skipped") {
        tests += TestResult(false, step, 0, reason, status)
    }

    suspend fun <T : Any> run(step: String, work: suspend () -> T, describe: (T) -> String): T? {
        halted?.let {
            skip(step, it)
            return null
        }
        val start = TimeSource.Monotonic.markNow()
        return try {
            val value = withTimeoutOrNull(timeoutMillis) { work() }
                ?: throw CheckIssue("timeout", "This request timed out.")
            val summary = describe(value)
            tests += TestResult(true, step, start.elapsedNow().inWholeMilliseconds, summary, "passed")
            value
        } catch (exception: Throwable) {
            val issue = failureOf(exception)
            tests += TestResult(false, step, start.elapsedNow().inWholeMilliseconds, issue.message, issue.status)
            if (issue.status in stopStates) halted = "Stopped after $step to avoid more requests."
            null
        }
    }

    val browse = run("Browse", {
        source.getMangaList(source.getListings().firstOrNull(), 1).mangas
    }) {
        if (it.isEmpty()) throw CheckIssue("empty", "The first page returned no books.")
        if (it.usableBook() == null) throw CheckIssue("failed", "No book has both a title and a key.")
        "${it.size} books on the first page"
    }
    val first = browse?.usableBook()
    val title = query.trim().ifEmpty { first?.title.orEmpty().take(128) }
    val matches = if (title.isBlank()) {
        skip("Search", halted ?: "Enter a title to test search without a listing.")
        null
    } else run("Search", {
        if (source.getFilters().none { it is Filter.Title }) {
            throw CheckIssue("unsupported", "This source does not offer title search.")
        }
        source.getMangaList(listOf(Filter.Title().apply { value = title }), 1).mangas
    }) {
        if (it.isEmpty()) throw CheckIssue("empty", "No results for “$title”. Try another title.")
        if (it.usableBook() == null) throw CheckIssue("failed", "No result has both a title and a key.")
        "${it.size} results for “$title”"
    }

    val book = matches?.usableBook() ?: first
    val details = if (book == null) {
        skip("Details", halted ?: "No book with a usable key.")
        null
    } else run("Details", { source.getMangaDetails(book, emptyList()) }) {
        if (it.title.isBlank()) throw CheckIssue("empty", "The source returned a blank title.")
        it.title
    }
    val selected = details?.takeIf { it.key.isNotBlank() } ?: book
    val chapters = if (selected == null) {
        skip("Chapters", halted ?: "No book selected.")
        null
    } else run("Chapters", { source.getChapterList(selected, emptyList()) }) {
        if (it.isEmpty()) throw CheckIssue("empty", "No chapters returned for this book.")
        if (it.none { chapter -> chapter.key.isNotBlank() }) {
            throw CheckIssue("failed", "Every chapter key is blank.")
        }
        "${it.size} chapters"
    }

    val chapter = chapters?.firstOrNull { it.key.isNotBlank() }
    if (chapter == null) {
        skip("Content", halted ?: "No chapter with a usable key.")
    } else run("Content", { source.getPageList(chapter, emptyList()) }) { pages ->
        val characters = pages.filterIsInstance<Text>().sumOf { it.text.trim().length }
        val images = pages.count { (it is ImageUrl && it.url.isNotBlank()) || (it is ImageBase64 && it.data.isNotBlank()) }
        if (characters == 0 && images == 0) throw CheckIssue("empty", "No readable text or images returned.")
        "${chapter.name} · $characters characters · $images images"
    }
    return SourceTestSuite(source.name, tests)
}
