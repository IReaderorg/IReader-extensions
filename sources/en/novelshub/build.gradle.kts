listOf("en").map { lang ->
    Extension(
        name = "Novelshub",
        versionCode = 3,
        libVersion = "2",
        lang = lang,
        description = "Read novels from Novelshub (NovelDex)",
        nsfw = true,
        icon = DEFAULT_ICON,
        assetsDir = "en/novelshub/main/assets",
    )
}.also(::register)

// Existing Novelshub libraries keep the old source ID after the site migration.
extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
    sourceSets.getByName("main").kotlin.directories.add("../noveldex/main/src/ireader/noveldex/shared")
}
