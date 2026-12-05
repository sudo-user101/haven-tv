#!/usr/bin/env python3
"""Print live YouTube tile matches using the same classifiers as the launcher."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("subject", help="a saved film/TV title or a favourite/related artist")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--film", action="store_true", help="only check film/TV results")
    group.add_argument("--artist", action="store_true", help="only check artist results")
    parser.add_argument("--studio", action="append", default=[], help="verified studio/network name for the title")
    parser.add_argument("--unlisted", action="store_true", help="test film rejection for a title outside the watchlist and likes")
    args = parser.parse_args()
    tools = Path(__file__).resolve().parent
    root = tools.parent
    source = root / "home-launcher/src"
    assets = root / "home-launcher/assets"
    java_home = os.environ.get("JAVA_HOME")
    javac = str(Path(java_home) / "bin/javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    if not javac or not java:
        parser.error("Set JAVA_HOME or add javac and java to PATH.")
    kind = "film" if args.film else "artist" if args.artist else "both"
    with tempfile.TemporaryDirectory(prefix="youtube-tile-") as output:
        subprocess.run([javac, "-encoding", "UTF-8", "-sourcepath", str(source), "-d", output,
                        str(tools / "MixesCheck.java"), str(tools / "YouTubeTileCheck.java")], check=True)
        result = subprocess.run([java, "-cp", output, "com.homeswitch.launcher.YouTubeTileCheck",
                                 str(assets), kind, args.subject, str(not args.unlisted).lower(), *args.studio])
    return result.returncode


if __name__ == "__main__":
    raise SystemExit(main())
