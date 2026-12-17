listOf("en").map { lang ->
    Extension(
        name = "Novelfire",
        versionCode = 23,
        useChapterReader = true,
        libVersion = "2",
        lang = lang,
        description = "Read novels from Novel Fire",
        nsfw = false,
        icon = DEFAULT_ICON,
        assetsDir = "en/novelfire/main/assets",
    )
}.also(::register)
