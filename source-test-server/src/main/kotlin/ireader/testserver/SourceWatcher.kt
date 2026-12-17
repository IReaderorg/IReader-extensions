package ireader.testserver

import kotlinx.coroutines.*
import java.io.File
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.*
import java.nio.file.WatchService
import java.util.concurrent.TimeUnit

class SourceWatcher(
    private val root: File,
    private val scope: CoroutineScope,
    private val targets: List<BuildTarget>,
    private val submit: (BuildTarget) -> Unit,
) {
    private var watcher: WatchService? = null
    @Volatile private var job: Job? = null
    val isWatching get() = job?.isActive == true

    @Synchronized
    fun startWatching() {
        if (isWatching) return
        check(root.isDirectory) { "Sources directory missing" }
        val service = FileSystems.getDefault().newWatchService()
        watcher = service
        job = scope.launch(Dispatchers.IO) {
            try {
                registerTree(root, service)
                val pending = mutableMapOf<BuildTarget, Long>()
                while (isActive) {
                    val key = service.poll(200, TimeUnit.MILLISECONDS)
                    if (key != null) {
                        val dir = key.watchable() as Path
                        for (event in key.pollEvents()) {
                            val changed = dir.resolve(event.context() as? Path ?: continue).toFile()
                            if (event.kind() == ENTRY_CREATE && changed.isDirectory) {
                                registerTree(changed, service)
                            } else if (changed.extension == "kt" || changed.name == "build.gradle.kts") {
                                val relative = changed.relativeTo(root).invariantSeparatorsPath
                                targets.filter { it.affectedBy(relative) }.forEach {
                                    pending[it] = System.nanoTime()
                                }
                            }
                        }
                        key.reset()
                    }
                    val ready = pending.filterValues { System.nanoTime() - it >= 700_000_000L }.keys
                    ready.forEach { target ->
                        pending.remove(target)
                        submit(target)
                    }
                }
            } catch (_: ClosedWatchServiceException) {
                // Normal shutdown.
            } catch (e: Exception) {
                if (isActive) System.err.println("Source watcher stopped: ${e.message}")
            } finally {
                service.close()
            }
        }
    }

    private fun registerTree(dir: File, service: WatchService) {
        dir.walkTopDown().onEnter {
            it.name != "build" && !it.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(it.toPath())
        }.filter(File::isDirectory).forEach {
            it.toPath().register(service, ENTRY_MODIFY, ENTRY_CREATE, ENTRY_DELETE)
        }
    }

    @Synchronized
    fun stopWatching() {
        job?.cancel()
        job = null
        watcher?.close()
        watcher = null
    }
}
