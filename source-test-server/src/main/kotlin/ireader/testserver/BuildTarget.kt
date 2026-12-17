package ireader.testserver

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File

@Serializable
data class BuildTarget(
    val key: String,
    val name: String,
    val lang: String,
    val sourceDir: String,
    val version: String,
    val registeredId: String = "",
    val nsfw: Boolean = false,
    val packageName: String = "",
) {
    init {
        require(key.split('/').let { parts ->
            parts.size == 3 && parts.all { it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*")) }
        }) { "Invalid build target $key" }
    }

    val module get() = key.substringBeforeLast('/')
    val flavor get() = key.substringAfterLast('/')
    val task: String get() {
        val prefix = if (module.startsWith("multisrc/")) "multisrc" else "individual"
        val path = if (prefix == "multisrc") module.substringAfter('/') else module.replace('/', ':')
        return ":extensions:$prefix:$path:assemble${flavor.replaceFirstChar { it.uppercase() }}Debug"
    }

    fun command(root: File, windows: Boolean = File.separatorChar == '\\'): List<String> {
        val file = if (windows) "gradlew.bat" else "gradlew"
        val wrapper = if (windows) listOf("cmd.exe", "/d", "/c", ".\\$file") else listOf("./$file")
        require(root.resolve(file).isFile) { "Gradle wrapper missing in $root" }
        return wrapper + listOf("-PsourceModules=$module", task, "--console=plain", "--max-workers=4", "-x", "install")
    }

    fun apk(root: File): File? {
        val dir = root.resolve("sources/$module/build/outputs/apk/$flavor/debug")
        val metadata = dir.resolve("output-metadata.json")
        // Avoid loading an older version left behind by a previous build.
        if (!metadata.isFile) return null
        val output = Json.parseToJsonElement(metadata.readText()).jsonObject
        val apk = output["elements"]?.jsonArray?.singleOrNull()?.jsonObject ?: return null
        if (packageName.isNotEmpty() && output["applicationId"]?.jsonPrimitive?.content != packageName) return null
        if (apk["versionName"]?.jsonPrimitive?.content != version) return null
        val file = apk["outputFile"]?.jsonPrimitive?.content ?: return null
        return dir.resolve(file).takeIf { it.parentFile == dir && it.extension == "apk" && it.isFile }
    }

    fun affectedBy(path: String): Boolean {
        if (!path.startsWith("$module/")) return false
        val local = path.removePrefix("$module/")
        val dir = local.substringBefore('/')
        return local == "build.gradle.kts" ||
            (local.endsWith(".kt") && (dir == "main" || dir == sourceDir))
    }

    companion object {
        fun registered(): List<BuildTarget> {
            val stream = checkNotNull(BuildTarget::class.java.getResourceAsStream("/targets.json"))
            return stream.bufferedReader().use { Json.decodeFromString<List<BuildTarget>>(it.readText()) }
        }
    }
}
