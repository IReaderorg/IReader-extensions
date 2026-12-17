"""Shared source generator for both command-line entry points."""
import hashlib
import json
from pathlib import Path
import re
from urllib.parse import urlsplit

TEMPLATES = Path(__file__).resolve().parent / "templates"
LISTINGS = {
    "html": '<div class="novel-item"><a class="title" href="/novel/starter">Example book</a></div>',
    "json": '{"data":[{"slug":"starter","title":"Example book"}],"hasMore":false}',
    "madara": ('<div class="page-item-detail"><div class="post-title">'
               '<a href="https://example.org/novel/starter">Example book</a></div></div>'),
}


def kotlin_string(value):
    return json.dumps(value, ensure_ascii=False).replace("$", "\\$")


def clean_name(name):
    words = re.findall(r"[A-Za-z0-9]+", name)
    result = "".join(word[0].upper() + word[1:] for word in words)
    if not result or len(result) > 80 or not result[0].isalpha():
        raise ValueError("Use a source name of up to 80 Latin letters and digits starting with a letter.")
    if re.fullmatch(r"con|aux|nul|prn|(?:com|lpt)[1-9]", result, re.IGNORECASE):
        raise ValueError("Choose a source name that is valid on Windows.")
    if result.lower() in {"as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if",
                          "in", "interface", "is", "null", "object", "package", "return", "super", "this",
                          "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while"}:
        raise ValueError("The source name cannot be a Kotlin keyword.")
    return result


def base_url(value):
    value = value.strip()
    if not value or re.search(r'[\s"\\<>\x00-\x1f]', value):
        raise ValueError("Use an HTTP(S) base URL without whitespace.")
    if "://" not in value:
        value = "https://" + value
    url = urlsplit(value)
    if (url.scheme not in {"https", "http"} or not url.hostname or url.username is not None
            or url.password is not None or url.query or url.fragment or url.port == 0):
        raise ValueError("Use an HTTP(S) base URL without credentials, query or fragment.")
    return value.rstrip("/")


def generate_id(name, lang):
    # Keep new IDs identical to buildSrc's registration and the KSP processor.
    key = f"{name.lower()}/{lang}/1".encode()
    digest = hashlib.md5(key, usedforsecurity=False).digest()
    return int.from_bytes(digest[:8], "big") & 0x7FFFFFFFFFFFFFFF


def render(template, fields):
    text = (TEMPLATES / (template + ".template")).read_text(encoding="utf-8")
    return re.sub(r"@([A-Z_]+)@", lambda match: fields[match[1]], text)


def generate(output, name, url, lang, kind, *, nsfw=False, description="", readme=False):
    name = clean_name(name)
    lang = lang.strip().lower()
    if not re.fullmatch(r"[a-z]{2,3}(?:-[a-z]{2})?", lang):
        raise ValueError("Use a language code such as en, ar or pt-br.")
    if kind not in LISTINGS:
        raise ValueError("Unknown source type.")
    url = base_url(url)
    package = name.lower()
    module = output / lang / package
    if module.resolve() != output.resolve() / lang / package or module.exists():
        raise ValueError(f"Refusing to overwrite or redirect an existing module: {module}")

    fields = {
        "CLASS": name, "LANG": lang, "PACKAGE": package, "BASE_URL": kotlin_string(url),
        "ID": str(generate_id(name, lang)), "LISTING": LISTINGS[kind],
        "DESCRIPTION": kotlin_string(description), "NSFW": str(nsfw).lower(),
    }
    build = render("build.gradle.kts", fields)
    if kind == "madara":
        build += '\nextensions.configure<com.android.build.api.dsl.ApplicationExtension> {\n' \
                 '    sourceSets.getByName("main").kotlin.directories.add("$rootDir/sources/multisrc/madara/main/src")\n}\n'
    files = {
        "build.gradle.kts": build,
        f"main/src/ireader/{package}/{name}.kt": render(kind + ".kt", fields),
        f"src/test/kotlin/ireader/{package}/{name}Test.kt": render("test.kt", fields),
    }
    if readme:
        files["README.md"] = (f"# {name}\n\nAdapt the selectors and test fixtures to {url}.\n\n"
                              f"Run `python tools/ireader.py test {lang}/{package}` from the repository root.\n")
    # Render and validate everything before creating the directory. A concurrent creator must win exclusively.
    module.mkdir(parents=True, exist_ok=False)
    (module / "main/assets").mkdir(parents=True)
    for relative, content in files.items():
        file = module / relative
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(content.rstrip() + "\n", encoding="utf-8")
    return module


def summary(module):
    key = module.relative_to(module.parents[1]).as_posix()
    print(f"Created {ascii(str(module))}. Adapt the sample responses and parser for the site.")
    print(f"Source ID {generate_id(module.name, module.parent.name)}")
    print(f"Run python tools/ireader.py test {key}")
