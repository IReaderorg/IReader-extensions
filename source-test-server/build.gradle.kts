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
val sourceTargets = tasks.register<WriteProperties>("writeSourceTargets") {
    destinationFile.set(layout.buildDirectory.file("generated/test-server/targets.properties"))
    encoding = "UTF-8"
}
rootProject.subprojects.filter {
    it.path.startsWith(":extensions:individual:") || it.path.startsWith(":extensions:multisrc:")
}.forEach { module ->
    module.pluginManager.withPlugin("extension-setup") {
        val extensionList: List<Extension> by module.extra
        val key = module.projectDir.relativeTo(rootProject.file("sources")).invariantSeparatorsPath
        val entries = extensionList.associate { ext ->
            "$key/${ext.flavor}" to listOf(ext.name, ext.lang, ext.sourceDir, ext.versionName).joinToString("\t")
        }
        sourceTargets.configure { properties(entries) }
    }
}
tasks.processResources { from(sourceTargets) }


tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// Print server info when running
tasks.named<JavaExec>("run") {
    doFirst {
        println("""
            |
            |╔══════════════════════════════════════════════════════════════════╗
            |║              🧪 IReader Source Test Server                       ║
            |╠══════════════════════════════════════════════════════════════════╣
            |║                                                                  ║
            |║  Starting server...                                              ║
            |║                                                                  ║
            |║  📍 API Tester:      http://localhost:8080                       ║
            |║  📖 Visual Browser:  http://localhost:8080/browse                ║
            |║  📋 Source Logs:     http://localhost:8080/api/logs              ║
            |║                                                                  ║
            |║  Press Ctrl+C to stop the server                                 ║
            |║                                                                  ║
            |╚══════════════════════════════════════════════════════════════════╝
            |
        """.trimMargin())
    }
}
