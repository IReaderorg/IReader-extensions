listOf("ar").map { lang ->
  Extension(
    name = "MKNOV",
    versionCode = 2,
    libVersion = "2",
    lang = lang,
    description = "قراءة الروايات المترجمة من مملكة الروايات",
    nsfw = false,
    icon = DEFAULT_ICON,
  )
}.also(::register)

// IReader's desktop APK fallback reads a padded dex2jar stream. With the embedded
// Brotli dictionary, a compressed APK puts the ZIP footer outside its search window.
// Store this one DEX uncompressed and cover both paths in --check-catalog.
extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
    packaging.dex.useLegacyPackaging = false
}
