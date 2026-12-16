"""Reproduce a helper-only edit on a temporary copy of a single source module."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
PROJECT = ":extensions:individual:en:royalroad"
TEST_PROJECT = PROJECT + "Incremental"
SOURCE = ROOT / "sources/en/royalroad"
WRAPPER = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")


def main():
    (ROOT / "build").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=ROOT / "build", prefix="ksp-") as temp:
        folder = Path(temp)
        module = folder / "royalroad"
        shutil.copytree(SOURCE / "main", module / "main")
        shutil.copyfile(SOURCE / "build.gradle.kts", module / "build.gradle.kts")
        helper = module / "main/src/ireader/royalroad/Helper.kt"
        redirect = folder / "redirect.gradle"
        # A distinct task path keeps this run out of the real module's incremental history.
        redirect.write_text(
            "gradle.settingsEvaluated { settings ->\n"
            f"    def ext = settings.findProject('{PROJECT}')\n"
            "    if (ext != null) {\n"
            "        ext.name = 'royalroadIncremental'\n"
            "        ext.projectDir = new File(System.getProperty('test.module'))\n"
            "    }\n"
            "}\n",
            encoding="utf-8",
        )
        command = [str(WRAPPER), "--console=plain", "--no-configuration-cache", "--no-build-cache",
                   "--max-workers=2", "-PsourceModules=en/royalroad", "-Pksp.incremental=true",
                   f"-Dtest.module={module}", "-I", str(redirect), TEST_PROJECT + ":kspEnDebugKotlin"]
        for revision in (1, 2):
            helper.write_text(f"package ireader.royalroad\ninternal const val VALUE = {revision}\n",
                              encoding="utf-8")
            print(f"Processing helper revision {revision}", flush=True)
            subprocess.run(command, cwd=ROOT, check=True)
            entry = module / "build/generated/ksp/enDebug/kotlin/tachiyomix/extension/Extension.kt"
            if not entry.exists() or "RoyalRoad" not in entry.read_text(encoding="utf-8"):
                raise RuntimeError("Missing generated RoyalRoad entry point")
        print("Incremental helper edit preserved the extension entry point")


if __name__ == "__main__":
    main()
