"""Run one already-built extension on an explicitly selected Android device."""
import argparse
import json
import math
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PACKAGE = "org.ireader.tools.sourcecheck"


def extension(module, flavor):
    if not re.fullmatch(r"[a-z0-9_-]+/[a-z0-9_-]+", module):
        raise ValueError("use a source module such as en/wtrlab")
    language = module.split("/")[0]
    variant = flavor or language
    if not re.fullmatch(r"[A-Za-z0-9_-]+", variant) or variant == "multisrc":
        raise ValueError("select one variant with --flavor, e.g. wuxiabox-en")
    directory = ROOT / "sources" / module / "build/outputs/apk" / variant / "release"
    if not (directory / "output-metadata.json").is_file():
        raise ValueError(f"build {module} first with python scripts/check_sources.py {module} --assemble")
    metadata = json.loads((directory / "output-metadata.json").read_text(encoding="utf-8"))
    item, = metadata["elements"]
    apk = (directory / item["outputFile"]).resolve()
    if apk.parent != directory.resolve() or apk.suffix != ".apk" or not apk.is_file():
        raise ValueError("missing or invalid release APK")
    return apk


def run_test(adb, apk):
    if adb("get-state").strip() != "device":
        raise RuntimeError("selected device is unavailable")
    if adb("shell", "pm", "list", "packages", "-u", PACKAGE).strip():
        raise RuntimeError(f"{PACKAGE} already exists. Refusing to replace it.")
    # No -r, permission grants, changes to IReader, or user account needed.
    installed = adb("install", "--no-streaming", "-t", str(apk))
    if "Success" not in installed.splitlines():
        raise RuntimeError("Android did not confirm installation")
    try:
        log = adb("shell", "am", "instrument", "-w", PACKAGE + "/.Smoke")
        print(log.strip())
        if "INSTRUMENTATION_RESULT: result=PASS" not in log.splitlines() or \
                "INSTRUMENTATION_CODE: -1" not in log.splitlines():
            raise RuntimeError("the Android source check failed")
    finally:
        if "Success" not in adb("uninstall", PACKAGE).splitlines():
            raise RuntimeError(f"could not remove temporary package {PACKAGE}")


def relative_path(value):
    if not value.startswith("/") or re.search(r"//|\\|:|\.\.|[\x00-\x20]", value):
        raise argparse.ArgumentTypeError("use a relative path starting with one /")
    return value


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("module")
    parser.add_argument("--serial", required=True, help="exact serial shown by adb devices")
    parser.add_argument("--flavor", help="required for multisrc")
    choice = parser.add_mutually_exclusive_group()
    choice.add_argument("--query", help="title to search for after browsing")
    choice.add_argument("--path", type=relative_path, help="relative book key, for sources supporting it")
    choice.add_argument("--chapter-path", type=relative_path, help="read one chapter under the source base URL")
    parser.add_argument("--capture-selector", help="supply a WebView capture after this CSS selector appears")
    parser.add_argument("--chapter", type=float, help="exact chapter number, default first available")
    parser.add_argument("--browser", action="store_true", help="enable an anonymous WebView")
    parser.add_argument("--cover", action="store_true", help="require and check the book cover")
    parser.add_argument("--image", action="store_true", help="require and check the first illustration")
    args = parser.parse_args(argv)
    if args.chapter_path and (args.chapter is not None or args.cover):
        parser.error("--chapter-path skips the book and chapter list, so omit --cover and --chapter")
    if args.capture_selector is not None and (not args.capture_selector.strip() or not args.chapter_path):
        parser.error("--capture-selector requires a CSS selector and --chapter-path")
    if args.chapter is not None and not math.isfinite(args.chapter):
        parser.error("--chapter must be a finite number")
    return args


def build_and_check(serial, assets):
    def adb(*command):
        return subprocess.check_output(["adb", "-s", serial, *command], text=True, timeout=240)

    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    subprocess.run([str(wrapper), "-p", str(HERE), "--no-configuration-cache", "--max-workers=2",
            f"-PsampleAssets={assets}", "assembleDebug"], cwd=ROOT, check=True)
    run_test(adb, HERE / "build/outputs/apk/debug/SourceCheck-debug.apk")


def main():
    args = parse_args()
    sample = {"query": args.query or "", "path": args.path or "",
              "chapterPath": args.chapter_path or "", "captureSelector": args.capture_selector or "",
              "browser": args.browser or bool(args.capture_selector),
              "image": args.image, "cover": args.cover}
    if args.chapter is not None:
        sample["number"] = args.chapter

    source = extension(args.module, args.flavor)
    with tempfile.TemporaryDirectory() as temp:
        shutil.copyfile(source, Path(temp) / "extension.apk")
        (Path(temp) / "sample.json").write_text(json.dumps(sample), encoding="utf-8")
        build_and_check(args.serial, temp)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
        sys.exit(str(error))
