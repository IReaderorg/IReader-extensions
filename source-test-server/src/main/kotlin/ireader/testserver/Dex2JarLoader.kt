package ireader.testserver

import com.googlecode.d2j.dex.Dex2jar
import com.googlecode.d2j.reader.MultiDexFileReader
import com.googlecode.dex2jar.tools.BaksmaliBaseDexExceptionHandler
import ireader.core.source.CatalogSource
import ireader.core.source.Dependencies
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Convert trusted local APKs. Cache by content, never by display name or timestamp. */
class Dex2JarLoader(private val cache: File) {
    class Loaded(
        val source: CatalogSource,
        private val loader: URLClassLoader,
        val apkHash: String?,
    ) : AutoCloseable {
        override fun close() = loader.close()
    }

    fun load(apk: File, dependencies: Dependencies): Loaded =
        checkNotNull(loadIfChanged(apk, dependencies, null))

    /** Hash the exact bytes used for conversion, even when an external rebuild reused the same filename. */
    fun loadIfChanged(apk: File, dependencies: Dependencies, previousHash: String?): Loaded? {
        val bytes = apk.readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        if (hash == previousHash) return null
        val jar = cache.resolve("frames-$hash.jar")
        if (!jar.isFile) {
            cache.mkdirs()
            val temp = Files.createTempFile(cache.toPath(), "source-", ".jar")
            try {
                // Match IReader's DesktopCatalogLoader / Dex2JarConverter on a verifying JVM.
                // Its InputStream overload exposes the padded backing array on large archives.
                Dex2jar.from(MultiDexFileReader.open(bytes))
                    .withExceptionHandler(BaksmaliBaseDexExceptionHandler())
                    .reUseReg(false)
                    .topoLogicalSort()
                    .skipDebug(true)
                    .optimizeSynchronized(false)
                    .printIR(false)
                    .noCode(false)
                    .skipExceptions(false)
                    .computeFrames(true)
                    .to(temp)
                ZipFile(temp.toFile()).use { zip ->
                    check(zip.getEntry("tachiyomix/extension/Extension.class") != null) { "Missing extension class" }
                }
                Files.move(temp, jar.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        return openJar(jar, dependencies, hash)
    }

    fun openJar(jar: File, dependencies: Dependencies, apkHash: String? = null): Loaded {
        val loader = URLClassLoader(arrayOf(jar.toURI().toURL()), javaClass.classLoader)
        try {
            val entry = loader.loadClass("tachiyomix.extension.Extension").asSubclass(CatalogSource::class.java)
            val source = entry.getConstructor(Dependencies::class.java).newInstance(dependencies)
            return Loaded(source, loader, apkHash)
        } catch (failure: Throwable) {
            loader.close()
            throw failure
        }
    }
}
