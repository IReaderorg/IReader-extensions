import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** An explicit developer action. Never run this as a side effect of an ordinary build. */
abstract class DeployTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val apk: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val jar: RegularFileProperty

    @get:Input
    abstract val packageName: Property<String>

    // This is an existing application directory. Never let Gradle clean or cache it.
    @get:Internal
    abstract val extensionDir: DirectoryProperty

    @TaskAction
    fun deploy() {
        val root = extensionDir.orNull?.asFile ?: desktopExtensions()
        check(root.isDirectory) { "Open IReader Desktop first or choose an existing -PextensionDir directory." }
        val pkg = packageName.get()
        val folder = root.resolve(pkg).toPath()
        Files.createDirectories(folder)
        Files.copy(apk.get().asFile.toPath(), folder.resolve("$pkg.apk"), REPLACE_EXISTING)
        Files.copy(jar.get().asFile.toPath(), folder.resolve("$pkg.jar"), REPLACE_EXISTING)
        logger.lifecycle("Deployed $pkg to $folder")
    }

    private fun desktopExtensions(): File {
        val os = System.getProperty("os.name").lowercase()
        val home = File(System.getProperty("user.home"))
        return when {
            os.startsWith("windows") -> File(checkNotNull(System.getenv("APPDATA")), "IReader/cache/Extensions")
            "mac" in os || "darwin" in os -> home.resolve("Library/Caches/IReader/Extensions")
            "linux" in os || "nix" in os || "aix" in os -> home.resolve(".cache/IReader/Extensions")
            else -> error("Specify the IReader Desktop -PextensionDir directory.")
        }
    }
}
