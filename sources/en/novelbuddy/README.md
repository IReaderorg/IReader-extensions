# NovelBuddy and NovelFull.me

Both extensions read [NovelBuddy](https://novelbuddy.me) and share the reader in `main/src/ireader/novelbuddy/shared`. The two APKs keep their original source IDs so existing libraries can update in place.

The server renders listings, search results, book metadata and chapter content into `__NEXT_DATA__`. The book page previews up to 50 chapters. The public reader loads the full list from `https://api.novelbuddy.me/titles/{id}/chapters`.

For saved `/novel/` links the reader searches by title and checks the original slug before using the current `/titles/` URL. When a chapter is missing from the current catalogue, refresh the book’s chapter list. The extension cannot restore chapters the site no longer serves.

Run both fixture suites when editing the shared reader.

```sh
./gradlew :extensions:individual:en:novelbuddy:testEnDebugUnitTest :extensions:individual:en:novelfullme:testEnDebugUnitTest
```
