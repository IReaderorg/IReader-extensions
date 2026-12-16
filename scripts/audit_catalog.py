"""Check a fetched repov2 snapshot locally. No requests to source websites."""
import argparse
from collections import Counter
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def problems(entries, apks):
    if not isinstance(entries, list) or not entries:
        return ["expected a nonempty JSON array of sources"]
    errors = []
    seen = {key: Counter() for key in ("pkg", "id", "apk")}
    for i, entry in enumerate(entries):
        if not isinstance(entry, dict):
            errors.append(f"entry {i} is not an object")
            continue
        for field, counts in seen.items():
            value = entry.get(field)
            if field == "id" and type(value) is int:
                value = str(value)
            if not isinstance(value, str) or not value.strip():
                errors.append(f"entry {i} has no valid {field}")
            else:
                counts[value] += 1
    for field, counts in seen.items():
        for value, count in sorted(counts.items()):
            if count > 1:
                errors.append(f"duplicate {field} {value} ({count} entries)")
    referenced = set(seen["apk"])
    errors.extend(f"missing APK {name}" for name in sorted(referenced - apks))
    errors.extend(f"unlisted APK {name}" for name in sorted(apks - referenced))
    return errors


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ref", nargs="?", default="origin/repov2", help="local Git revision to verify")
    args = parser.parse_args()
    try:
        revision = git("rev-parse", "--verify", "--end-of-options", args.ref + "^{commit}").strip()
        entries = json.loads(git("show", revision + ":index.min.json"))
        readable = json.loads(git("show", revision + ":index.json"))
        files = git("ls-tree", "-r", "--name-only", revision + ":apk").splitlines()
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(f"Cannot read {args.ref}. Fetch the repository branch first. {exc}")
    apks = {name for name in files if name.endswith(".apk")}
    errors = problems(entries, apks)
    if readable != entries:
        errors.append("index.json and index.min.json differ")
    if errors:
        sys.exit("\n".join(errors))
    print(f"{revision[:12]} verified {len(entries)} unique sources and {len(apks)} APKs")


if __name__ == "__main__":
    main()
