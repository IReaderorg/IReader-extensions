listOf(
    Extension(
        name = "LnMakineCeviri",
        versionCode = 1,
        libVersion = "2",
        lang = "tu",
        description = "Türkçe Novel Oku Makine Çeviri",
        nsfw = true,
        icon = DEFAULT_ICON,
        sourceDir = "lnmakineceviri",
    ),
    Extension(
        name = "TurkceNovelOku",
        versionCode = 1,
        libVersion = "2",
        lang = "tu",
        description = "Türkçe Novel Oku",
        nsfw = true,
        icon = DEFAULT_ICON,
        sourceDir = "turkcenoveloku",
    ),
).also(::register)
