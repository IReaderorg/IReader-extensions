pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files("../../gradle/libs.versions.toml")) }
    }
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") { content { includeModule("com.github.mihonapp", "injekt") } }
    }
}
rootProject.name = "SourceCheck"
