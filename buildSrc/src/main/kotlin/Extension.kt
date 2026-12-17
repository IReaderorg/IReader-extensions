
import org.gradle.api.Project
import org.gradle.kotlin.dsl.extra
import java.security.MessageDigest

/*
    Copyright (C) 2018 The Tachiyomi Open Source Project

    This Source Code Form is subject to the terms of the Mozilla Public
    License, v. 2.0. If a copy of the MPL was not distributed with this
    file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

data class Extension(
    val name: String,
    val versionCode: Int,
    val libVersion: String,
    val lang: String,
    val description: String = "",
    val nsfw: Boolean = false,
    val deepLinks: List<DeepLink> = emptyList(),
    val sourceDir: String = "main",
    /**
     * Source ID. If not specified, auto-generated from name + lang.
     *
     * For new sources: Leave as default (auto-generated)
     * For existing sources: Keep the existing ID for backward compatibility
     *
     * The ID is a stable hash generated from: "${name.lowercase()}/$lang/1"
     * This ensures the same source always gets the same ID.
     */
    val sourceId: Long = generateSourceId(name, lang),
    val flavor: String = getFlavorName(sourceDir, lang),
    val applicationId: String = generateApplicationId(name, lang, sourceDir),
    val icon: String = "",
    val assetsDir: String = "",
    val projectDependencies: Set<String> = emptySet(),
    val remoteDependencies: Set<String> = emptySet(),
    /**
     * Enable JS build for iOS support.
     * When true, KSP will generate JsInit.kt with @JsExport functions
     * that can be compiled to JavaScript for iOS JavaScriptCore runtime.
     */
    val enableJs: Boolean = true,
    /**
     * Enable auto source ID generation via KSP @AutoSourceId annotation.
     * When true, the source class should use @AutoSourceId and reference
     * the generated ID constant instead of overriding id directly.
     */
    val useAutoSourceId: Boolean = true,
    /** Bundle the Ktor-first HTML chapter reader in this extension. */
    val useChapterReader: Boolean = false,
)

private val packageRegex = Regex("[^\\w\\d.]")
val Extension.versionName get() = "$libVersion.$versionCode"
val Extension.artifactName get() = "ireader-$lang-${name.lowercase()}-v$versionName"

data class DeepLink(
    val host: String,
    val scheme: String = "https",
    val pathPattern: String = "",
    val path: String = ""
) : java.io.Serializable

val Project.registeredExtensions: List<Extension>
    get() = (extra["extensionList"] as List<*>).map { it as Extension }

fun Project.register(extensions: List<Extension>) {
    extra["extensionList"] = extensions
    apply {
        plugin("extension-setup")
    }
}

fun Project.register(vararg extensions: Extension) {
    register(extensions.toList())
}

private fun getFlavorName(sourceDir: String, lang: String): String {
    return if (sourceDir == "main") lang else "$sourceDir-$lang"
}

private fun generateSourceId(name: String, lang: String, versionId: Int = 1): Long {
    val key = "${name.lowercase()}/$lang/$versionId"
    val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
    return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }
        .reduce(Long::or) and Long.MAX_VALUE
}

private fun generateApplicationId(name: String, lang: String, sourceDir: String): String {
    val pkgName = if (sourceDir == "main") name else sourceDir
    return "ireader.$pkgName.$lang".lowercase().replace(packageRegex, ".")
}
