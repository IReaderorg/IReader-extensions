"""Read the IReader and extension build settings without configuring Gradle."""
from pathlib import Path
import os
import re
import shutil
import tomllib


def _match(text, pattern, setting):
    match = re.search(pattern, text, re.MULTILINE)
    if not match:
        raise ValueError(f"Could not read {setting}. Check the build configuration.")
    return match[1]


def settings(root: Path, app=False):
    def read(path):
        return (root / path).read_text(encoding="utf-8")

    catalog = tomllib.loads(read("gradle/libs.versions.toml"))
    versions, libraries = catalog["versions"], catalog["libraries"]
    kotlin = tomllib.loads(read("gradle/kotlinx.versions.toml"))["versions"] if app else versions
    config = read("build-logic/src/main/kotlin/ProjectConfig.kt" if app else "buildSrc/src/main/kotlin/Config.kt")
    wrapper = read("gradle/wrapper/gradle-wrapper.properties")
    values = {key: versions[key] for key in ("ktor", "okhttp", "dex2jar", "ksoup")}
    values.update({key: kotlin[key] for key in ("kotlin", "ksp", "coroutines", "serialization")})
    values["datetime"] = kotlin["datetime" if app else "kotlinx-datetime"]
    values["kermit"] = libraries["kermit"].split(":")[-1]
    values["agp"] = libraries["gradle-tools" if app else "android-gradle"].split(":")[-1]
    values["gradle"] = _match(wrapper, r"gradle-([\d.]+)-(?:bin|all)\.zip", "Gradle version")
    values["gradleSha256"] = _match(wrapper, r"^distributionSha256Sum=([a-f0-9]{64})", "Gradle checksum")
    values["sourceApi"] = _match(
        read("source-api/build.gradle.kts"), r'gradleProperty\("packageVersion"\)\.orElse\("([^"]+)"\)', "source-api"
    ) if app else versions["ireader"]
    for name in ("minSdk", "targetSdk", "compileSdk", "compileSdkMinor"):
        values[name] = _match(config, rf"\bval\s+{name}\s*=\s*(\d+)", name)
    jvm = config if app else read("buildSrc/src/main/kotlin/extension-setup.gradle.kts")
    field = "androidJvmTarget" if app else "targetCompatibility"
    values["jvm"] = _match(jvm, rf"\b{field}\s*=\s*JavaVersion.VERSION_(\d+)", field)
    return values


def jdk_major(home):
    release = home / "release"
    if not release.is_file() or not (home / "bin" / ("javac.exe" if os.name == "nt" else "javac")).is_file():
        return None
    version = re.search(r'^JAVA_VERSION="(\d+)', release.read_text(encoding="utf-8"), re.MULTILINE)
    return version[1] if version else None


def environment(root):
    """Honor explicit settings and discover a local SDK and cached Gradle toolchain if unset."""
    env = os.environ.copy()
    home = Path.home()
    if not env.get("JAVA_HOME"):
        major = settings(root)["jvm"]
        compiler = shutil.which("javac")
        cache = Path(env.get("GRADLE_USER_HOME", home / ".gradle")) / "jdks"
        candidates = [Path(compiler).resolve().parents[1]] if compiler else []
        candidates.extend(sorted(cache.glob("*")))
        for path in candidates:
            if jdk_major(path) == major:
                env["JAVA_HOME"] = str(path)
                break
    if not env.get("ANDROID_HOME"):
        options = [home / "AppData/Local/Android/Sdk", home / "Library/Android/sdk", home / "Android/Sdk"]
        if env.get("ANDROID_SDK_ROOT"):
            env["ANDROID_HOME"] = env["ANDROID_SDK_ROOT"]
        else:
            for path in options:
                if (path / "platforms").is_dir():
                    env["ANDROID_HOME"] = str(path)
                    break
    prefix = []
    if env.get("JAVA_HOME"):
        prefix.append(str(Path(env["JAVA_HOME"]) / "bin"))
    if env.get("ANDROID_HOME"):
        prefix.append(str(Path(env["ANDROID_HOME"]) / "platform-tools"))
    env["PATH"] = os.pathsep.join([*prefix, env.get("PATH", "")])
    env["PYTHONUTF8"] = "1"
    return env


def diagnose(root, app=None):
    versions = settings(root)
    env = environment(root)
    platform = "android-" + versions["compileSdk"] + "." + versions["compileSdkMinor"]
    sdk = env.get("ANDROID_HOME")
    jdk = env.get("JAVA_HOME")
    problems = []
    if not jdk or jdk_major(Path(jdk)) != versions["jvm"]:
        problems.append("Set JAVA_HOME to JDK " + versions["jvm"])
    if not sdk or not (Path(sdk) / "platforms" / platform / "android.jar").is_file():
        problems.append(f"Set ANDROID_HOME to the Android SDK containing {platform}")
    if app is None and (root.parent / "IReader").is_dir():
        app = root.parent / "IReader"
    drift = {}
    if app is not None:
        expected = settings(app, app=True)
        drift = {key: {"extensions": value, "app": expected[key]} for key, value in versions.items()
                 if expected[key] != value}
    return {"ok": not (problems or drift), "problems": problems, "appCompared": app is not None,
            "differences": drift, "versions": versions,
            "adbAvailable": shutil.which("adb", path=env["PATH"]) is not None}
