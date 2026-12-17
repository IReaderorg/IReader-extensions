listOf("ar").map { lang ->
    Extension(
        name = "NovelParadise",
        versionCode = 11,
        useChapterReader = true,
        libVersion = "2",
        lang = lang,
        description = "NovelParadise - جنة الروايات",
        nsfw = false,
        icon = DEFAULT_ICON,
    )
}.also(::register)
