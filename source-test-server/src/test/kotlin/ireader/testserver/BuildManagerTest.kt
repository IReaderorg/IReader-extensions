package ireader.testserver

import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class BuildManagerTest {
    private val shared = BuildTarget("multisrc/family/example-en", "Display Name", "en", "example", "2.1")
    private val individual = BuildTarget("ar/folder/ar", "Display Name", "ar", "main", "2.1")

    @Test
    fun matchesOnlyRealVariantsAndInputs() {
        assertEquals(":extensions:multisrc:family:assembleExample-enDebug", shared.task)
        assertEquals(":extensions:individual:ar:folder:assembleArDebug", individual.task)
        assertTrue(shared.affectedBy("multisrc/family/main/src/Parser.kt"))
        assertTrue(shared.affectedBy("multisrc/family/example/src/Example.kt"))
        assertFalse(shared.affectedBy("multisrc/family/other/src/Other.kt"))
        assertFalse(shared.affectedBy("multisrc/family/build/generated/Generated.kt"))
        assertFalse(shared.affectedBy("multisrc/family/src/test/Test.kt"))
        assertTrue(individual.affectedBy("ar/folder/main/src/Example.kt"))
        assertFailsWith<IllegalArgumentException> { shared.copy(key = "ar/../en") }
        assertFailsWith<IllegalArgumentException> { shared.copy(key = "ar/a&b/en") }
    }

    @Test
    fun platformWrapperRunsOnlySelectedBuild() {
        val dir = Files.createTempDirectory("wrapper").toFile()
        try {
            dir.resolve("gradlew").createNewFile()
            dir.resolve("gradlew.bat").createNewFile()
            val command = shared.command(dir, windows = true)
            assertEquals(listOf("cmd.exe", "/d", "/c", ".\\gradlew.bat"), command.take(4))
            assertEquals("./gradlew", shared.command(dir, windows = false).first())
            assertTrue("-PsourceModules=multisrc/family" in command)
            assertTrue(shared.task in command)
            assertEquals(listOf("-x", "install"), command.takeLast(2))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun correctApkSelectedByOutputMetadata() {
        val dir = Files.createTempDirectory("apks").toFile()
        try {
            val output = dir.resolve("sources/ar/folder/build/outputs/apk/ar/debug").apply { mkdirs() }
            val metadata = output.resolve("output-metadata.json")
            output.resolve("old.apk").createNewFile()
            assertNull(individual.apk(dir))
            val current = output.resolve("current.apk").apply { createNewFile() }
            val target = individual.copy(packageName = "ireader.folder.ar")
            metadata.writeText("""{"applicationId":"ireader.folder.ar","elements":[{"versionName":"2.1","outputFile":"current.apk"}]}""")
            assertEquals(current, target.apk(dir))
            assertNull(target.copy(version = "2.2").apk(dir))
            assertNull(target.copy(packageName = "ireader.other.ar").apk(dir))
            assertEquals(current, individual.apk(dir))
            metadata.writeText("""{"elements":[{"versionName":"2.1","outputFile":"../escape.apk"}]}""")
            assertNull(individual.apk(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unchangedArtifactSkipsConversionAndChangedContentsDoNot() {
        val dir = Files.createTempDirectory("rescan").toFile()
        try {
            val apk = dir.resolve("same.apk").apply { writeText("first") }
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(apk.readBytes()).toHexString()
            val loader = Dex2JarLoader(dir)
            SourceManager().use { manager ->
                val dependencies = manager.dependencies("shared")
                assertNull(loader.loadIfChanged(apk, dependencies, hash))
                apk.writeText("other")
                // The deliberately invalid replacement must be passed through conversion.
                assertFails { loader.loadIfChanged(apk, dependencies, hash) }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun BuildManager.await(id: String): BuildStatus = withTimeout(5000) {
        while (status(id)?.state !in listOf("failed", "succeeded", "cancelled")) delay(5)
        checkNotNull(status(id))
    }

    @Test
    fun stableSourceIdsStillCompleteBuilds() = runBlocking {
        val manager = BuildManager(this, {}, { "9223372036854775806" })
        val first = manager.start(shared)
        val second = manager.start(shared)
        assertNotEquals(first.id, second.id)
        assertEquals("succeeded", manager.await(first.id).state)
        assertEquals("9223372036854775806", manager.await(second.id).sourceId)
    }

    @Test
    fun failureAndCancellationNeverTriggerReload() = runBlocking {
        val manager = BuildManager(this, { if (it == individual) error("bad input") else awaitCancellation() },
            { error("must never load") })
        val blocked = manager.start(shared)
        val queued = manager.start(shared)
        val failure = manager.start(individual)
        assertTrue(manager.cancel(queued.id))
        assertTrue(manager.cancel(blocked.id))
        assertEquals("cancelled", manager.await(queued.id).state)
        assertEquals("cancelled", manager.await(blocked.id).state)
        assertEquals("bad input", manager.await(failure.id).message)
    }

    @Test
    fun wrapperTimeoutIsBounded() = runBlocking {
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val start = System.nanoTime()
        val error = assertFailsWith<IllegalStateException> {
            runBuild(File("."), listOf(java, "-cp", File(Sleep::class.java.protectionDomain.codeSource.location.toURI()).path + File.pathSeparator +
                File(Unit::class.java.protectionDomain.codeSource.location.toURI()).path,
                Sleep::class.java.name), timeoutSeconds = 1)
        }
        assertTrue(error.message.orEmpty().contains("exceeded"))
        assertTrue(System.nanoTime() - start < 10_000_000_000L)
    }

    object Sleep {
        @JvmStatic fun main(args: Array<String>) = Thread.sleep(20_000)
    }
}
