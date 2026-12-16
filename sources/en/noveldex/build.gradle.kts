listOf("en").map { lang ->
    Extension(
        name = "NovelDex",
        versionCode = 14,
        libVersion = "2",
        lang = lang,
        description = "Read novels and comics from NovelDex",
        nsfw = false,
        icon = DEFAULT_ICON,
    )
}.also(::register)
