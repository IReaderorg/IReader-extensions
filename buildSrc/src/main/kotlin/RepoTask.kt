import com.googlecode.d2j.dex.Dex2jar
import com.googlecode.d2j.reader.MultiDexFileReader
import com.googlecode.dex2jar.tools.BaksmaliBaseDexExceptionHandler
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.Internal
import org.gradle.process.ExecOperations
import javax.inject.Inject
import org.gradle.api.tasks.TaskAction
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

/*
    Copyright (C) 2018 The Tachiyomi Open Source Project

    This Source Code Form is subject to the terms of the Mozilla Public
    License, v. 2.0. If a copy of the MPL was not distributed with this
    file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

@OptIn(ExperimentalSerializationApi::class)
abstract class RepoTask : DefaultTask() {

    private val prettyJson by lazy {
        Json {
            prettyPrint = true
            prettyPrintIndent = "  "
        }
    }

    @get:Inject abstract val execOperations: ExecOperations
    @get:Internal abstract val aapt2Executable: RegularFileProperty
    @get:Internal abstract val apkFiles: ConfigurableFileCollection
    @get:Internal abstract val jarFiles: ConfigurableFileCollection
    @get:Internal val sourceRoot: File = project.rootDir
    @get:Internal val output: File = project.layout.buildDirectory.dir("repo").get().asFile

    // No up-to-date shortcut. Icons and the separately produced JS bundle may also change.
    @TaskAction
    fun generate() {
        val repoDir = output
        val apkDir = repoDir.resolve("apk")
        val iconDir = repoDir.resolve("icon")
        val jsDir = repoDir.resolve("js")

        val apks = apkFiles.files
        val jars = jarFiles.files
        check(apks.isNotEmpty()) { "No extension variants registered" }
        check(apks.map { it.nameWithoutExtension }.toSet() == jars.map { it.nameWithoutExtension }.toSet()) {
            "Every extension APK needs a matching JVM JAR"
        }
        repoDir.deleteRecursively()
        copyArtifacts(apks, apkDir)
        copyArtifacts(jars, repoDir.resolve("jar"))
        val jsSources = generateJsBundles(jsDir)
        val badgings = ensureValidState(apkDir.listFiles().orEmpty().map(::parseBadging))
        extractIcons(apkDir, iconDir, badgings)
        generateRepo(repoDir, badgings, jsSources)
        createGitignore(repoDir)
    }

    private fun copyArtifacts(files: Set<File>, destination: File) {
        destination.mkdirs()
        files.forEach { file ->
            check(file.isFile) { "Missing artifact $file" }
            file.copyTo(destination.resolve(file.name))
        }
    }

    private fun createGitignore(repoDir: File) {
        File(repoDir, ".gitignore").writeText("""
            # Ignore nothing - all files should be committed
            !*
        """.trimIndent())
    }

    /**
     * Generate JS bundles for iOS and return list of JS source info.
     *
     * All JS-enabled sources are compiled into a single bundle (sources-bundle.js).
     * Each source has its own init function (e.g., initFreeWebNovelKmp).
     * The iOS app loads the bundle once and calls the appropriate init function.
     */
    private fun generateJsBundles(jsDir: File): List<JsSourceInfo> {
        jsDir.mkdirs()
        val jsSources = mutableListOf<JsSourceInfo>()

        // Copy webpack bundled JS from js-sources module (self-contained, includes all deps)
        val webpackDir = File(sourceRoot, "js-sources/build/kotlin-webpack/js/productionExecutable")
        val jsSourcesDistDir = File(sourceRoot, "js-sources/build/js-dist")

        if (webpackDir.exists()) {
            print("Copying JS sources from js-sources module (webpack bundle)...\n")

            // Parse the js-sources index (written by :js-sources:createSourceIndex).
            // The module emits js-index.json / js-index.min.json as a flat array; the
            // older index.json shape is still accepted for backwards compatibility.
            val indexFile = listOf("js-index.json", "js-index.min.json", "index.json")
                .map { File(jsSourcesDistDir, it) }
                .firstOrNull { it.exists() }
            if (indexFile != null) {
                try {
                    val indexJson = parseJsIndex(indexFile.readText())

                    // Copy the single webpack bundle (contains ALL sources)
                    val bundleFile = File(webpackDir, "sources-bundle.js")
                    if (bundleFile.exists()) {
                        val destFile = File(jsDir, "sources-bundle.js")
                        bundleFile.copyTo(destFile, overwrite = true)
                        print("  - ${destFile.name} (${destFile.length() / 1024}KB) - contains ${indexJson.size} source(s)\n")

                        // Copy source map
                        val mapFile = File(webpackDir, "sources-bundle.js.map")
                        if (mapFile.exists()) {
                            mapFile.copyTo(File(jsDir, "sources-bundle.js.map"), overwrite = true)
                        }

                        // Add each source to the index (all use the same bundle file)
                        indexJson.forEach { source ->
                            jsSources.add(source.copy(file = "sources-bundle.js"))
                            print("    - ${source.name} (${source.lang}) -> ${source.initFunction}()\n")
                        }
                    }
                } catch (e: Exception) {
                    print("Warning: Could not parse js-sources index.json: ${e.message}\n")
                }
            } else {
                // Fallback: copy the bundle even when the index is missing, keeping the
                // canonical name so the deployed js/ directory stays consistent.
                print("Warning: js-sources index not found in ${jsSourcesDistDir.absolutePath}\n")
                val bundleFile = File(webpackDir, "sources-bundle.js")
                if (bundleFile.exists()) {
                    val destFile = File(jsDir, "sources-bundle.js")
                    bundleFile.copyTo(destFile, overwrite = true)
                    print("  - ${destFile.name} (${destFile.length() / 1024}KB)\n")
                }
            }
        } else {
            print("No JS bundles found. Run ':js-sources:jsBrowserProductionWebpack' first to generate JS output.\n")
        }

        return jsSources
    }

    private fun parseBadging(apkFile: File): Badging {

        val lines = ByteArrayOutputStream().use { outStream ->
            execOperations.exec {
                commandLine(
                    aapt2Executable.get().asFile,
                    "dump",
                    "badging",
                    "--include-meta-data",
                    apkFile.absolutePath
                )
                standardOutput = outStream
            }
            outStream.toString().lines()
        }
        val appResources = ByteArrayOutputStream().use { outStream ->
            execOperations.exec {
                commandLine(
                    aapt2Executable.get().asFile,
                    "dump",
                    "resources",
                    apkFile.absolutePath
                )
                standardOutput = outStream
            }
            outStream.toString().lines()
        }

        val (pkgName, vcode, vname) = PACKAGE.find(lines.first())!!.destructured

        val resourceIcon = appResources
            .firstOrNull { it.endsWith("type=PNG") && it.contains("xxxhdpi") }
            ?.let { it ->
                RESOURCE_ICON.find(it)?.groupValues.let {
                    it?.getOrNull(1)
                }
            }

        val iconPath = lines.lastOrNull { it.startsWith("application-icon-") }
            ?.let { it -> APPLICATION_ICON.find(it)?.groupValues.let { it?.get(1) } }

        val metadata = lines
            .filter { it.startsWith("meta-data") }
            .mapNotNull { line ->
                METADATA.find(line)?.groupValues?.let { value ->
                    Metadata(
                        value[1],
                        value[2]
                    )
                }
            }

        val id = metadata.first { it.name == "source.id" }.value.drop(1).toLong()
        val sourceName = metadata.first { it.name == "source.name" }.value
        val lang = metadata.first { it.name == "source.lang" }.value
        val description = metadata.find { it.name == "source.description" }?.value.orEmpty()
        val nsfw = metadata.first { it.name == "source.nsfw" }.value == "1"
        val sourceDir = metadata.firstOrNull { it.name == "source.dir" }?.value
        val assetsDir = metadata.firstOrNull { it.name == "source.assets" }?.value
        return Badging(
            pkgName,
            apkFile.name,
            sourceName,
            id,
            lang,
            vcode.toInt(),
            vname,
            description,
            nsfw,
            iconResourcePath = resourceIcon ?: iconPath,
            sourceDir = sourceDir,
            assetsDir = assetsDir
        )
    }

    private fun ensureValidState(badgings: List<Badging>): List<Badging> {
        // A few disabled migrations still have both individual and family registrations.
        // Keep the newest build for a package. Publication validates uniqueness across chunks
        // after applying the disabled-source list.
        val selected = badgings.groupBy { it.pkg }.map { (pkg, versions) ->
            val latest = versions.maxOf { it.code }
            versions.singleOrNull { it.code == latest }
                ?: error("Ambiguous versions of $pkg at code $latest")
        }
        val ids = selected.groupBy { it.id }.filterValues { it.size > 1 }
        check(ids.isEmpty()) { "Duplicate source IDs: ${ids.keys}" }
        selected.forEach {
            check(it.version.substringBefore('.') == "2") { "Unsupported API version in ${it.apk}" }
        }
        return selected
    }

    private fun extractIcons(apkDir: File, destDir: File, badgings: List<RepoTask.Badging>) {
        destDir.mkdirs()
        badgings.forEach { badging ->
            print("Generating Icon for ${badging.name}...\n")
            val apkFile = File(apkDir, badging.apk)
            val packageName = badging.pkg.substringAfter(".").substringBefore(".")
            val destFile = File(destDir, "${apkFile.nameWithoutExtension}.png")

            // Priority 1: Try assets folder from source directory first
            var iconFound = false

            if (!badging.assetsDir.isNullOrBlank()) {
                // Use assetsDir if specified (for multisrc)
                print("Trying assets from ${badging.assetsDir}...\n")
                val assetsPath = File("${sourceRoot}/sources/${badging.assetsDir}")
                val assetIcon = assetsPath.walkTopDown().find { it.extension == "png" }
                if (assetIcon != null && assetIcon.exists()) {
                    assetIcon.copyTo(destFile, overwrite = true)
                    iconFound = true
                    print("Got icon from assetsDir: ${assetIcon.path}\n")
                }
            }

            if (!iconFound) {
                // Try source's assets folder
                val sourceAssetsPath = File("${sourceRoot}/sources/${badging.lang}/${packageName}/${badging.sourceDir}/assets")
                val sourceIcon = sourceAssetsPath.listFiles()?.find { it.extension == "png" }
                if (sourceIcon != null && sourceIcon.exists()) {
                    sourceIcon.copyTo(destFile, overwrite = true)
                    iconFound = true
                    print("Got icon from source assets: ${sourceIcon.path}\n")
                }
            }

            // Priority 2: Try xxxhdpi resource from APK (skip mdpi placeholder)
            if (!iconFound && badging.iconResourcePath != null && badging.iconResourcePath.contains("xxxhdpi")) {
                print("Getting xxxhdpi icon from APK for ${badging.name}...\n")
                try {
                    ZipFile(apkFile).use { zip ->
                        val icon = zip.getEntry(badging.iconResourcePath)
                        if (icon != null) {
                            zip.getInputStream(icon).use { input ->
                                destFile.outputStream().use { input.copyTo(it) }
                            }
                            iconFound = true
                        }
                    }
                } catch (e: Exception) {
                    print("Failed to extract icon from APK: ${e.message}\n")
                }
            }

            if (!iconFound) {
                print(
                    "WARNING: There is no Icon for $packageName, ${apkFile.nameWithoutExtension}" +
                        " Make sure that app has same name in build.gradle.kts as subproject name\n"
                )
            }
        }
    }

    private fun generateRepo(repoDir: File, badgings: List<Badging>, jsSources: List<JsSourceInfo>) {
        val sortedBadgings = badgings.sortedBy { it.pkg }
        // The JS index lives under js/ (next to the bundle), not at the repo root.
        // build_js.yml deploys js-dist/* into repov2/js/, and IReader's
        // CatalogGithubApi rewrites .../index.min.json -> .../js/js-index.min.json.
        val jsDir = File(repoDir, "js").apply { mkdirs() }

        // Generate index.min.json as a flat array for backward compatibility with merge script
        // The merge script expects: [{"pkg":...}, {"pkg":...}]
        File(repoDir, "index.min.json").writer().use {
            it.write(Json.encodeToString(sortedBadgings))
        }

        File(repoDir, "index.json").writer().use {
            it.write(prettyJson.encodeToString(sortedBadgings))
        }

        // Generate separate JS index if there are JS sources.
        // Shape matches what the iOS runtime consumes: a flat array of source entries.
        if (jsSources.isNotEmpty()) {
            val repoJsSources = jsSources.map { source ->
                RepoJsSource(
                    pkg = source.pkg ?: source.id,
                    name = source.name,
                    id = source.sourceId ?: 0L,
                    lang = source.lang,
                    code = source.code,
                    version = source.version,
                    description = source.description,
                    nsfw = source.nsfw,
                    file = source.file,
                    initFunction = source.initFunction,
                    iconUrl = source.iconUrl
                )
            }
            File(jsDir, "js-index.json").writer().use {
                it.write(prettyJson.encodeToString(repoJsSources))
            }
            File(jsDir, "js-index.min.json").writer().use {
                it.write(Json.encodeToString(repoJsSources))
            }
        }

        print("Generated repo index with ${sortedBadgings.size} extensions and ${jsSources.size} JS sources\n")
    }

    companion object {
        val PACKAGE =
            Regex("^package: name='([^']+)' versionCode='([0-9]*)' versionName='([^']*)'.*$")
        val METADATA = Regex("^meta-data: name='([^']*)' value='([^']*)")
        val APPLICATION_ICON = Regex("^application-icon-\\d+:'([^']*)'$")
        val RESOURCE_ICON = Regex("\\(xxxhdpi\\) \\(file\\) (res/[A-Z]*.png) type=PNG")

        // The local deploy task can also be used with a standalone APK.
        fun dex2jar(dexFile: File, jarFile: File) {
            Dex2jar.from(MultiDexFileReader.open(dexFile.readBytes()))
                .withExceptionHandler(BaksmaliBaseDexExceptionHandler())
                .reUseReg(false)
                .topoLogicalSort()
                .skipDebug(true)
                .computeFrames(true)
                .to(jarFile.toPath())
        }
    }

    private data class Metadata(
        val name: String,
        val value: String,
    )

    @Serializable
    private data class Badging(
        val pkg: String,
        val apk: String,
        val name: String,
        val id: Long,
        val lang: String,
        val code: Int,
        val version: String,
        val description: String,
        val nsfw: Boolean,
        @Transient
        val iconResourcePath: String? = null,
        val sourceDir: String? = null,
        val assetsDir: String? = null,
    )

    // JS source info for iOS, as written into the repo's js-index.json.
    @Serializable
    private data class JsSourceInfo(
        val id: String,
        val name: String,
        val lang: String,
        val file: String,
        val initFunction: String,
        val pkg: String? = null,
        val code: Int? = null,
        val version: String? = null,
        val description: String? = null,
        val nsfw: Boolean = false,
        val iconUrl: String? = null,
        val sourceId: Long? = null,
    )

    /**
     * Entry shape emitted by :js-sources:createSourceIndex. The source id is numeric
     * there while the string form lives in "pkg", so "id" is read leniently.
     */
    @Serializable
    private data class JsIndexEntry(
        val id: JsonElement? = null,
        val pkg: String? = null,
        val name: String,
        val lang: String,
        val file: String,
        val initFunction: String,
        val code: Int? = null,
        val version: String? = null,
        val description: String? = null,
        val nsfw: Boolean = false,
        val iconUrl: String? = null,
    )

    /**
     * Parse a js-sources index, accepting both the flat-array shape written by
     * createSourceIndex and the older `{version, sources}` envelope.
     */
    private fun parseJsIndex(text: String): List<JsSourceInfo> {
        val entries = runCatching {
            Json { ignoreUnknownKeys = true }.decodeFromString<List<JsIndexEntry>>(text)
        }.getOrElse {
            Json { ignoreUnknownKeys = true }
                .decodeFromString<JsIndex>(text)
                .sources
                .map { s ->
                    JsIndexEntry(
                        id = JsonPrimitive(s.id),
                        name = s.name,
                        lang = s.lang,
                        file = s.file,
                        initFunction = s.initFunction,
                    )
                }
        }

        return entries.map { entry ->
            val stringId = entry.pkg
                ?: entry.id?.let { id ->
                    // Older indexes stored the slug directly; newer ones store a number.
                    (id as? JsonPrimitive)?.takeIf { it.isString }?.content
                }
                ?: entry.name.lowercase()

            JsSourceInfo(
                id = stringId,
                name = entry.name,
                lang = entry.lang,
                file = entry.file,
                initFunction = entry.initFunction,
                pkg = entry.pkg ?: stringId,
                code = entry.code,
                version = entry.version,
                description = entry.description,
                nsfw = entry.nsfw,
                iconUrl = entry.iconUrl,
                sourceId = (entry.id as? JsonPrimitive)?.content?.toLongOrNull(),
            )
        }
    }

    @Serializable
    private data class JsSection(
        val note: String,
        val sources: List<JsSourceInfo>
    )

    @Serializable
    private data class RepoIndex(
        val extensions: List<Badging>,
        val js: JsSection? = null
    )

    // For parsing the older {version, sources} js-sources index envelope.
    @Serializable
    private data class JsIndex(
        val version: Int = 1,
        val note: String? = null,
        val sources: List<JsIndexSource> = emptyList()
    )

    @Serializable
    private data class JsIndexSource(
        val id: String,
        val name: String,
        val lang: String,
        val file: String,
        val initFunction: String
    )

    // For writing the repo's js-index.json
    @Serializable
    private data class RepoJsSource(
        val pkg: String,
        val name: String,
        val id: Long,
        val lang: String,
        val code: Int? = null,
        val version: String? = null,
        val description: String? = null,
        val nsfw: Boolean = false,
        val file: String,
        val initFunction: String,
        val iconUrl: String? = null
    )
}
