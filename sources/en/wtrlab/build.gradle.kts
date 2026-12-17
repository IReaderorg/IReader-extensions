listOf("en").map { lang ->
    Extension(
        name = "WTRLab",
        versionCode = 3,
        useChapterReader = true,
        libVersion = "2",
        lang = lang,
        description = "Read unlocked WTR-LAB chapters with guest Web Translation",
        nsfw = false,
        icon = "https://wtr-lab.com/assets/favicon/favicon-96x96.png",
    )
}.also(::register)
