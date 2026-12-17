# IReader extensions

Install and update extensions from the catalog in IReader. This repository builds the Android APKs, the matching desktop JARs and JavaScript bundles for supported sources.

## Test a source

From the repository root, use Python 3.11+, JDK 21 and the Android SDK with platform 37.1.

```sh
python tools/ireader.py doctor
python tools/ireader.py prepare
python tools/ireader.py list novel
python tools/ireader.py test en/noveldex
python tools/ireader.py test multisrc/readwn --flavor wuxiabox-en
```

The test command builds a single registered flavor, verifies loader compatibility and runs its local tests. It reports missing fixtures explicitly. Use `python tools/ireader.py info multisrc/readwn` to find a flavor. For device tests, explicit live checks, version comparisons and the optional local MCP server, see [maintenance tools](tools/README.md).

### Source Lab

```sh
python tools/ireader.py server
```

Open [127.0.0.1:8080](http://127.0.0.1:8080/), select a source, then choose **Build & load**. The tester can watch files, browse books, navigate chapters and show diagnostic logs. Browsing and **Run checks** contact the selected site. See [Source Lab](source-test-server/README.md) for the API and offline browser tests.

Gradle shortcuts are also available. Use `.\gradlew.bat` instead of `./gradlew` on Windows.

| Command | Result |
| --- | --- |
| `./gradlew listSources` | Show an exact build command for every registered flavor |
| `./gradlew testServer` | Start the tester with existing debug builds |
| `./gradlew -PsourceModules=en/noveldex buildAndTest` | Build a selected module before starting the tester |

## Contribute

Read the [contribution guide](tutorial/CONTRIBUTING.md) and [source maintenance guide](AGENTS.md). [Start a new source](docs/ADD_SOURCE_GUIDE.md) with `python scripts/add-source.py`. Adapt the template to the site's real responses and add a regression test. See [NovelDex](sources/en/noveldex) for an example and [common utilities](common/README.md) for shared parsers.

For multiple modules, use the lightweight scripts.

```sh
python scripts/check_sources.py --changed origin/master
python scripts/check_sources.py --all
git fetch origin repov2
python scripts/audit_catalog.py
```

Run parser and live checks locally. Pull requests build affected source modules and generate repository artifacts. Shared build changes and releases on master build the full catalog. Website availability never gates a merge.

## Disclaimer

The core architecture of this repository was originally inspired by [Tachiyomi Extensions](https://github.com/tachiyomiorg/tachiyomi-extensions-1.x), but has been significantly modified and extended for IReader.

## License

    Copyright (C) 2022 The IReader Open Source Project

    This Source Code Form is subject to the terms of the Mozilla Public
    License, v. 2.0. If a copy of the MPL was not distributed with this
    file, You can obtain one at http://mozilla.org/MPL/2.0/.
