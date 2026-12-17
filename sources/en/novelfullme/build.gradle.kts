listOf("en").map { lang ->
  Extension(
    name = "NovelFullMe",
    versionCode = 4,
    libVersion = "2",
    lang = lang,
    description = "Read the NovelFull.me library on NovelBuddy.me",
    nsfw = false,
    icon = DEFAULT_ICON,
  )
}.also(::register)

// Both source IDs now use the same catalogue. Keep independent APKs for existing libraries.
extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
    sourceSets.getByName("main").kotlin.directories.add("../novelbuddy/main/src/ireader/novelbuddy/shared")
}
