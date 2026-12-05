#!/usr/bin/env python3
"""Check trailer metadata against 40 titles using the launcher's Java resolver."""

import argparse
from pathlib import Path
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog="Live mode uses ANDROID_SDK, JAVA_HOME and Android Studio's layoutlib.jar "
               "(override with ANDROID_LAYOUTLIB). Optional keys come from TMDB_API_KEY, "
               "OMDB_API_KEY, TRAKT_API_KEY, TVDB_API_KEY, TVDB_PIN and SIMKL_API_KEY.",
    )
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument(
        "--keyless", action="store_true",
        help="skip all credentialed sources, even when their keys are set in the environment",
    )
    mode.add_argument(
        "--self-test", action="store_true",
        help="validate the fixture and exercise the production resolver with offline HTTP fixtures",
    )
    args = parser.parse_args()
    runner = Path(__file__).resolve().with_name("measure_title_metadata.sh")
    command = [str(runner)]
    if args.keyless:
        command.append("--keyless")
    elif args.self_test:
        command.append("--self-test")
    return subprocess.call(command)


if __name__ == "__main__":
    sys.exit(main())
