listOf("en").map { lang ->
  Extension(
    name = "Ranobes",
    versionCode = 12,
    useChapterReader = true,
    libVersion = "2",
    lang = lang,
    description = "",
    nsfw = false,
    icon = DEFAULT_ICON,
  )
}.also(::register)
