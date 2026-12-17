# Local maintenance tools

Run commands from the extensions repository in a trusted checkout. The CLI uses Python 3.11+ and its standard library. Gradle uses JDK 21 and the Android SDK. Use `JAVA_HOME` and `ANDROID_HOME` to select them explicitly. With both unset, the tools look for a local JDK, a Gradle-provisioned JDK and the usual Android Studio SDK locations.

## First run

```sh
python tools/ireader.py doctor
python tools/ireader.py prepare
python tools/ireader.py list novel --limit 10
python tools/ireader.py info multisrc/readwn
python tools/ireader.py test multisrc/readwn --flavor wuxiabox-en
```

- **doctor** checks the JDK, SDK platform, and shared versions in the sibling `IReader` checkout when present. Pass `--app PATH` for another checkout. `appCompared: false` means the app comparison was skipped. A mismatch exits with an error and shows both values. This compares declared settings. Loader checks exercise the resulting binaries.
- **prepare** runs the incremental Gradle task for the server and its registered flavors. Use it after changing registrations or working with a scoped tester. Without a full registry, **list** and **info** fall back to module names.
- **list** searches registered names, modules, flavors and IDs. Follow `nextOffset` with `--offset N`. An entry marked `enabled: false` is excluded from publishing by `not-working-source.json`. **info** shows package names and checked-in test files. Generated tests can still run when this list is empty.
- **build** and **test** refresh the verifier, then select a single exact flavor. Both build a release APK and its desktop JAR. They check the manifest, the desktop APK stream, dex conversion, JAR loading, constructor, language and ID. A family with multiple sites needs `--flavor`. **test** also runs debug unit tests and reports when no fixtures exist.
- **server** starts [Source Lab](../source-test-server/README.md) on [localhost](http://127.0.0.1:8080/). Pass `--port 8181` to change the port. Only live checks and browsing contact source websites.

A cold build can download Gradle dependencies. The normal checks run without browsing any source website. A successful build with no fixtures says nothing about the site's parser. Add a focused fixture for the report before changing the implementation. See [the maintenance guide](../AGENTS.md).

## Android and live testing

```sh
python tools/ireader.py test en/noveldex --serial emulator-5554
python tools/ireader.py check-catalog build/staged-catalog --serial emulator-5554
```

Replace the example serial with the exact device selected from `adb devices`. Without `--serial` these checks run on the desktop only. The Android checker temporarily installs its own test package and removes it on completion. It does not require the main IReader app or install the extensions as standalone apps.

**check-catalog** expects a trusted directory with `index.min.json`, `apk/` and `jar/`. For a full release use a freshly staged catalog with disabled sources removed. Both the APK and the JAR are required for each entry.

Only request a website when a live reproduction is appropriate.

```sh
python tools/ireader.py test en/noveldex --live --query "Book title"
python tools/ireader.py test en/noveldex --live --serial emulator-5554 --browser
```

With `--serial --live`, offline JVM tests run first and the live request runs on the selected Android device. Add `--browser` to allow an anonymous WebView. For a specific chapter, manual HTML capture, cover or image check, see [Android options](../AGENTS.md#optional-android-check). Treat a login, block or timeout as inconclusive for site availability. Keep live requests out of automated build gates.

## Optional MCP server

The same operations are available through a local stdio server. Use your chosen Python environment.

```sh
python -m pip install -r tools/requirements-mcp.txt
python tools/ireader.py mcp
```

Configure your MCP client to start that command. Set the command and script to absolute paths on your machine. For clients using a JSON server map, a Windows example is shown below.

```json
{
  "mcpServers": {
    "ireader": {
      "command": "C:/path/to/venv/Scripts/python.exe",
      "args": ["C:/path/to/IReader-extensions/tools/ireader.py", "mcp"]
    }
  }
}
```

Keep the server attached to one trusted checkout. A build runs Gradle scripts and loads extension code. The transport uses standard input and output and does not listen on a network port. Allow time for the first Gradle build.

| Tool | Purpose |
| --- | --- |
| `ireader_doctor` | Read local toolchain and app version differences |
| `ireader_list_sources` | Search with a query, offset and limit |
| `ireader_source_info` | Look up exact flavors and fixture paths for a module |
| `ireader_prepare` | Regenerate the complete registry and JVM verifier |
| `ireader_build_source` | Build and check both artifacts |
| `ireader_test_source` | Also run offline tests and return counts |

The six default tools take no shell commands, file paths, device serials or website URLs. Only `mcp --allow-live` registers `ireader_live_source`. That tool accepts one exact source and an optional book title. Device operations stay in the local CLI.

## Verify tooling changes

```sh
python -B -m unittest discover -s scripts/tests
python -B -m unittest discover -s tools/android-check
python -B -m unittest discover -s tools/tests
```

The MCP integration tests launch a real stdio client and are skipped when the optional dependency is absent. The browser suite is documented in [Source Lab](../source-test-server/README.md#offline-verification).
