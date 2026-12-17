# IReader Source Lab

Use the tester to build a single debug APK, inspect the source that loaded, and reproduce a report in a browser. It runs on the JVM with the extensions checkout as its workspace. Use it only with a trusted checkout. Loading an APK runs its code.

## Start

Use JDK 21 and the Android SDK configured for the repository. Run these commands from the repository root. Replace `./gradlew` with `.\gradlew.bat` on Windows.

```sh
./gradlew :source-test-server:run
```

Open [127.0.0.1:8080](http://127.0.0.1:8080/). Set `IREADER_TEST_PORT` before starting to change the port. Stop with Ctrl+C. The server listens on loopback and rejects cross-site browser requests. Keep it off public networks.

For a smaller workspace, use `./gradlew -PsourceModules=en/noveldex,multisrc/readwn :source-test-server:run`. Gradle writes the selected registrations to `source-test-server/build/generated/test-server/targets.json`. Restart after adding a flavor or changing its build metadata.

## Test a change

1. Search by name, language or module. Each flavor has its own key, for example `multisrc/readwn/wuxiabox-en`. **Build & load** queues just that debug APK. It does not install anything on a phone. Cancel an unwanted build from its status panel.
2. **Reload** uses the existing debug APK. **Rescan** looks for changed builds. **Watch files** rebuilds affected targets after Kotlin changes. A failed replacement leaves the previous working source in memory. Check the error before trusting results from it.
3. **Run checks** visits the selected website. It checks listing, search, details, chapter list and content. An optional title narrows search. Read the result for each step. A blocked request, login prompt, rate limit or WebView requirement needs different follow-up from a parsing error.
4. **Browse** makes live requests too. Try listings, search, page navigation, book details and the reader. Keep keys exactly as returned by the source. The browser preserves large source IDs and encodes keys in deep links.
5. Inspect the response JSON and **Logs**. The server keeps up to 500 log entries in memory and redacts common credentials. Review output for any private data before sharing it.

The JVM tester cannot run Android WebView. Use the [Android checker](../tools/android-check/) for app-side behavior. Website availability is never a build requirement.

## API

| Request | Purpose |
| --- | --- |
| `GET /api/targets` | Registered flavors, build tasks, APK status, loaded IDs and errors |
| `GET /api/sources` | Loaded sources and their listings |
| `POST /api/build/{name}?target={key}` | Queue a registered build and return its job |
| `GET /api/builds/{id}`, `POST /api/builds/{id}/cancel` | Inspect or cancel a job |
| `POST /api/reload/{name}?target={key}`, `POST /api/reload` | Load a target or scan for changes |
| `GET /api/watch/status`, `POST /api/watch/start`, `POST /api/watch/stop` | Control file watching |
| `GET /api/sources/{id}/test?q={title}` | Run live checks on one loaded source |
| `GET /api/sources/{id}/search?q={query}&page=1` | Search or use the optional `listing` parameter |
| `GET /api/sources/{id}/{details,chapters,content}?url={key}` | Fetch book details, chapters or chapter content |
| `GET /api/logs`, `POST /api/logs/clear` | Read or clear diagnostics |

Percent-encode path components and query values separately. Use the string ID from the API. The server accepts registered targets only and never takes a raw Gradle command.

## Offline verification

```sh
./gradlew :source-test-server:test :source-test-server:installDist
python -m pip install playwright
python source-test-server/tests/browser_smoke.py --channel chrome
```

The browser test uses a deterministic API fixture and rejects external requests. It covers build cancellation, filters, errors, pagination, chapter navigation, log controls, escaped content and multiple screen sizes. Use `--channel msedge` for Edge, or install Chromium with `python -m playwright install chromium` and omit the channel. Add `--screens build/tester-screens` to save screenshots. To exercise the bundled assets over HTTP, run the tester separately and set `IREADER_TEST_PORT` to its port for the browser test.

To check artifacts offline, pass a staged or published catalog directory containing `index.min.json`, `apk/` and `jar/` to the installed server.

```sh
java -cp "source-test-server/build/install/source-test-server/lib/*" ireader.testserver.MainKt --check-catalog build/repo
```
