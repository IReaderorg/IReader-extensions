package ireader.testserver

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable

private val privateHeader = Regex("""(?im)\b(authorization|proxy-authorization|cookie|set-cookie|x-api-key)\s*[:=]\s*[^\r\n]+""")
private val privateParameter = Regex("""(?i)([?&](?:access_token|api_key|apikey|token|password|signature)=)[^&\s#]*""")

internal fun redact(text: String): String = privateParameter.replace(
    privateHeader.replace(text) { "${it.groupValues[1]} [redacted]" }
) { "${it.groupValues[1]}[redacted]" }

/** Bounded newest-first diagnostics shared by the local UI and command line. */
object LogCapture : LogWriter() {
    private val logs = ArrayDeque<LogEntry>()
    private const val MAX_LOGS = 500
    private val formatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private var initialized = false

    @Serializable
    data class LogEntry(
        val timestamp: String,
        val level: String,
        val tag: String,
        val message: String,
        val throwable: String? = null
    )

    @Synchronized
    fun initialize() {
        if (initialized) return
        Logger.setMinSeverity(Severity.Verbose)
        Logger.setLogWriters(this)
        initialized = true
    }

    @Synchronized
    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
        val entry = LogEntry(
            LocalTime.now().format(formatter), severity.name, redact(tag).take(160),
            redact(message).take(4096), throwable?.let { redact(it.stackTraceToString()).take(1000) }
        )
        logs.addFirst(entry)
        if (logs.size > MAX_LOGS) logs.removeLast()
        println("[${entry.timestamp}] [${entry.level}] [${entry.tag}] ${entry.message}")
        entry.throwable?.let(::println)
    }

    @Synchronized
    fun getLogs(minLevel: String? = null, limit: Int = 100): List<LogEntry> {
        val minSeverity = Severity.entries.firstOrNull { it.name.equals(minLevel, ignoreCase = true) }
            ?: Severity.Verbose
        return logs.asSequence().filter { Severity.valueOf(it.level) >= minSeverity }
            .take(limit.coerceIn(0, MAX_LOGS)).toList()
    }

    @Synchronized
    fun clearLogs() = logs.clear()
}
