package ireader.testserver

import ireader.core.source.CatalogSource
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class TargetInfo(
    val target: BuildTarget,
    val built: Boolean,
    val sourceId: String?,
    val error: String?,
    val task: String = target.task,
)

@Serializable
data class ReloadSummary(val loaded: Int, val total: Int, val failures: List<String>) {
    val success = failures.isEmpty()
}

class ServerWorkspace(
    val root: File = SourceScanner.findSourcesDir().canonicalFile.parentFile,
    val targets: List<BuildTarget> = BuildTarget.registered(),
    val manager: SourceManager = SourceManager(),
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loader = Dex2JarLoader(root.resolve("source-test-server/build/converted"))
    private val loaded = ConcurrentHashMap<String, Dex2JarLoader.Loaded>()
    private val failures = ConcurrentHashMap<String, String>()
    val builds = BuildManager(scope, { runBuild(root, it.command(root)) }, { reload(it).id.toString() })
    val watcher = SourceWatcher(root.resolve("sources"), scope, targets, builds::start)

    fun find(key: String?, name: String?, lang: String?): BuildTarget? = targets.singleOrNull {
        if (key != null) it.key == key
        else (it.name.equals(name, ignoreCase = true) || loaded[it.key]?.source?.name == name) &&
            (lang == null || it.lang == lang)
    }

    fun inventory(): List<TargetInfo> = targets.map {
        val built = try {
            it.apk(root) != null
        } catch (e: Exception) {
            failures[it.key] = redact(e.message ?: "Unreadable APK metadata").take(500)
            false
        }
        TargetInfo(it, built, loaded[it.key]?.source?.id?.toString(), failures[it.key])
    }

    fun reload(target: BuildTarget): CatalogSource = checkNotNull(load(target, force = true))

    @Synchronized
    private fun load(target: BuildTarget, force: Boolean): CatalogSource? {
        val key = target.key
        try {
            val apk = checkNotNull(target.apk(root)) { "Build $key first" }
            val previous = loaded[key]
            val hash = if (force) null else previous?.apkHash
            val next = loader.loadIfChanged(apk, manager.dependencies(key), hash) ?: return null
            try {
                val source = next.source
                check(target.registeredId.isEmpty() || target.registeredId == source.id.toString()) { "Unexpected ID for $key" }
                check(target.lang == source.lang) { "Unexpected language for $key" }
                check(previous == null || previous.source.id == source.id) { "Source ID changed for $key" }
                check(previous != null || manager.getSource(source.id) == null) { "Duplicate source ID for $key" }
                // Resolve metadata before replacing a working class loader.
                manager.getSourceInfo(source)
                manager.registerSource(source)
                loaded[key] = next
                failures.remove(key)
                try { previous?.close() } catch (e: java.io.IOException) {
                    System.err.println("Could not close previous loader for $key: ${e.message}")
                }
                return source
            } catch (error: Throwable) {
                next.close()
                throw error
            }
        } catch (error: Throwable) {
            if (error !is Exception && error !is LinkageError) throw error
            val cause = error.cause ?: error
            failures[key] = redact(cause.message ?: cause.javaClass.simpleName).take(500)
            throw IllegalStateException("$key: ${failures[key]}", error)
        }
    }

    fun scan(force: Boolean = false): ReloadSummary {
        var count = 0
        val errors = mutableListOf<String>()
        for (entry in inventory()) {
            if (!entry.built) {
                if (entry.error != null) errors.add("${entry.target.key}: ${entry.error}")
                continue
            }
            try {
                if (load(entry.target, force || entry.error != null) != null) count++
            } catch (e: IllegalStateException) {
                errors.add(e.message ?: entry.target.key)
            }
        }
        return ReloadSummary(count, loaded.size, errors)
    }

    override fun close() {
        watcher.stopWatching()
        scope.cancel()
        loaded.values.forEach { it.close() }
        manager.close()
    }
}
