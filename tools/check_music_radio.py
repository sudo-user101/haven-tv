#!/usr/bin/env python3
"""Print Deezer shelves, song families, artist shares, discovery bursts and genre violations."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artist")
    parser.add_argument("--genre", default="", help="Filter Discover to this mode genre")
    parser.add_argument("--fixture", default="", help="Read endpoint responses from a local JSON fixture")
    parser.add_argument("--songs", type=int, default=50, help="Number of simulated picks (default 50)")
    args = parser.parse_args()
    if args.songs < 1:
        parser.error("--songs must be positive")
    java_home = os.environ.get("JAVA_HOME")
    if not java_home:
        local_jdk = Path.home() / "Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home"
        if (local_jdk / "bin/javac").is_file():
            java_home = local_jdk
    javac = str(Path(java_home) / "bin/javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    if not javac or not java or not all(os.access(command, os.X_OK) for command in (javac, java)):
        parser.error("Set JAVA_HOME to a JDK or add its bin directory to PATH")

    tools = Path(__file__).resolve().parent
    source = tools.parent / "home-launcher/src/com/homeswitch/launcher"
    classes = ("AreaFinder", "ChannelSearch", "DayPart", "Discovery", "DiscoveryRanking", "ForYou",
               "FullPlayback", "FullRotation", "JsonValue", "LookupTitle", "MixRules", "MixTracklist",
               "MusicDiscovery", "MusicRadio", "MusicRules", "MusicSequence", "MusicGenre", "MusicTaste", "OwnerMusic",
               "SongMatch", "SongVideo", "TrailerParent", "ViewingModes")
    with tempfile.TemporaryDirectory(prefix="haven-music-radio-") as output:
        subprocess.run([javac, "-encoding", "UTF-8", "-sourcepath", str(source.parents[2]), "-d", output,
                        *(str(source / (name + ".java")) for name in classes),
                        str(tools / "MusicRadioCheck.java")], check=True)
        return subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", output, "com.homeswitch.launcher.MusicRadioCheck",
                               args.artist, args.genre, args.fixture, str(args.songs)]).returncode


if __name__ == "__main__":
    raise SystemExit(main())
