#!/usr/bin/env python3
"""Run Haven's mix acceptance and tracklist parser against five live YouTube searches."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.parse_args()
    java_home = os.environ.get("JAVA_HOME")
    javac = str(Path(java_home) / "bin" / "javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin" / "java") if java_home else shutil.which("java")
    if not javac or not java or not all(os.access(command, os.X_OK) for command in (javac, java)):
        parser.error("Set JAVA_HOME to a JDK or add its bin directory to PATH")

    tools = Path(__file__).resolve().parent
    launcher = tools.parent / "home-launcher"
    source = launcher / "src/com/homeswitch/launcher"
    classes = ["AreaFinder", "ChannelSearch", "DayPart", "JsonValue", "MixRules", "MixTracklist", "MixYouTube",
               "MusicDiscovery", "MusicRules", "MusicSequence", "SongMatch", "SongVideo", "ViewingModes"]
    with tempfile.TemporaryDirectory(prefix="haven-mix-check-") as output:
        subprocess.run([javac, "-encoding", "UTF-8", "-sourcepath", str(source.parents[2]), "-d", output,
                        *(str(source / (name + ".java")) for name in classes),
                        str(tools / "MixesCheck.java")], check=True)
        return subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", output, "com.homeswitch.launcher.MixesCheck",
                               str(launcher / "assets/mode_catalogue.json")]).returncode


if __name__ == "__main__":
    raise SystemExit(main())
