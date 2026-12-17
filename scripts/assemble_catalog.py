"""Merge Gradle release chunks by index, retaining only enabled APK/JAR pairs."""
import argparse
import json
from pathlib import Path
import shutil
from zipfile import BadZipFile, ZipFile

from audit_catalog import ROOT, problems


def validate_archive(path: Path):
    """Check archive structure without executing extension code or making requests."""
    required = ({"AndroidManifest.xml", "classes.dex"} if path.suffix == ".apk"
                else {"tachiyomix/extension/Extension.class"})
    try:
        with ZipFile(path) as archive:
            names = set(archive.namelist())
            if not required.issubset(names) or archive.testzip() is not None:
                raise ValueError(f"Incomplete or corrupt package {path}")
            if any(name.endswith((".kttest", "UnitTest.class", "IntegrationTest.class")) for name in names):
                raise ValueError(f"Test code in release package {path}")
    except BadZipFile as exc:
        raise ValueError(f"Invalid package {path}") from exc


def assemble(artifacts: Path, output: Path, disabled: set[str], *, minimum=1):
    disabled = {name.casefold() for name in disabled}
    entries, transfers = [], []
    for index in sorted(artifacts.rglob("index.min.json")):
        repo = index.parent
        chunk = json.loads(index.read_text(encoding="utf-8"))
        if not isinstance(chunk, list) or not chunk:
            raise ValueError(f"Invalid or empty release chunk {index}")
        for entry in chunk:
            if entry["name"].casefold() in disabled:
                continue
            apk = entry["apk"]
            if "/" in apk or "\\" in apk or not apk.endswith(".apk") or Path(apk).name != apk:
                raise ValueError(f"Invalid APK name {apk!r}")
            if entry["version"].split(".")[0] != "2":
                raise ValueError(f"Incompatible source API for {apk}")
            stem = apk[:-4]
            for path in (Path("apk", apk), Path("jar", stem + ".jar"), Path("icon", stem + ".png")):
                source = repo / path
                if path.suffix == ".png" and not source.is_file():
                    continue
                if not source.is_file() or source.stat().st_size == 0:
                    raise ValueError(f"Missing or empty {source}")
                if path.suffix != ".png":
                    validate_archive(source)
                transfers.append((source, output / path))
            entries.append(entry)

    errors = problems(entries, {target.name for _, target in transfers if target.suffix == ".apk"})
    if errors:
        raise ValueError("\n".join(errors))
    if len(entries) < minimum:
        raise ValueError(f"Only {len(entries)} entries, expected at least {minimum}")

    # A fresh staging directory prevents stale builds from being signed or published.
    output.mkdir(parents=True, exist_ok=False)
    for source, target in transfers:
        target.parent.mkdir(exist_ok=True)
        shutil.copyfile(source, target)
    entries.sort(key=lambda item: item["pkg"])
    (output / "index.min.json").write_text(json.dumps(entries, separators=(",", ":")), encoding="utf-8")
    (output / "index.json").write_text(json.dumps(entries, indent=2), encoding="utf-8")
    return len(entries)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artifacts", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    disabled = json.loads((ROOT / "not-working-source.json").read_text(encoding="utf-8"))["sources"]
    # Keep the existing minimum publication size. JS has a separate publisher.
    count = assemble(args.artifacts, args.output, set(disabled), minimum=11)
    print(f"Prepared {count} extension packages with matching JVM JARs")


if __name__ == "__main__":
    main()
