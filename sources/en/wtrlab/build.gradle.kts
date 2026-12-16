listOf("en").map { lang ->
    Extension(
        name = "WTRLab",
        versionCode = 1,
        libVersion = "2",
        lang = lang,
        description = "Read unlocked WTR-LAB chapters with guest Web Translation in WebView",
        nsfw = false,
        icon = "https://wtr-lab.com/assets/favicon/favicon-96x96.png",
    )
}.also(::register)
