// Standalone, opt-in project. It is not part of the extension or release build.
buildscript {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
    dependencies {
        classpath(libs.android.gradle)
        classpath(libs.gradle)
    }
}
apply(plugin = "com.android.application")
apply(plugin = "org.jetbrains.kotlin.android")

extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
    namespace = "org.ireader.tools.sourcecheck"
    compileSdk = 37
    defaultConfig {
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    sourceSets["main"].assets.srcDir(providers.gradleProperty("sampleAssets").get())
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging.resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/*.kotlin_module")
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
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
