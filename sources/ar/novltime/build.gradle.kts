listOf("ar").map { lang ->
    Extension(
        name = "NovelTime",
        versionCode = 2,
        libVersion = "2",
        lang = lang,
        description = "نوفل تايم - روايات ويب مترجمة للعربية",
        nsfw = false,
        icon = DEFAULT_ICON,
        assetsDir = "ar/novltime/main/assets",
    )
}.also(::register)
