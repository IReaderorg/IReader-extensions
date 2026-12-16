listOf("tu").map { lang ->
    Extension(
        name = "NovelOkur",
        versionCode = 1,
        libVersion = "2",
        lang = lang,
        description = "Novel Okur Türkçe roman arşivi ve ücretsiz bölümleri",
        nsfw = true,
        icon = DEFAULT_ICON,
    )
}.also(::register)
