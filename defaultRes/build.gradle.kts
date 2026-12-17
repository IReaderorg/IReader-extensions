/*
    Copyright (C) 2018 The Tachiyomi Open Source Project

    This Source Code Form is subject to the terms of the Mozilla Public
    License, v. 2.0. If a copy of the MPL was not distributed with this
    file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */


plugins {
  id("com.android.library")
}

android {
  namespace = "tachiyomix.defaultres"
  compileSdk { version = release(Config.compileSdk) { minorApiLevel = Config.compileSdkMinor } }

  defaultConfig {
    minSdk = Config.minSdk
  }

  sourceSets {
    named("main") {
      manifest.srcFile("AndroidManifest.xml")
      res.directories.clear()
      res.directories.add("res")
    }
  }
}

dependencies {
  compileOnly(libs.stdlib)
}

// Resolve AGP's tool inside the Android project that owns its configuration.
// The root repository task consumes a file without resolving a sibling configuration.
val aapt = androidComponents.sdkComponents.aapt2.flatMap { it.executable }
val toolsDir = layout.buildDirectory.dir("repo-tools")
val prepareAapt = tasks.register<Sync>("prepareRepoAapt") {
  from(aapt)
  into(toolsDir)
}
val binary = if (File.separatorChar == '\\') "aapt2.exe" else "aapt2"
rootProject.tasks.named<RepoTask>("repo") {
  dependsOn(prepareAapt)
  aapt2Executable.set(toolsDir.map { it.file(binary) })
}
