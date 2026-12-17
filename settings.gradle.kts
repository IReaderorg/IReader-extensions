/*
    Copyright (C) 2018 The Tachiyomi Open Source Project

    This Source Code Form is subject to the terms of the Mozilla Public
    License, v. 2.0. If a copy of the MPL was not distributed with this
    file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
    }
}

include(":annotations")
include(":compiler")
include(":deeplink")
include(":defaultRes")
include(":common")
include(":js-sources")

// Use the same sorted set for local checks and CI chunks. The multi-source
// families are Android projects too, but have a different Gradle path.
fun sourceModules(root: File) = root.listFiles().orEmpty()
    .filter { it.isDirectory }
    .flatMap { it.listFiles().orEmpty().toList() }
    .filter { it.isDirectory && it.resolve("build.gradle.kts").isFile }
    .associateBy { it.relativeTo(root).invariantSeparatorsPath }
    .toSortedMap()

val sources = sourceModules(rootDir.resolve("sources"))
val selection = providers.gradleProperty("sourceModules").orNull
val chunk = System.getenv("CI_CHUNK_NUM")?.toInt()
val selected = when {
    selection != null -> selection.split(',').distinct()
    chunk != null -> sources.keys.chunked(System.getenv("CI_CHUNK_SIZE").toInt())[chunk]
    else -> sources.keys
}
for (key in selected) {
    val dir = sources[key] ?: error("Unknown source module: $key")
    val name = if (dir.parentFile.name == "multisrc") {
        ":extensions:multisrc:${dir.name}"
    } else {
        ":extensions:individual:${dir.parentFile.name}:${dir.name}"
    }
    include(name)
    // Gradle 9 validates the directories of implicit parent projects as well.
    if (dir.parentFile.name == "multisrc") {
        project(":extensions:multisrc").projectDir = dir.parentFile
    } else {
        project(":extensions:individual").projectDir = dir.parentFile.parentFile
        project(":extensions:individual:${dir.parentFile.name}").projectDir = dir.parentFile
    }
    project(name).projectDir = dir
}

if (selection == null && chunk == null) {
    sourceModules(rootDir.resolve("sources-v5-batch")).forEach { (key, dir) ->
        if (!key.startsWith("multisrc/")) {
            val name = ":extensions:v5:${dir.parentFile.name}:${dir.name}"
            include(name)
            project(":extensions:v5").projectDir = dir.parentFile.parentFile
            project(":extensions:v5:${dir.parentFile.name}").projectDir = dir.parentFile
            project(name).projectDir = dir
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        mavenCentral()
        google()
        maven { setUrl("https://jitpack.io") }
        // Node.js distribution for Kotlin/JS
        ivy("https://nodejs.org/dist") {
            name = "Node.js Distributions"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("org.nodejs", "node") }
        }
        // Yarn distribution for Kotlin/JS
        ivy("https://github.com/yarnpkg/yarn/releases/download") {
            name = "Yarn Distributions"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.yarnpkg", "yarn") }
        }
    }
}

// Test module - only include when explicitly testing
// To enable: set environment variable ENABLE_TEST_MODULE=true
// Or pass -DenableTestModule=true to Gradle.
if (System.getenv("ENABLE_TEST_MODULE") == "true" || System.getProperty("enableTestModule") == "true") {
    include(":test-extensions")
}

// Source Test Server - always included for development
include(":source-test-server")

include(":multisrc")
