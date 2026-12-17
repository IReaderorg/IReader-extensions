# Add an IReader source

Use Python 3.11+, JDK 21 and the Android SDK. Open a shell in the repository root. First check whether the site already has a registration or a shared parser.

```sh
python tools/ireader.py prepare
python tools/ireader.py list ExampleBooks
```

Run `python scripts/add-source.py` for prompts, or pass the inputs explicitly.

```sh
python scripts/add-source.py --quick --name ExampleBooks --url https://example.org --lang en --type html
python tools/ireader.py test en/examplebooks
```

Use a short code name starting with a Latin letter. The generator keeps internal capitals, removes punctuation and uses the lowercase name for the module directory. Set `--nsfw` if appropriate. Pass `--description "Short description"` to supply catalog text. With `--quick` the default language is English and the default template is HTML. Both the interactive generator and the older positional command `python scripts/create-empty-source.py ExampleBooks https://example.org en` refuse to overwrite existing modules.

| Template | What to adapt |
| --- | --- |
| `html` | Listing and search paths, pagination, book details, chapter links and content selectors |
| `json` | Request parameters, response fields, stable keys, chapter order and the HTML chapter reader |
| `madara` | Confirm the site matches the shared Madara parser and its path settings. Prefer an entry in the existing family when possible. |

The new directory contains a Gradle registration, Kotlin source and two offline tests. The tests use **synthetic responses**. Replace the examples with small representative fixtures for the site and cover the full path through search, details, chapter list and readable content. Check missing information, locked chapters, redirects and the last page. Preserve the package name, ID and book keys in subsequent updates.

## Inspect the site

Use the browser's inspector to identify selectors. Verify them against the HTML or API response the source actually receives.

| Element | Try These |
|---------|-----------|
| Novel card | `.novel-item`, `.book-item`, `.post` |
| Title | `h1`, `.title`, `h3.name` |
| Cover | `img`, `.cover img` |
| Chapters | `.chapter-list li`, `ul.chapters a` |
| Content | `.chapter-content p`, `.text p` |

## Verify the result

Run `python tools/ireader.py test en/examplebooks` again after adapting the parser. The command builds the Android and desktop artifacts, checks the entry point and runs the fixture tests. Use [Source Lab](../source-test-server/README.md) for interactive checks. Only add `--live` to read a public chapter when appropriate. A fixture pass alone cannot establish whether the site works.

When changing the generator, run `python -B -m unittest discover -s scripts/tests` and `python -B scripts/tests/verify_templates.py`. The second command builds all three templates and the positional entry point in a temporary directory, checks the published metadata format and loads the artifacts on the JVM. It leaves the repository's source modules alone.
