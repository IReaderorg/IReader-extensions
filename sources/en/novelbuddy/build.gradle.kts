listOf("en").map { lang ->
    Extension(
        name = "Novelbuddy",
        versionCode = 12,
        libVersion = "2",
        lang = lang,
        description = "Read novels from NovelBuddy.me",
        nsfw = false,
        icon = DEFAULT_ICON,
        assetsDir = "en/novelbuddy/main/assets",
    )
}.also(::register)
