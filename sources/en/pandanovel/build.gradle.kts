listOf("en").map { lang ->
  Extension(
    name = "PandaNovel",
    versionCode = 6,
    useChapterReader = true,
    libVersion = "2",
    lang = lang,
    description = "",
    nsfw = false,
    icon = DEFAULT_ICON,
  )
}.also(::register)
