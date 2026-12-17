listOf("en").map { lang ->
  Extension(
    name = "MtlNation",
    versionCode = 11,
    useChapterReader = true,
    libVersion = "2",
    lang = lang,
    description = "",
    nsfw = false,
    icon = DEFAULT_ICON,
  )
}.also(::register)
