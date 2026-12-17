"""Compile and load the starter templates inside a disposable build, without editing sources."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
sys.path.insert(0, str(ROOT / "scripts"))
from ireader_versions import environment
from source_generator import generate_id


def main():
    env = environment(ROOT)
    (ROOT / "build").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=ROOT / "build", prefix="gen-") as temp:
        project = Path(temp)
        for name in ("settings.gradle.kts", "build.gradle.kts", "gradle.properties", "not-working-source.json"):
            shutil.copyfile(ROOT / name, project / name)
        # Only the shared Madara code is needed. No installed extensions or private project files.
        for path in ("gradle", "buildSrc", "annotations", "common", "compiler", "extensions", "defaultRes",
                     "deeplink", "js-sources", "multisrc", "source-test-server", "sources/multisrc/madara/main/src"):
            shutil.copytree(ROOT / path, project / path, ignore=shutil.ignore_patterns(
                "build", ".gradle", ".kotlin", "node_modules", "__pycache__", "local.properties",
            ))

        expected = {}
        for kind in ("madara", "html", "json", "legacy"):
            lang = "ar" if kind == "json" else "en"
            name = kind.title() + "Sample"
            url = "https://example.org"
            if kind == "legacy":
                args = [ROOT / "scripts/create-empty-source.py", name, url, lang]
            else:
                args = [ROOT / "scripts/add-source.py", "--quick", "--type", kind,
                        "--name", name, "--url", url, "--lang", lang]
            subprocess.run([sys.executable, "-B", *args, "--nsfw", "--description", 'Sample "$5"'],
                           cwd=project, env=env, check=True)
            expected[name] = (lang, generate_id(name, lang))

        wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
        subprocess.run([wrapper, "-p", project, "checkSource", "repo", ":source-test-server:installDist",
                        "-x", ":js-sources:createSourceIndex", "--max-workers=3", "--console=plain",
                        "--no-configuration-cache"], cwd=ROOT, env=env, check=True)

        repo = project / "build/repo"
        index = json.loads((repo / "index.min.json").read_text(encoding="utf-8"))
        if len(index) != len(expected) or {row["name"] for row in index} != set(expected):
            raise RuntimeError("Missing generated sources in the catalog")
        for row in index:
            name = row["name"]
            lang, source_id = expected[name]
            jar = repo / "jar" / (Path(row["apk"]).stem + ".jar")
            if (int(row["id"]) != source_id or row["lang"] != lang or not row["nsfw"]
                    or row["version"] != "2.1" or not jar.is_file()):
                raise RuntimeError(f"Unexpected release metadata for {name}")
            module = project / "sources" / lang / name.lower()
            reports = module.glob("build/test-results/test*DebugUnitTest/TEST-*.xml")
            cases = [case for report in reports for case in ElementTree.parse(report).iter("testcase")]
            if len(cases) < 2 or any(case.find("skipped") is not None for case in cases):
                raise RuntimeError(f"Missing fixture results for {name}")

        libraries = project / "source-test-server/build/install/source-test-server/lib"
        subprocess.run(["java", "-cp", str(libraries / "*"), "ireader.testserver.MainKt",
                        "--check-catalog", repo], cwd=project, env=env, check=True)
        print("All four templates built and loaded with matching metadata and offline tests.")


if __name__ == "__main__":
    main()
