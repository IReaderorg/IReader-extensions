listOf("en").map { lang ->
    Extension(
        name = "Novelfire",
        versionCode = 21,
        libVersion = "2",
        lang = lang,
        description = "Read novels from Novel Fire",
        nsfw = false,
        icon = DEFAULT_ICON,
        assetsDir = "en/novelfire/main/assets",
    )
}.also(::register)
