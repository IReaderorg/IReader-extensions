listOf("tu").map { lang ->
    Extension(
        name = "FenrirScans",
        versionCode = 1,
        libVersion = "2",
        lang = lang,
        description = "Fenrir Scans Türkçe romanları",
        nsfw = true,
        icon = DEFAULT_ICON,
    )
}.also(::register)
