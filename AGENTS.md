# Maintaining IReader extensions

## Start with evidence

1. Read the issue, comments and linked PRs. Search both `sources/<lang>/<name>`
   and `sources/multisrc/<family>`. Check the published `repov2` index and
   `not-working-source.json` when a source appears to be missing.
2. Use the repository's existing code indexes when available. Inspect the class,
   shared parser, Gradle registration and the module's tests together. Preserve
   application IDs, source IDs and existing book keys when a domain changes.
3. Reproduce the failure on a public example. Check the final URL, page type,
   selectors or JSON fields, pagination and chapter access. A challenge, login page,
   rate limit or local DNS failure alone does not establish that a site has closed.
   Check a second network or registry and look for an official move. Keep credentials,
   cookies and full downloaded books out of Git.

## Select the target

Use `python tools/ireader.py doctor` to check the shared versions and
`python tools/ireader.py prepare` to refresh the inventory. Find the registered
module and flavor with `python tools/ireader.py list SEARCH` and
`python tools/ireader.py info MODULE`. Run
`python tools/ireader.py test MODULE --flavor FLAVOR` before and after a change.
A single-flavor module needs no `--flavor`. This checks the release APK and JVM
JAR against the loaders and runs offline tests. Report absent fixtures as a
coverage gap. A generated class or URL test alone cannot validate site parsing.

If the [local MCP server](tools/README.md#optional-mcp-server) is available,
the equivalent tools are `ireader_doctor`, `ireader_prepare`, `ireader_list_sources`,
`ireader_source_info` and `ireader_test_source`. Prefer scoped checks for routine
edits. Use [Source Lab](source-test-server/README.md) for visual inspection.
Keep device selection and live browsing explicit.

## Make a small regression test

Put a Kotlin test in the module's `src/test/kotlin`. For one flavor of a shared
family, use `src/test<Flavor>/kotlin`. Use short synthetic HTML or JSON matching the
observed fields. The `withSource` helper in `extensions/test` runs the generated
extension against Ktor's mock transport. See the NovelDex tests for a complete
browse, search, detail, chapter list and content example. Check keys and ordering,
including the last page, blanks, duplicates and locked chapters where relevant.

Run the regression before and after the fix. Bump the version code of each
affected extension. Prefer a shared correction when multiple flavors are broken.
If a verified source was disabled, remove its entry from `not-working-source.json`.
When the module folder differs from the lowercased extension name, set
`assetsDir` relative to `sources/` so the publisher finds its existing PNG.
For example, NovelTime uses `ar/novltime/main/assets`.
Check `git diff --check` and review the actual changed paths.

## Verify and release

- `python scripts/check_sources.py en/noveldex --assemble` runs fixture tests
  and builds release APKs. No device installation is needed.
- `python scripts/check_sources.py --changed origin/master` includes tracked
  and new files. Shared build changes select all modules. A module without a
  fixture gets a release build and is reported as build only.
- `python scripts/check_sources.py --all` runs the fixture suites locally.
  Test reports are under each module's
  `build/test-results`. A build alone cannot confirm a parser works.
- For changes to extension code generation, run `python scripts/tests/verify_incremental.py`.
  It checks that editing only a helper preserves the generated entry point
  in an isolated copy of a module.
- `python scripts/check_sources.py en/noveldex --live --query "Legendary Hero"`
  makes anonymous requests using the compiled source. It reads the first matching
  book and its first accessible chapter. For a multi-source family, add
  `--flavor wuxiabox-en` or the appropriate flavor. Choose a known free book.
  Network tests require an accessible site and cannot simulate the app's logged-in
  WebView or persistent storage. Run these checks locally. GitHub Actions only
  builds release artifacts and generates the repository for affected modules.
  Changes to shared build infrastructure and releases on master build the full catalog.
- Report what passed, what required a browser and what remains unverified.
  When authorized to merge, review the diff and checks for the current PR head.
  Verify the publish job and the corresponding APK and index entry on `repov2`
  before reporting availability to readers. Run `git fetch origin repov2` and
  `python scripts/audit_catalog.py` to compare both published indexes, check
  for duplicate packages or source IDs and verify that every APK is listed once.

## Chapter text over Ktor and WebView

For an HTML reader that sometimes needs JavaScript, set `useChapterReader = true`
in its `Extension` registration. Use one `ireader.chapter.ChapterReader` per source
and advertise `Command.Content.Fetch()` in `getCommands()`. See `en/wtrlab` for
a chapter-specific selector and `ar/mtlarabic` for a paragraph reader.

- Give the helper a normal Ktor request and a parser for the chapter body. Return
  an empty list if only navigation, a title or a loading message is present.
- A nonblank manual capture is parsed locally. Otherwise Ktor runs first.
  When rendering is needed, the helper waits for the chapter selector in
  WebView once. Only the source's own reader URLs are eligible for that fallback.
- Keep API responses, paid access, and source-specific login flows separate.
  Never turn an error message into chapter text. Add a `checkChapterFetch`
  fixture for each new reader and include an image case if it serves images.

## Optional Android check

Use this local check for WebView, covers and inline illustrations. It executes
the selected extension APK. Review the source first and use an emulator for
untrusted changes. The checker needs JDK 21, Android SDK 37, `adb` and a device
running Android 9 or later. Set `ANDROID_HOME` to the SDK directory.

```sh
adb devices
python scripts/check_sources.py jp/syosetu --assemble
python tools/android-check/run.py jp/syosetu --serial emulator-5554 --query N0450GM --image
```

Replace the example serial with the selected device. Use `--query` for browse,
search and reading, or `--path /n0450gm/` to open a known relative book key.
Add `--flavor wuxiabox-en` for a shared module, `--browser` for an anonymous
WebView, `--chapter 11` to select a chapter by number, or `--cover` to check
the cover. The image checks fetch the image and validate its dimensions.

The helper installs its own temporary test package. It refuses to replace
an existing installation and removes its package after the test. It does
not install the extension into IReader or share reader credentials. Keep the
device connected through cleanup. Test the host script without a device with
`python -B -m unittest discover -s tools/android-check`.

To isolate a public chapter from browse and search, use `--chapter-path` with a
path under the source's HTTPS base URL. `chapterClients` records the order in
which the source asked for clients while reading. It does not count HTTP requests.
Supply `--capture-selector` to simulate IReader's manual fetch. The checker
opens an anonymous WebView and passes the rendered HTML to the source.
For the shared reader, a capture should report `captured=true` and
`chapterClients=none`.

```sh
python tools/android-check/run.py en/wtrlab --serial SERIAL --browser --chapter-path "/en/novel/125712/beast-taming-loach-im-deducing-an-ancient-dragon/chapter-11?service=web"
python tools/android-check/run.py en/wtrlab --serial SERIAL --chapter-path "/en/novel/125712/beast-taming-loach-im-deducing-an-ancient-dragon/chapter-11?service=web" --capture-selector "#chapter-11 .chapter-body[data-chapter-id] .wtr-line[data-line]"
```

Generated unit tests run with the matching variant's unit test task. KSP also
supports generated integration suites that visit real sites. Only opt in with
`-PgeneratedIntegrationTests=true` when running a selected variant locally.
Keep that flag out of CI, the fixture suite and the single-chapter smoke check.

## Verify the application loaders

Keep the extension API major at 2. The Android and desktop loaders require the
`ireader` feature, `source.class` metadata and an entry point with a public
`Dependencies` constructor. Preserve the package name and numeric source ID. Use
an incremented version code when publishing an extension update.

For build changes run `./gradlew assembleRelease repo :source-test-server:installDist`.
The repository includes one JVM JAR per APK from the corresponding Kotlin compilation.
To simulate the publisher's disabled-source filter, use a fresh staging path.
Run these checks locally against trusted builds only. They instantiate extension code.

```sh
python -B scripts/assemble_catalog.py build/repo build/staged-catalog
source-test-server/build/install/source-test-server/bin/source-test-server --check-catalog build/staged-catalog
python -B tools/android-check/check_catalog.py build/staged-catalog --serial emulator-5554
```

Use the `.bat` launchers on Windows. For a smaller build, omit the staging step and
pass `build/repo` directly. The Android check needs a selected device, loads the APKs
in an isolated checker and uninstalls it on completion. The checks read metadata
and construct the sources without browsing individual sites. They stay out of CI.
