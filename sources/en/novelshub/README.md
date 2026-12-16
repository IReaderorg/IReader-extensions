# Novelshub

Novelshub now redirects to [NovelDex](https://noveldex.io). The Novelshub APK
keeps its existing package and source ID for readers with saved books. Both
extensions use the same catalog and free chapter reader from
`sources/en/noveldex/main/src/ireader/noveldex/shared`.

Run `python scripts/check_sources.py en/noveldex en/novelshub --assemble`
after changing the shared reader. The Novelshub fixture checks a saved book and
a saved chapter from the previous domain.
