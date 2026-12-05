#!/usr/bin/env python3
"""Print Haven's selected video tier for ten songs using live YouTube results."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


SONGS = [
    ("Tyla", "Water", 200),
    ("Beyoncé", "CUFF IT", 225),
    ("Kendrick Lamar", "HUMBLE.", 177),
    ("J. Cole", "No Role Modelz", 292),
    ("21 Savage", "a lot", 288),
    ("Billie Eilish", "bad guy", 194),
    ("Drake", "Passionfruit", 299),
    ("Future", "Mask Off", 204),
    ("Lil Wayne", "A Milli", 221),
    ("Earth, Wind & Fire", "September", 215),
]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artist", nargs="?")
    parser.add_argument("song", nargs="?")
    parser.add_argument("--unreleased", action="store_true", help="Also check unreleased discovery")
    parser.add_argument("--seconds", type=int, default=0, help="Reference song length, or use a matching Topic upload")
    args = parser.parse_args()
    if bool(args.artist) != bool(args.song):
        parser.error("Supply both artist and song, or omit both to check ten songs")
    songs = SONGS if args.artist is None else [(args.artist, args.song, args.seconds)]
    java_home = os.environ.get("JAVA_HOME")
    javac = str(Path(java_home) / "bin/javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    if java_home is None:
        bundled = Path.home() / "Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home/bin"
        if (bundled / "javac").is_file():
            javac, java = str(bundled / "javac"), str(bundled / "java")
    if not javac or not java or not all(os.access(command, os.X_OK) for command in (javac, java)):
        parser.error("Set JAVA_HOME to a JDK or add its bin directory to PATH")

    tools = Path(__file__).resolve().parent
    source = tools.parent / "home-launcher/src/com/homeswitch/launcher"
    classes = ["AreaFinder", "ChannelSearch", "DayPart", "JsonValue", "MixRules", "MixTracklist", "MixYouTube",
               "MusicDiscovery", "MusicRules", "MusicSequence", "OwnerMusic", "SongMatch", "SongVideo", "ViewingModes"]
    with tempfile.TemporaryDirectory(prefix="haven-music-videos-") as output:
        subprocess.run([javac, "-encoding", "UTF-8", "-sourcepath", str(source.parents[2]), "-d", output,
                        *(str(source / (name + ".java")) for name in classes),
                        str(tools / "MixesCheck.java"), str(tools / "MusicVideosCheck.java")], check=True)
        arguments = ["--unreleased"] if args.unreleased else []
        for artist, song, seconds in songs:
            arguments.extend((artist, song, str(seconds)))
        return subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", output,
                               "com.homeswitch.launcher.MusicVideosCheck", *arguments]).returncode


if __name__ == "__main__":
    raise SystemExit(main())
