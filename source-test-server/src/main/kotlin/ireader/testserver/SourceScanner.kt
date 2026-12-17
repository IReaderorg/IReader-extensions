package ireader.testserver

import kotlinx.serialization.Serializable
import java.io.File

/** The build registers every supported flavor, including targets without a debug APK. */
class SourceScanner(private val workspace: ServerWorkspace) {
    companion object {
        fun findSourcesDir(): File = generateSequence(File(".").canonicalFile) { it.parentFile }
            .firstOrNull { it.resolve("settings.gradle.kts").isFile && it.resolve("sources").isDirectory }
            ?.resolve("sources") ?: error("Start the tester inside the IReader-extensions checkout.")
    }

    fun scanAvailableSources(): List<AvailableSource> = workspace.inventory().map { entry ->
        val target = entry.target
        val loaded = entry.sourceId?.toLongOrNull()?.let(workspace.manager::getSource)
        AvailableSource(
            target.name, target.lang, entry.sourceId ?: target.registeredId,
            (loaded as? ireader.core.source.HttpSource)?.baseUrl.orEmpty(),
            target.nsfw, "sources/${target.module}/${target.sourceDir}", entry.built,
            target.command(workspace.root).joinToString(" ")
        )
    }

    fun scanSourceFiles(): List<SourceFileInfo> = workspace.targets.flatMap { target ->
        listOf("main", target.sourceDir).distinct().flatMap { folder ->
            val dir = workspace.root.resolve("sources/${target.module}/$folder/src")
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.mapNotNull { file ->
                val content = file.readText()
                if (!content.contains("@Extension") && !content.contains("@MadaraSource")) return@mapNotNull null
                val className = Regex("""\bclass\s+(\w+)""").find(content)?.groupValues?.get(1)
                    ?: return@mapNotNull null
                val pkg = Regex("""(?m)^package\s+([\w.]+)""").find(content)?.groupValues?.get(1).orEmpty()
                val type = listOf("MadaraSource", "SourceFactory", "ParsedHttpSource", "HttpSource")
                    .firstOrNull { it in content } ?: "CatalogSource"
                val source = target.registeredId.toLongOrNull()?.let(workspace.manager::getSource)
                SourceFileInfo(
                    target.name, className, target.lang, (source as? ireader.core.source.HttpSource)?.baseUrl.orEmpty(),
                    type, file.relativeTo(workspace.root).invariantSeparatorsPath, pkg
                )
            }.toList()
        }
    }
}

@Serializable
data class AvailableSource(
    val name: String,
    val lang: String,
    val id: String,
    val baseUrl: String,
    val nsfw: Boolean,
    val path: String,
    val hasCompiledClasses: Boolean,
    val assembleCommand: String = ""
)

@Serializable
data class SourceFileInfo(
    val name: String,
    val className: String,
    val lang: String,
    val baseUrl: String,
    val sourceType: String,
    val filePath: String,
    val packageName: String
)
