// Standalone, opt-in project. It is not part of the extension or release build.
buildscript {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
    dependencies {
        classpath(libs.android.gradle)
        classpath(libs.gradle)
    }
}
apply(plugin = "com.android.application")

extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
    namespace = "org.ireader.tools.sourcecheck"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    sourceSets["main"].assets.directories.add(providers.gradleProperty("sampleAssets").get())
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    packaging.resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/*.kotlin_module")
}

configurations.all { exclude(group = "io.github.ireaderorg", module = "ksoup") }
dependencies {
    "implementation"(libs.bundles.kmp.common)
    "implementation"(libs.ktor.okhttp)
    "implementation"(libs.okhttp)
    "implementation"(libs.ktor.contentNegotiation)
    "implementation"(libs.ktor.serialization)
    "implementation"(libs.kotlinx.coroutines.android)
}
