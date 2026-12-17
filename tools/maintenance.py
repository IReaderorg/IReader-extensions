"""Shared local operations for the IReader CLI and optional MCP server."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from xml.etree.ElementTree import ParseError

from ireader_versions import diagnose, environment

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import check_sources
from assemble_catalog import validate_archive
from audit_catalog import problems

SERVER = ROOT / "source-test-server/build"
REGISTRY = SERVER / "generated/test-server/targets.json"
LIB = SERVER / "install/source-test-server/lib"
ANDROID = ROOT / "tools/android-check"
WRAPPER = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
GRADLE = [WRAPPER, "--console=plain", "--max-workers=4", "-PgeneratedIntegrationTests=false"]
JVM = ["java", "-Xmx1700m", "-cp", str(LIB / "*"), "ireader.testserver.MainKt"]
PART = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]*")


class CheckError(Exception):
    """A scoped operation failed. Keep the output returned to agents short."""


HANDLED = (CheckError, ValueError, OSError, KeyError, ParseError, subprocess.SubprocessError)


def run(command, *, extra=None, timeout=900):
    env = environment(ROOT)
    env.update(extra or {})
    # MCP owns stdin. Gradle's Windows console probe can otherwise block on the protocol pipe.
    result = subprocess.run(command, cwd=ROOT, env=env, stdin=subprocess.DEVNULL,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                            encoding="utf-8", errors="replace", timeout=timeout)
    if result.returncode:
        output = result.stdout.replace(str(ROOT), ".").splitlines()
        errors = [line for line in output if line.startswith(("e: ", "error: ")) or " FAILED" in line]
        excerpt = "\n".join(dict.fromkeys(errors[:6] + output[-25:]))
        excerpt = re.sub(r"(?i)(authorization|cookie|token|password|api[_-]?key)\s*[:=].*", r"\1 [redacted]", excerpt)
        raise CheckError(f"{Path(command[0]).name} exited {result.returncode}\n{excerpt[:3500]}")
    return result.stdout


def registry():
    if not REGISTRY.is_file():
        return []
    targets = json.loads(REGISTRY.read_text(encoding="utf-8"))
    if not isinstance(targets, list) or not targets:
        raise CheckError("Empty registry. Run prepare from a full checkout.")
    known = set(check_sources.modules())
    found = set()
    keys = set()
    for item in targets:
        key = item["key"]
        parts = key.split("/")
        if len(parts) != 3 or not all(map(PART.fullmatch, parts)) or key in keys:
            raise CheckError(f"Invalid or duplicate registered target {key!r}")
        found.add(key.rsplit("/", 1)[0])
        keys.add(key)
    # A scoped server build may have written a partial list.
    return targets if found == known else []


def prepare():
    """Keep the full inventory and the verifier in sync using Gradle's incremental inputs."""
    run([*GRADLE, ":source-test-server:installDist"])
    targets = registry()
    if not targets:
        raise CheckError("Incomplete registry. Remove any global sourceModules filter and run prepare again.")
    return targets


def fixture_files(module, flavor):
    src = ROOT / "sources" / module / "src"
    for directory in ["test", "test" + suffix(flavor)]:
        yield from (src / directory).rglob("*.kt")


def suffix(flavor):
    return flavor[:1].upper() + flavor[1:]


def check_module(module, flavor=None):
    if module not in check_sources.modules():
        raise ValueError("Unknown module. Use list to find a module such as en/noveldex.")
    if flavor is not None and not PART.fullmatch(flavor):
        raise ValueError("Invalid flavor. Use info to find an exact registered flavor.")


def select(targets, module, flavor=None):
    options = {t["key"].rsplit("/", 1)[1]: t for t in targets if t["key"].rsplit("/", 1)[0] == module}
    if flavor is None and len(options) == 1:
        return next(iter(options.values()))
    if flavor not in options:
        raise ValueError(f"Select an exact flavor of {module} with --flavor. Choices: " + ", ".join(options))
    return options[flavor]


def inventory(query="", offset=0, limit=30, module=None):
    if not (0 <= offset and 1 <= limit <= 100):
        raise ValueError("Use a nonnegative offset and a limit from 1 to 100.")
    if module is not None:
        check_module(module)
    targets = registry()
    rows = []
    if targets:
        disabled = {name.casefold() for name in json.loads(
            (ROOT / "not-working-source.json").read_text(encoding="utf-8")
        )["sources"]}
        for item in targets:
            key, flavor = item["key"].rsplit("/", 1)
            if module is not None and module != key:
                continue
            if query.casefold() not in " ".join(map(str, item.values())).casefold():
                continue
            row = {"module": key, "flavor": flavor, "name": item["name"], "lang": item["lang"],
                   "version": item["version"], "id": item["registeredId"],
                   "enabled": item["name"].casefold() not in disabled}
            if module:
                row.update(package=item["packageName"], sourceDir=item["sourceDir"],
                           fixtures=sorted(p.relative_to(ROOT).as_posix() for p in fixture_files(key, flavor)))
            rows.append(row)
    else:
        rows = [{"module": key, "hasFixtures": check_sources.has_tests(key)}
                for key in check_sources.modules() if (module is None or key == module) and query.casefold() in key.casefold()]
    end = offset + limit
    return {"ok": True, "inventory": "registered flavors" if targets else "modules only, run prepare to get flavors",
            "total": len(rows), "nextOffset": end if end < len(rows) else None, "items": rows[offset:end]}


def verify_catalog(directory, serial=None):
    """Validate paired release artifacts before invoking the app-compatible loaders."""
    directory = Path(directory).resolve()
    entries = json.loads((directory / "index.min.json").read_text(encoding="utf-8"))
    errors = problems(entries, {p.name for p in (directory / "apk").glob("*.apk")})
    if errors:
        raise CheckError("\n".join(errors[:5]))
    expected = {entry["apk"][:-4] + ".jar" for entry in entries}
    if expected != {p.name for p in (directory / "jar").glob("*.jar")}:
        raise CheckError("Expected one matching desktop JAR per APK and no extra JARs.")
    for entry in entries:
        name = entry["apk"]
        validate_archive(directory / "apk" / name)
        validate_archive(directory / "jar" / (name[:-4] + ".jar"))
    run([*JVM, "--check-catalog", directory])
    if serial:
        run([sys.executable, "-B", ANDROID / "check_catalog.py", directory, "--serial", serial])
    return {"ok": True, "apks": len(entries), "jars": len(entries), "android": bool(serial)}


def artifact_pair(target):
    module, flavor = target["key"].rsplit("/", 1)
    outputs = ROOT / "sources" / module / "build/outputs"
    directory = outputs / "apk" / flavor / "release"
    meta = json.loads((directory / "output-metadata.json").read_text(encoding="utf-8"))
    item, = meta["elements"]
    if (meta["applicationId"] != target["packageName"] or item["versionName"] != target["version"]
            or meta["variantName"] != flavor + "Release"):
        raise CheckError("APK metadata does not match the selected registration. Rebuild this source.")
    apk = (directory / item["outputFile"]).resolve()
    if apk.parent != directory.resolve() or apk.name != item["outputFile"] or apk.suffix != ".apk":
        raise CheckError("Invalid APK filename in Gradle metadata.")
    jar = outputs / "desktop" / (flavor + "Release") / (apk.stem + ".jar")
    entry = {"apk": apk.name, "pkg": target["packageName"], "version": target["version"],
             "code": item["versionCode"], "id": target["registeredId"], "lang": target["lang"]}
    return apk, jar, entry


def verify_target(target, serial=None):
    apk, jar, entry = artifact_pair(target)
    with tempfile.TemporaryDirectory() as work:
        catalog = Path(work)
        for kind, file in (("apk", apk), ("jar", jar)):
            (catalog / kind).mkdir()
            shutil.copyfile(file, catalog / kind / file.name)
        (catalog / "index.min.json").write_text(json.dumps([entry]), encoding="utf-8")
        verified = verify_catalog(catalog, serial)
    return {"target": target["key"], "version": target["version"], "id": target["registeredId"],
            "apk": apk.relative_to(ROOT).as_posix(), "jar": jar.relative_to(ROOT).as_posix(), **verified}


def check(module, flavor=None, *, test=False, live=False, query=None, serial=None):
    check_module(module, flavor)
    if live and not test:
        raise ValueError("Use test for live checks.")
    if query is not None and (not live or len(query) > 512 or not query.strip()):
        raise ValueError("A nonempty query of up to 512 characters requires --live.")
    target = select(prepare(), module, flavor)
    variant = target["key"].rsplit("/", 1)[1]
    prefix = check_sources.project(module)
    name = suffix(variant)
    task = f"{prefix}:test{name}DebugUnitTest"
    command = [*GRADLE, f"-PsourceModules={module}", f"-PsourceSmoke={str(live).lower()}",
               f"{prefix}:assemble{name}Release", f"{prefix}:package{name}ReleaseDesktop"]
    if test:
        command.append(task)
    if live:
        command.append("--no-configuration-cache")
    output = run(command, extra={"ORG_GRADLE_PROJECT_sourceQuery": query or ""})
    report = verify_target(target, serial)
    if test:
        # A NO-SOURCE task can leave an old XML report behind after tests have been removed.
        no_source = re.search(rf"^> Task {re.escape(task)} (NO-SOURCE|SKIPPED)\s*$", output, re.MULTILINE)
        counts = None if no_source else check_sources.test_counts(module, name)
        if not counts or not counts["passed"]:
            if live or next(fixture_files(module, variant), None) or (counts and any(counts.values())):
                raise CheckError(f"No passing tests for {target['key']}. Inspect {task}.")
            report["tests"] = "No fixtures for this flavor. Only build and loader checks ran."
        else:
            if counts["failed"] or bool(counts["live"]) != live:
                raise CheckError(f"Unexpected test results for {task}: {counts}")
            report["tests"] = counts
    return report


def serve(port):
    if not 1 <= port <= 65535:
        raise ValueError("Choose a port from 1 to 65535.")
    prepare()
    env = environment(ROOT)
    env["IREADER_TEST_PORT"] = str(port)
    return subprocess.call(JVM, cwd=ROOT, env=env)

def android(module, flavor, serial, *, browser=False, query=None):
    """Run a live check on Android instead of requesting the site twice."""
    if not serial.strip():
        raise ValueError("Choose one device with --serial.")
    if query is not None and (not query.strip() or len(query) > 512):
        raise ValueError("Choose a nonempty query of up to 512 characters.")
    report = check(module, flavor, test=True)
    variant = report["target"].rsplit("/", 1)[1]
    args = [sys.executable, "-B", ANDROID / "run.py", module, "--flavor", variant, "--serial", serial]
    if browser:
        args.append("--browser")
    if query:
        args.extend(["--query", query])
    run(args)
    return {**report, "android": True, "liveAndroid": "passed", "webViewEnabled": browser}
