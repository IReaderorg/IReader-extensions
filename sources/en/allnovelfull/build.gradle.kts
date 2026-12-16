listOf("en").map { lang ->
  Extension(
    name = "AllNovelFull",
    versionCode = 4,
    libVersion = "2",
    lang = lang,
    description = "Read AllNovelFull on NOVGO",
    nsfw = false,
    icon = DEFAULT_ICON,

  )
}.also(::register)
