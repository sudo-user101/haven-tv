#!/usr/bin/env python3
"""Check Haven's production metadata resolver against 20 songs from a networked dev machine."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

SONGS = [
    ("Beyoncé", "CUFF IT"),
    ("Dua Lipa", "Blow Your Mind (Mwah)"),
    ("Kendrick Lamar", "HUMBLE."),
    ("Billie Eilish", "bad guy"),
    ("The Weeknd", "Blinding Lights"),
    ("Frank Ocean", "Pink + White"),
    ("SZA", "Good Days"),
    ("Rihanna", "Diamonds"),
    ("Nirvana", "Smells Like Teen Spirit"),
    ("Daft Punk", "Get Lucky"),
    ("Radiohead", "Creep"),
    ("Fleetwood Mac", "Dreams"),
    ("Adele", "Rolling in the Deep"),
    ("Tyler, The Creator", "EARFQUAKE"),
    ("Chance the Rapper", "Cocoa Butter Kisses"),
    ("Drake", "Marvins Room"),
    ("Housefires", "Good Good Father"),
    ("Tyla", "Water"),
    ("Black Coffee", "Drive"),
    ("Miriam Makeba", "Pata Pata"),
]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--songs", type=Path, help="Optional UTF-8 artist<TAB>title file")
    args = parser.parse_args()
    songs = SONGS
    if args.songs:
        songs = [tuple(row.split("\t")) for row in args.songs.read_text(encoding="utf-8").splitlines()
                 if row.strip() and not row.lstrip().startswith("#")]
        if not songs or any(len(row) != 2 or not all(field.strip() for field in row) for row in songs):
            parser.error("Expected at least one artist<TAB>title row")

    java_home = os.environ.get("JAVA_HOME")
    javac = str(Path(java_home) / "bin" / "javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin" / "java") if java_home else shutil.which("java")
    if not javac or not java or not all(os.access(command, os.X_OK) for command in (javac, java)):
        parser.error("Set JAVA_HOME to a JDK or add its bin directory to PATH")

    tools = Path(__file__).resolve().parent
    source = tools.parent / "home-launcher/src/com/homeswitch/launcher"
    classes = ["JsonValue", "ViewingModes", "MusicRules", "SongMatch", "SongDetails", "SongDetailsSources"]
    with tempfile.TemporaryDirectory(prefix="haven-song-details-") as output:
        subprocess.run([javac, "-encoding", "UTF-8", "-d", output,
                        *(str(source / (name + ".java")) for name in classes),
                        str(tools / "SongDetailsCheck.java")], check=True)
        run = subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", output,
                              "com.homeswitch.launcher.SongDetailsCheck"],
                             input="".join(f"{artist}\t{title}\n" for artist, title in songs), encoding="utf-8")
        return run.returncode


if __name__ == "__main__":
    raise SystemExit(main())
