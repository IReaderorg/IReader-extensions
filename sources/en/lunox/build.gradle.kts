listOf("en").map { lang ->
    Extension(
        name = "Lunox",
        versionCode = 1,
        libVersion = "2",
        lang = lang,
        description = "Read free chapters from Lunox Novels",
        nsfw = false,
        icon = "https://media.lunoxscans.com/file/lunox-media/brand_c4d68620f1897ce0f4b77085_192.png",
    )
}.also(::register)
