# IReader source test server

Use JDK 21 and the Android SDK from the extensions build. Run from the repository root.
The server loads trusted local debug APKs, including their executable extension code.
The JVM converter is included. No external dex2jar installation is required.

```sh
./gradlew testServer
```

Use `gradlew.bat` on Windows. Open [the tester](http://127.0.0.1:8080/) or
[the visual browser](http://127.0.0.1:8080/browse). Set `IREADER_TEST_PORT` to use a
different port. The server binds to loopback, rejects cross-site requests and
uses separate in-memory preferences for each target.

## Building and reloading

Gradle writes the list of registered targets to the server resources. Restart the
server after adding a module or changing its registration. With `-PsourceModules`
only the selected modules appear. Loading, testing and building are separate
operations. A build runs the selected debug flavor without installing anything.
The optional watcher submits Kotlin edits to the same queue. A change in a shared
`main` directory affects all flavors of that module.

- `GET /api/targets` lists registered targets, build availability and load errors.
- `GET /api/sources` lists loaded extensions. Treat source IDs as strings.
- `POST /api/build/NovelDex?lang=en` returns a queued job. Prefer the exact
  `?target=en%2Fnoveldex%2Fen` key when names overlap.
- `GET /api/builds` and `GET /api/builds/{id}` report queued, building, reloading,
  succeeded, failed or cancelled states. `POST /api/builds/{id}/cancel` cancels a job.
- `POST /api/reload` discovers new builds. `POST /api/reload-all` refreshes all.
  `POST /api/reload/{name}?lang=en` refreshes one. Failed loads preserve the last working instance.
- `GET /api/watch/status`, `POST /api/watch/start` and `POST /api/watch/stop` control the watcher.
- `GET /api/logs?limit=100` and `POST /api/logs/clear` read or clear the log buffer.

Use `GET /api/sources/{id}/search?q=...&page=1` or omit the query to browse.
The `details`, `chapters` and `content` endpoints accept an encoded `url` key.
The `test` endpoint performs live requests. Use it locally on a selected source.
WebView verification needs the [Android checker](../AGENTS.md#optional-android-check).

## Offline verification

```sh
./gradlew :source-test-server:test :source-test-server:installDist
source-test-server/build/install/source-test-server/bin/source-test-server --check-catalog /path/to/repo
```

Use the launcher ending in `.bat` on Windows. Supply a trusted directory containing
`index.min.json`, `apk/` and optionally `jar/`. The checker validates the API major,
package, metadata, versions, IDs, language and the public Dependencies constructor.
It loads APKs with the desktop conversion settings and also checks each available JAR.
It does not contact source websites or install anything on a device.
