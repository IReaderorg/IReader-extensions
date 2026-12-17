package ireader.testserver

import com.googlecode.d2j.reader.MultiDexFileReader
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.parser.Parser
import kotlinx.serialization.json.*
import net.dongliu.apk.parser.ApkFile
import java.io.File

/** Offline compatibility check. Use only with trusted builds: this instantiates extension code. */
fun checkCatalog(directory: File) {
    val entries = Json.parseToJsonElement(directory.resolve("index.min.json").readText()).jsonArray
    require(entries.isNotEmpty()) { "Catalog is empty" }
    val loader = Dex2JarLoader(File("build/loader-check"))
    var failures = 0
    var jars = 0
    SourceManager().use { manager ->
        for (element in entries) {
            val item = element.jsonObject
            fun field(key: String) = item.getValue(key).jsonPrimitive.content
            val name = field("apk")
            require(File(name).name == name && name.endsWith(".apk"))
            val apk = directory.resolve("apk/$name")
            val jar = directory.resolve("jar/${name.removeSuffix(".apk")}.jar")
            val deps = manager.dependencies(field("pkg"))
            fun verify(kind: String, check: () -> Unit) {
                try {
                    check()
                } catch (failure: Throwable) {
                    if (failure !is Exception && failure !is LinkageError) throw failure
                    failures++
                    val cause = failure.cause ?: failure
                    System.err.println("$name $kind: ${cause.javaClass.simpleName} ${cause.message?.lineSequence()?.firstOrNull()}")
                }
            }
            verify("manifest") {
                ApkFile(apk).use { parsed ->
                    val meta = parsed.apkMeta
                    check(meta.usesFeatures.any { it.name == "ireader" }) { "Missing ireader feature" }
                    check(meta.packageName == field("pkg")) { "Package mismatch" }
                    check(meta.versionName.substringBefore('.') == "2") { "Unsupported extension API" }
                    check(meta.versionCode.toString() == field("code") && meta.versionName == field("version")) { "Version mismatch" }
                    val metadata = Ksoup.parse(parsed.manifestXml, Parser.xmlParser())
                        .select("application meta-data").associate { it.attr("android:name") to it.attr("android:value") }
                    check(metadata["source.class"] == "tachiyomix.extension.Extension") { "Missing extension entry point" }
                }
            }
            fun inspect(loaded: Dex2JarLoader.Loaded) = loaded.use {
                val info = manager.getSourceInfo(it.source)
                check(info.id == field("id")) { "Runtime ID ${info.id} differs from catalog ${field("id")}" }
                check(info.lang == field("lang")) { "Runtime language ${info.lang} differs from catalog ${field("lang")}" }
            }
            // IReader's APK-only desktop fallback uses the InputStream overload.
            // Exercise it as well as the server's exact-length byte array conversion.
            verify("desktop stream") {
                apk.inputStream().use { MultiDexFileReader.open(it) }
            }
            verify("dex") { inspect(loader.load(apk, deps)) }
            if (jar.isFile) {
                jars++
                verify("jar") { inspect(loader.openJar(jar, deps)) }
            }
        }
    }
    println("Checked ${entries.size} manifests, ${entries.size} APK loaders and $jars JVM JARs. Failures: $failures")
    check(failures == 0) { "Incompatible catalog artifacts" }
}
