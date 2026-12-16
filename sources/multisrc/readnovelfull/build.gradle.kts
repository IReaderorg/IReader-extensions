listOf(
    Extension(
        name = "AllNovel",
        versionCode = 1,
        libVersion = "2",
        lang = "en",
        description = "Read novels online",
        nsfw = false,
        icon = DEFAULT_ICON,
        assetsDir = "multisrc/readnovelfull/allnovel/assets",
        sourceDir = "allnovel",
    ),
    Extension(
        name = "LibRead",
        versionCode = 1,
        libVersion = "2",
        lang = "en",
        description = "Read novels online",
        nsfw = false,
        icon = DEFAULT_ICON,
        assetsDir = "multisrc/readnovelfull/libread/assets",
        sourceDir = "libread",
    ),
).also(::register)
