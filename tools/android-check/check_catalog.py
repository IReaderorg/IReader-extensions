"""Load every APK from a trusted local catalog on one Android device, offline."""
import argparse
import json
from pathlib import Path
import shutil
import tempfile

from run import build_and_check


def stage(directory: Path, assets: Path):
    entries = json.loads((directory / "index.min.json").read_text(encoding="utf-8"))
    if not isinstance(entries, list) or not entries:
        raise ValueError("Expected a nonempty catalog")
    apks = (directory / "apk").resolve()
    target = assets / "catalog"
    target.mkdir()
    verified = []
    for entry in entries:
        name = entry["apk"]
        apk = (apks / name).resolve()
        if "/" in name or "\\" in name or apk.parent != apks or apk.name != name or apk.suffix != ".apk":
            raise ValueError(f"Invalid APK name {name!r}")
        if (target / name).exists():
            raise ValueError(f"Duplicate APK name {name!r}")
        shutil.copyfile(apk, target / name)
        verified.append({"apk": name, "id": str(entry["id"]), "lang": entry["lang"]})
    (assets / "sample.json").write_text(json.dumps({"catalog": verified}), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("catalog", type=Path)
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as assets:
        stage(args.catalog, Path(assets))
        build_and_check(args.serial, assets)


if __name__ == "__main__":
    main()
