package ireader.testserver

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
data class BuildStatus(
    val id: String,
    val target: String,
    val state: String,
    val message: String,
    val sourceId: String? = null,
)

/** Server-owned jobs survive the request that submitted them. Only one Gradle build runs at a time. */
class BuildManager(
    private val scope: CoroutineScope,
    private val build: suspend (BuildTarget) -> Unit,
    private val reload: suspend (BuildTarget) -> String,
) {
    private val lock = Mutex()
    private val jobs = mutableMapOf<String, Job>()
    private val states = linkedMapOf<String, BuildStatus>()

    @Synchronized
    fun start(target: BuildTarget): BuildStatus {
        require(jobs.size < 256) { "Build queue full" }
        val status = BuildStatus(UUID.randomUUID().toString(), target.key, "queued", "Waiting for Gradle")
        // Keep recent history while preserving all active jobs.
        states.entries.filter { it.key !in jobs }.dropLast(49).forEach { states.remove(it.key) }
        states[status.id] = status
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                lock.withLock {
                    update(status.copy(state = "building", message = target.task))
                    build(target)
                    ensureActive()
                    update(status.copy(state = "reloading", message = "Loading debug APK"))
                    val id = reload(target)
                    update(status.copy(state = "succeeded", message = "Built and loaded ${target.name}", sourceId = id))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update(status.copy(state = "failed", message = e.message ?: e.javaClass.simpleName))
            } catch (e: LinkageError) {
                update(status.copy(state = "failed", message = e.message ?: e.javaClass.simpleName))
            }
        }
        jobs[status.id] = job
        job.invokeOnCompletion { cause ->
            synchronized(this) {
                jobs.remove(status.id)
                if (cause is CancellationException) {
                    states[status.id] = status.copy(state = "cancelled", message = "Build cancelled")
                }
            }
        }
        job.start()
        return status
    }

    @Synchronized private fun update(status: BuildStatus) { states[status.id] = status }
    @Synchronized fun recent(): List<BuildStatus> = states.values.toList().asReversed()
    @Synchronized fun status(id: String): BuildStatus? = states[id]
    @Synchronized fun cancel(id: String): Boolean {
        val job = jobs[id] ?: return false
        job.cancel()
        return true
    }
}

/** Redirect output to avoid blocking on a full pipe. Stop the wrapper and its children on timeout or cancellation. */
internal suspend fun runBuild(root: File, command: List<String>, timeoutSeconds: Long = 300) {
    val log = File.createTempFile("ireader-build-", ".log")
    try {
        val process = ProcessBuilder(command).directory(root).redirectErrorStream(true).redirectOutput(log).start()
        try {
            val finished = runInterruptible(Dispatchers.IO) { process.waitFor(timeoutSeconds, TimeUnit.SECONDS) }
            check(finished) { "Build exceeded $timeoutSeconds seconds" }
            check(process.exitValue() == 0) {
                val tail = RandomAccessFile(log, "r").use { file ->
                    val bytes = ByteArray(minOf(file.length(), 8192L).toInt())
                    file.seek(file.length() - bytes.size)
                    file.readFully(bytes)
                    bytes.toString(Charsets.UTF_8)
                }
                "Gradle exited with ${process.exitValue()}\n$tail"
            }
        } finally {
            if (process.isAlive) {
                process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
            }
        }
    } finally {
        log.delete()
    }
}
