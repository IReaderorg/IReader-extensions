import groovy.util.Node
import groovy.util.NodeList
import groovy.xml.XmlNodePrinter
import groovy.xml.XmlParser
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/*
    Copyright (C) 2018 The Tachiyomi Open Source Project

    This Source Code Form is subject to the terms of the Mozilla Public
    file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

/** Only variants that register deep links need a manifest transform. */
abstract class AddDeepLinks : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val inputManifest: RegularFileProperty

    @get:OutputFile
    abstract val outputManifest: RegularFileProperty

    @get:Input
    abstract val links: ListProperty<DeepLink>

    @TaskAction
    fun transform() {
        val manifest = XmlParser(false, false).parse(inputManifest.get().asFile)
        val app = (manifest["application"] as NodeList).single() as Node
        addDeepLinks(app, links.get())
        outputManifest.get().asFile.printWriter().use { XmlNodePrinter(it).print(manifest) }
    }
}

private fun addDeepLinks(app: Node, deeplinks: List<DeepLink>) {
    if (deeplinks.isEmpty()) return

    val activity = Node(
        app, "activity",
        mapOf(
            "android:name" to "tachiyomix.deeplink.SourceDeepLinkActivity",
            "android:exported" to "true",
            "android:theme" to "@android:style/Theme.NoDisplay"
        )
    )

    val filter = Node(activity, "intent-filter")
    Node(filter, "action", mapOf("android:name" to "android.intent.action.VIEW"))
    Node(filter, "category", mapOf("android:name" to "android.intent.category.DEFAULT"))
    Node(filter, "category", mapOf("android:name" to "android.intent.category.BROWSABLE"))

    deeplinks.forEach { link ->
        val data = mutableMapOf<String, String>()
        if (link.scheme.isNotEmpty()) {
            data["android:scheme"] = link.scheme
        }
        if (link.host.isNotEmpty()) {
            data["android:host"] = link.host
        }
        if (link.pathPattern.isNotEmpty()) {
            data["android:pathPattern"] = link.pathPattern
        }
        if (link.path.isNotEmpty()) {
            data["android:path"] = link.path
        }

        Node(filter, "data", data)
    }
}

fun String.isAssetType(): Boolean {
   return this.isNotBlank() && this != DEFAULT_ICON && !this.startsWith("http")
}

const val DEFAULT_ICON = "default_icon"
const val REPO_URL = "https://raw.githubusercontent.com/IReaderorg/IReader-extensions/repov2/icon"

fun createExtensionIconLink(extension: Extension): String = "$REPO_URL/${extension.artifactName}.png"
