"""Compile core/src and tests/, then run every test. Minecraft is not needed.

Usage:
  python tests/run_tests.py
Needs a JDK 25 or newer (JAVA_HOME, or java on the PATH).
Exit code 0 = everything passed. Pictures of the test deltas go to build/tests/pictures/.
"""

import os
import pathlib
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "build" / "tests"
CONFIG = str(ROOT / "config")
PICTURES = str(OUT / "pictures")
FIRST_PICTURE_LIMIT_MS = os.environ.get("PREVIEW_LIMIT_MS", "2000")
TESTS = (
    ("MenuCoreTest", CONFIG),
    ("SceneTest", CONFIG, PICTURES),
    ("PreviewTest", CONFIG, PICTURES, FIRST_PICTURE_LIMIT_MS),
)


def tool(
    name
):
    """Find a JDK program.

    Args:
        name
            "java" or "javac".
    Returns:
        Its path, or the plain name when it should be on the PATH.
    Side effects:
        None
    Raises:
        None
    """
    home = os.environ.get("JAVA_HOME")

    return str(pathlib.Path(home) / "bin" / name) if home else name


def main():
    """Compile and run every test.

    Args:
        None
    Returns:
        None
    Side effects:
        Replaces build/tests; prints the results.
    Raises:
        SystemExit
            With 1 when compiling or a test fails.
    """
    shutil.rmtree(OUT, ignore_errors=True)
    classes = OUT / "classes"
    classes.mkdir(parents=True)
    sources = [*(ROOT / "core/src").rglob("*.java"), *(ROOT / "tests").glob("*.java")]
    argument_file = OUT / "sources.txt"
    argument_file.write_text("\n".join(f'"{source.as_posix()}"' for source in sources), encoding="utf-8")
    compiled = subprocess.run([tool("javac"), "-nowarn", "-encoding", "UTF-8", "-d", str(classes), f"@{argument_file}"])

    if compiled.returncode != 0:
        sys.exit(1)

    failed = []

    for name, *arguments in TESTS:
        print(f"\n=== {name}", flush=True)

        if subprocess.run([tool("java"), "-cp", str(classes), name, *arguments]).returncode != 0:
            failed.append(name)

    print("\nFAILED: " + ", ".join(failed) if failed else "\nAll tests passed")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
