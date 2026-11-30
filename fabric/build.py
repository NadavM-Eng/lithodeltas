"""Build the Fabric mod jar on any computer: dist/lithodeltas-<version>.jar

Needs Python 3.9+ and a JDK 25 or newer (JAVA_HOME, or javac on the PATH). No Gradle.

Flow:
  1. read fabric/dependencies.json
  2. download what is missing into build/deps/ and check every file's sha1
  3. compile core/src + fabric/src
  4. pack the classes, the resources, the default settings and the licence into the jar

Usage:
  python fabric/build.py
"""

import hashlib
import json
import os
import pathlib
import shutil
import subprocess
import sys
import urllib.request
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
DEPS = ROOT / "build" / "deps"
CLASSES = ROOT / "build" / "portable" / "classes"
TIMEOUT_SECONDS = 120


def fetch(
    url,
    sha1,
    target
):
    """Return a file from the cache, downloading it when missing or damaged.

    Args:
        url
            Official download address.
        sha1
            Expected SHA-1 of the file.
        target
            Where the file is kept.
    Returns:
        The target path.
    Side effects:
        May download and write the file.
    Raises:
        SystemExit
            When the downloaded file does not match its SHA-1.
    """
    if target.exists() and hashlib.sha1(target.read_bytes()).hexdigest() == sha1:
        return target

    print("Downloading", target.name)
    request = urllib.request.Request(url, headers={"User-Agent": "lithodeltas-build"})

    with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
        data = response.read()

    if hashlib.sha1(data).hexdigest() != sha1:
        sys.exit(f"Checksum mismatch, file not used: {url}")

    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)

    return target


def minecraft_jars(
    minecraft
):
    """Get Minecraft and its libraries from Mojang's version file.

    Args:
        minecraft
            The "minecraft" part of dependencies.json.
    Returns:
        A list of jar paths.
    Side effects:
        May download files.
    Raises:
        SystemExit
            When a file does not match its SHA-1.
    """
    version_file = fetch(minecraft["url"], minecraft["sha1"], DEPS / f"{minecraft['version']}.json")
    version = json.loads(version_file.read_text(encoding="utf-8"))
    client = version["downloads"]["client"]
    jars = [fetch(client["url"], client["sha1"], DEPS / f"minecraft-{minecraft['version']}.jar")]

    for library in version["libraries"]:
        artifact = library.get("downloads", {}).get("artifact")
        skipped = any(word in library["name"] for word in minecraft["skip_libraries_containing"])

        if artifact and not skipped:
            jars.append(fetch(artifact["url"], artifact["sha1"], DEPS / "libraries" / artifact["path"]))

    return list(dict.fromkeys(jars))


def find_javac():
    """Find the Java compiler.

    Args:
        None
    Returns:
        The path of javac.
    Side effects:
        None
    Raises:
        SystemExit
            When no JDK is found.
    """
    home = os.environ.get("JAVA_HOME")
    name = "javac.exe" if os.name == "nt" else "javac"

    if home and (pathlib.Path(home) / "bin" / name).exists():
        return str(pathlib.Path(home) / "bin" / name)

    found = shutil.which("javac")

    if not found:
        sys.exit("No JDK found. Install JDK 25 or newer, or set JAVA_HOME.")

    return found


def compile_classes(
    jars,
    release
):
    """Compile the algorithm and the mod.

    Args:
        jars
            Jars to compile against.
        release
            Java version of the classes.
    Returns:
        None
    Side effects:
        Replaces build/portable/classes.
    Raises:
        SystemExit
            When compiling fails.
    """
    shutil.rmtree(CLASSES, ignore_errors=True)
    CLASSES.mkdir(parents=True)
    sources = sorted([*(ROOT / "core/src").rglob("*.java"), *(ROOT / "fabric/src").rglob("*.java")])
    arguments = ["-nowarn", "-cp", os.pathsep.join(str(jar) for jar in jars), "-d", str(CLASSES)]
    arguments += [str(source) for source in sources]
    argument_file = CLASSES.parent / "javac-args.txt"
    quoted = ['"' + argument.replace("\\", "/") + '"' for argument in arguments]
    argument_file.write_text("\n".join(quoted), encoding="utf-8")
    command = [find_javac(), "--release", str(release), "-encoding", "UTF-8", f"@{argument_file}"]

    if subprocess.run(command).returncode != 0:
        sys.exit(f"Compiling failed (JDK {release} or newer is needed).")


def jar_entries(
    default_settings
):
    """List everything that goes into the jar.

    Args:
        default_settings
            Settings files and their places in the jar.
    Returns:
        A dict of name in the jar to file.
    Side effects:
        None
    Raises:
        None
    """
    resources = ROOT / "fabric" / "resources"
    entries = {"LICENSE_lithodeltas": ROOT / "LICENSE"}

    for folder in (CLASSES, resources):
        for file in folder.rglob("*"):
            if file.is_file():
                entries[file.relative_to(folder).as_posix()] = file

    for source, name in default_settings.items():
        entries[name] = ROOT / source

    for preset in (ROOT / "config" / "presets").glob("*.properties"):
        entries[f"lithodeltas/defaults/presets/{preset.name}"] = preset

    return entries


def main():
    """Build the jar.

    Args:
        None
    Returns:
        None
    Side effects:
        Downloads, compiles and writes dist/lithodeltas-<version>.jar.
    Raises:
        SystemExit
            When a step fails.
    """
    wanted = json.loads((ROOT / "fabric/dependencies.json").read_text(encoding="utf-8"))
    mod = json.loads((ROOT / "fabric/resources/fabric.mod.json").read_text(encoding="utf-8"))
    jars = minecraft_jars(wanted["minecraft"])
    jars += [fetch(jar["url"], jar["sha1"], DEPS / jar["name"]) for jar in wanted["jars"]]
    compile_classes(jars, wanted["java_release"])
    target = ROOT / "dist" / f"lithodeltas-{mod['version']}.jar"
    target.parent.mkdir(exist_ok=True)

    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as jar:
        jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\n\r\n")

        for name, file in sorted(jar_entries(wanted["default_settings"]).items()):
            jar.write(file, name)

    print("Built", target.relative_to(ROOT))


if __name__ == "__main__":
    main()
