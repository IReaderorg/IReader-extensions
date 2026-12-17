plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

application {
    mainClass.set("ireader.testserver.MainKt")
}

dependencies {
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.ktor.server.testHost)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.contentNegotiation)
    implementation(libs.ktor.server.statusPages)

    // Ktor Client (for sources)
    implementation(libs.ktor.core)
    implementation(libs.ktor.okhttp)
    implementation(libs.okhttp)
    implementation(libs.ktor.contentNegotiation)
    implementation(libs.ktor.serialization)

    // HTML parsing
    implementation(libs.ksoup)

    // Serialization
    implementation(libs.serialization.json)

    // Coroutines
    implementation(libs.kotlinx.coroutines.core)

    // Logging
    implementation(libs.logback)
    implementation(libs.kermit)  // For source log capture

    // IReader core (for source interfaces)
    implementation(libs.ireader.core) {
        // The published JVM variant references an unpublished IReader project.
        exclude(group = "Infinity", module = "android-compat")
    }

    // DateTime
    implementation(libs.kotlinx.datetime)

    implementation(libs.dex2jar.translator)
    implementation(libs.dex2jar.tools)
    implementation(libs.apk.parser)
}

// Use the actual registrations, including aliases and multi-source flavors.
// The server never accepts a Gradle task or a filesystem path from the browser.
abstract class WriteSourceTargets : DefaultTask() {
    @get:Input abstract val targets: MapProperty<String, String>
    @get:OutputFile abstract val destination: RegularFileProperty

    @TaskAction
    fun generate() {
        destination.get().asFile.writeText(
            targets.get().toSortedMap().values.joinToString(",\n", "[\n", "\n]\n")
        )
    }
}

val sourceTargets = tasks.register<WriteSourceTargets>("writeSourceTargets") {
    destination.set(layout.buildDirectory.file("generated/test-server/targets.json"))
}
rootProject.subprojects.filter {
    it.path.startsWith(":extensions:individual:") || it.path.startsWith(":extensions:multisrc:")
}.forEach { module ->
    module.pluginManager.withPlugin("extension-setup") {
        val key = module.projectDir.relativeTo(rootProject.file("sources")).invariantSeparatorsPath
        val entries = module.registeredExtensions.associate { ext ->
            val target = "$key/" + ext.flavor
            target to groovy.json.JsonOutput.toJson(
                mapOf(
                    "key" to target, "name" to ext.name, "lang" to ext.lang,
                    "sourceDir" to ext.sourceDir, "version" to ext.versionName,
                    "registeredId" to ext.sourceId.toString(), "nsfw" to ext.nsfw,
                    "packageName" to ext.applicationId,
                )
            )
        }
        sourceTargets.configure { targets.putAll(entries) }
    }
}
tasks.processResources { from(sourceTargets) }

kotlin { jvmToolchain(21) }
