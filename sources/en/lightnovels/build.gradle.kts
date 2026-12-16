listOf("en").map { lang ->
  Extension(
    name = "LightNovelsMe",
    versionCode = 7,
    libVersion = "2",
    lang = lang,
    description = "",
    nsfw = false,
    icon = DEFAULT_ICON,
    assetsDir = "en/lightnovels/main/assets",
  )
}.also(::register)
