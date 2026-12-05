#!/usr/bin/env python3
"""Describe songs and rank similar tracks. Pass each song as 'Artist — Song'."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", default="", help="Read stored Deezer endpoint responses")
    parser.add_argument("songs", nargs="+")
    args = parser.parse_args()
    java_home = os.environ.get("JAVA_HOME")
    if not java_home:
        local_jdk = Path.home() / "Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home"
        if (local_jdk / "bin/javac").is_file():
            java_home = local_jdk
    javac = str(Path(java_home) / "bin/javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    if not javac or not java:
        parser.error("Set JAVA_HOME to a JDK or add its bin directory to PATH")
    tools = Path(__file__).resolve().parent
    source = tools.parent / "home-launcher/src"
    with tempfile.TemporaryDirectory(prefix="haven-vibe-") as output:
        subprocess.run([javac, "--release", "8", "-encoding", "UTF-8", "-sourcepath", str(source),
                        "-d", output, str(tools / "VibeCheck.java"), str(tools / "MusicRadioCheck.java")], check=True)
        return subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", output,
                               "com.homeswitch.launcher.VibeCheck", args.fixture, *args.songs]).returncode


if __name__ == "__main__":
    raise SystemExit(main())
