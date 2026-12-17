"""Build and test IReader source modules with the repository's Gradle wrapper."""

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ROOT / "sources"


def modules(root=SOURCES):
    return sorted(p.parent.relative_to(root).as_posix()
                  for p in root.glob("*/*/build.gradle.kts") if p.is_file())


def has_tests(key, flavor=None):
    module = SOURCES / key
    src = module / "src"
    dirs = [src / "test", src / ("test" + flavor)] if flavor else src.glob("test*")
    if any(file for directory in dirs for file in directory.rglob("*.kt")):
        return True
    script = module / "build.gradle.kts"
    if script.is_file() and re.search(r"\buseChapterReader\s*=\s*true\b", script.read_text(encoding="utf-8")):
        return True
    # KSP generates offline tests at compile time. Detect them on a clean checkout too.
    return any(re.search(r"(?m)^\s*@(?:tachiyomix\.annotations\.)?GenerateTests\b", file.read_text(encoding="utf-8-sig"))
               for file in module.glob("*/src/**/*.kt") if file.relative_to(module).parts[0] != "build")


SHARED_DIRS = ("buildSrc/", "extensions/", "common/", "multisrc/", "compiler/",
               "annotations/", "defaultRes/", "gradle/", "js-sources/", ".github/runner-files/")
SHARED_FILES = {"settings.gradle.kts", "build.gradle.kts", "gradlew", "gradlew.bat",
                "gradle.properties", "scripts/check_sources.py", ".github/workflows/build_pull_request.yml",
                ".github/workflows/build_push.yml", ".ci-rebuild-trigger"}


def affected(paths, known):
    result = set()
    for path in paths:
        if path.startswith(SHARED_DIRS) or path in SHARED_FILES:
            return list(known)
        parts = path.split("/")
        if parts[0] == "sources" and len(parts) >= 3:
            result.add("/".join(parts[1:3]))
    # These compatibility APKs compile the primary reader from the adjacent module.
    if "en/novelbuddy" in result:
        result.add("en/novelfullme")
    if "en/noveldex" in result:
        result.add("en/novelshub")
    return sorted(result.intersection(known))


def changed(base):
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=ROOT).decode().split("\0")

    # A move between modules changes both the old and the new reader.
    return git("diff", "--no-renames", "--name-only", "-z", "--end-of-options", base, "--") + git(
        "ls-files", "-zo", "--exclude-standard")


def pr_matrix(keys, size):
    return {"include": [
        {"chunk": start // size, "modules": ",".join(keys[start:start + size])}
        for start in range(0, len(keys), size)
    ]}


def project(key):
    family, name = key.split("/")
    if family == "multisrc":
        return f":extensions:multisrc:{name}"
    return f":extensions:individual:{family}:{name}"


def test_counts(key, flavor=None):
    """Read only the requested debug variant when one was selected."""
    results = SOURCES / key / "build/test-results"
    pattern = f"test{flavor or '*'}DebugUnitTest/TEST-*.xml"
    cases = [case for file in results.glob(pattern)
             for case in ElementTree.parse(file).iter("testcase")]
    skipped = sum(case.find("skipped") is not None for case in cases)
    failed = sum(case.find("failure") is not None or case.find("error") is not None for case in cases)
    live = sum(case.get("classname") == "ireader.test.SourceSmokeTest" and case.find("skipped") is None
               for case in cases)
    return {"passed": len(cases) - skipped - failed, "failed": failed, "skipped": skipped, "live": live}


def report(key, flavor=None, live=False):
    counts = test_counts(key, flavor)
    print(f"{key}: {counts['passed']} passed, {counts['failed']} failed, {counts['skipped']} skipped")
    if live and not counts["live"]:
        print(f"{key}: live test did not run", file=sys.stderr)
        return False
    return counts["failed"] == 0 and counts["passed"] > 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sources", nargs="*", metavar="LANG/NAME")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--list", action="store_true", help="list the available source modules")
    group.add_argument("--all", action="store_true", help="check every module with Kotlin tests")
    group.add_argument("--changed", metavar="BASE", help="check sources changed since BASE, including local edits")
    parser.add_argument("--matrix", type=int, metavar="SIZE",
                        help="print the release matrix, or a PR matrix with --changed BASE")
    parser.add_argument("--assemble", action="store_true", help="also build release APKs")
    parser.add_argument("--live", action="store_true", help="also read one public chapter (one source only)")
    parser.add_argument("--query", help="specific live search term, otherwise derived from the first result")
    parser.add_argument("--flavor", help="one product flavor, e.g. wuxiabox-en")
    args = parser.parse_args()
    known = modules()
    if args.matrix is not None:
        if args.matrix < 1 or not known:
            parser.error("a positive chunk size and at least one module are required")
        if args.sources or args.all or args.list or args.live or args.flavor or args.assemble or args.query:
            parser.error("--matrix can only be combined with --changed BASE")
        if args.changed:
            keys = affected(changed(args.changed), known)
            # An empty output skips the matrix job before GitHub expands it.
            if keys:
                print(json.dumps(pr_matrix(keys, args.matrix)))
        else:
            print(json.dumps({"chunk": list(range((len(known) + args.matrix - 1) // args.matrix))}))
        return 0
    if args.list:
        for key in known:
            print(key, "tests" if has_tests(key) else "build only")
        return 0
    if args.sources and (args.all or args.changed):
        parser.error("choose named modules, --all or --changed")
    keys = sorted(set(args.sources))
    if args.all:
        keys = [key for key in known if has_tests(key)]
    elif args.changed:
        keys = affected(changed(args.changed), known)
        if not keys:
            print("No source modules affected")
            return 0
    if not keys or set(keys).difference(known):
        parser.error("supply valid modules from --list, --changed BASE or --all")
    if (args.live or args.flavor) and len(keys) != 1:
        parser.error("--live and --flavor each require a single module")
    if args.live and keys[0].startswith("multisrc/") and not args.flavor:
        parser.error("select one multi-source site with --flavor")
    if args.query and not args.live:
        parser.error("--query requires --live")
    if args.flavor and not re.fullmatch(r"[A-Za-z0-9_-]+", args.flavor):
        parser.error("invalid flavor name")

    flavor = args.flavor[:1].upper() + args.flavor[1:] if args.flavor else ""
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    command = [str(wrapper), "--console=plain", "--no-configuration-cache", "--continue", "--max-workers=4",
               "-PgeneratedIntegrationTests=false", f"-PsourceSmoke={str(args.live).lower()}",
               "-PsourceModules=" + ",".join(keys)]
    env = os.environ.copy()
    if args.live:
        if args.query:
            env["ORG_GRADLE_PROJECT_sourceQuery"] = args.query
    tested = []
    for key in keys:
        prefix = project(key)
        if has_tests(key, flavor) or args.live:
            tested.append(key)
            command.append(prefix + (f":test{flavor}DebugUnitTest" if flavor else ":checkSource"))
        else:
            print(f"{key}: no fixture tests, building only", flush=True)
        if args.assemble or key not in tested:
            command.append(f"{prefix}:assemble{flavor}Release")

    print("Checking " + ", ".join(keys), flush=True)
    code = subprocess.run(command, cwd=ROOT, env=env).returncode
    if code:
        return code
    checks = [report(key, flavor, args.live) for key in tested]
    if not all(checks):
        print("At least one requested module produced no passing tests", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
