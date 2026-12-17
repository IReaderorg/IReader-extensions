/*
    Copyright (C) 2018 The Tachiyomi Open Source Project

    This Source Code Form is subject to the terms of the Mozilla Public
    License, v. 2.0. If a copy of the MPL was not distributed with this
    file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
buildscript {
  repositories {
    mavenCentral()
    google()
  }
  dependencies {
    classpath(libs.android.gradle)
    classpath(libs.gradle)
    classpath(libs.serialization.gradle)
  }
}
tasks.register("delete", Delete::class) {
  delete(layout.buildDirectory)
}
tasks.register<RepoTask>("repo")

// Source ID management tasks
registerSourceIdTasks()

// JS build tasks for iOS support
// The js-sources module compiles all enabled sources to JS for iOS
tasks.register("buildJsSources") {
  group = "build"
  description = "Build JS bundles for iOS (uses js-sources module)"
  dependsOn(":js-sources:createSourceIndex")
}

// Make repo task depend on JS sources
tasks.named<RepoTask>("repo") {
  dependsOn(":js-sources:createSourceIndex")
}

// The aliases work with -PsourceModules as well as the full workspace.
listOf("testServer", "quickTest").forEach { alias ->
  tasks.register(alias) {
    group = "testing"
    description = "Start Source Lab with existing debug APKs"
    dependsOn(":source-test-server:run")
  }
}

val buildAndTest = tasks.register("buildAndTest") {
  group = "testing"
  description = "Build registered debug APKs before starting Source Lab"
  dependsOn(":source-test-server:run")
}
val sourceCommands = objects.listProperty(String::class.java)
val tester = project(":source-test-server")
subprojects.filter { it.path.startsWith(":extensions:") }.forEach { module ->
  module.pluginManager.withPlugin("extension-setup") {
    val key = module.projectDir.relativeTo(rootProject.file("sources")).invariantSeparatorsPath
    val assemble = "${module.path}:assembleDebug"
    buildAndTest.configure { dependsOn(assemble) }
    tester.tasks.withType<JavaExec>().configureEach {
      if (name == "run") mustRunAfter(assemble)
    }
    for (ext in module.registeredExtensions) {
      val suffix = ext.flavor.replaceFirstChar { it.uppercase() }
      sourceCommands.add("$key/${ext.flavor}  ./gradlew -PsourceModules=$key ${module.path}:assemble${suffix}Debug")
    }
  }
}

tasks.register("listSources") {
  group = "help"
  description = "List registered flavors with exact debug build commands"
  val commands = sourceCommands
  doLast { commands.get().sorted().forEach(::println) }
}

tasks.register("buildSourceHelp") {
  group = "help"
  description = "Show local source verification commands"
  doLast {
    println(
      """
      ./gradlew listSources
      ./gradlew -PsourceModules=en/noveldex :extensions:individual:en:noveldex:assembleEnDebug
      ./gradlew -PsourceModules=en/noveldex buildAndTest
      ./gradlew testServer
      python tools/ireader.py test multisrc/readwn --flavor wuxiabox-en
      """.trimIndent()
    )
  }
}
