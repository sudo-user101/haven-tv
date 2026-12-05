#!/usr/bin/env python3
"""Sample live YouTube classification, score labelled samples, or check discovery on a connected TV."""

import argparse
import csv
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile


def sample(channel, query):
    tools = Path(__file__).resolve().parent
    source = tools.parent / "home-launcher/src/com/homeswitch/launcher"
    classes = [
        "AreaFinder", "ChannelSearch", "DayPart", "Discovery", "JsonValue", "MixRules", "MixTracklist",
        "MixYouTube", "MusicDiscovery", "MusicRules", "MusicSequence", "OwnerMusic", "SongMatch", "SongVideo",
        "ViewingModes",
    ]
    java_home = os.environ.get("JAVA_HOME")
    javac = str(Path(java_home) / "bin/javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    if not javac or not java:
        raise SystemExit("Set JAVA_HOME to a JDK or add javac and java to PATH.")
    with tempfile.TemporaryDirectory(prefix="haven-discovery-") as output:
        subprocess.run([javac, "-encoding", "UTF-8", "-sourcepath", str(source.parents[2]), "-d", output,
                        *(str(source / (name + ".java")) for name in classes),
                        str(tools / "MixesCheck.java"), str(tools / "DiscoveryCheck.java")], check=True)
        subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", output,
                        "com.homeswitch.launcher.DiscoveryCheck", channel, query], check=True)


def score(path):
    with path.open(encoding="utf-8", newline="") as content:
        rows = list(csv.DictReader(content, delimiter="\t"))
    labels = {"performance", "other", "unknown"}
    for source in ("upload", "search"):
        subset = [row for row in rows if row["source"] == source]
        if not subset or any(row["actual"] not in labels or row["prediction"] not in labels for row in subset):
            raise SystemExit(f"Provide a sample with an actual label for every {source} row.")
        predicted = sum(row["prediction"] == "performance" for row in subset)
        true_positives = sum(row["prediction"] == row["actual"] == "performance" for row in subset)
        actual = sum(row["actual"] == "performance" for row in subset)
        precision = f"{true_positives / predicted:.1%}" if predicted else "n/a"
        print(f"{source} ({len(subset)} rows) | performance precision {precision} | missed {actual - true_positives}/{actual}")
        for row in subset:
            if row["actual"] != row["prediction"]:
                print(f"  {row['video_id']}  {row['prediction']} → {row['actual']}  {row['title']}")


def device(history):
    log = subprocess.check_output(["adb", "logcat", "-d", "-s", "HomeLauncher:I", "*:S"], text=True)
    picks = re.findall(r"discovery pick: requested=(\w+) served=(\w+) fallback=(\w+) duration_ms=(\d+) outcome=(\w+)", log)
    attempts = re.findall(r"discovery playback: strategy=(\w+) duration_ms=(\d+) outcome=(\w+)", log)
    if not picks or not attempts:
        raise SystemExit("Play recommended full-screen items through to settlement with For You enabled, then retry.")
    strategies = {"personal", "related", "explore"}
    for requested, served, fallback, _, _ in picks:
        if requested not in strategies or served not in strategies | {"null"}:
            raise SystemExit(f"Unexpected strategy in discovery log: {requested}/{served}")
        if (requested != served) != (fallback == "true"):
            raise SystemExit(f"Unexpected fallback for {requested}/{served}: {fallback}")
    for strategy in ("personal", "related", "explore"):
        durations = [int(ms) for _, served, _, ms, _ in picks if served == strategy]
        settled = [outcome for served, _, outcome in attempts if served == strategy]
        print(f"{strategy} | served {len(durations)} | max rank ms {max(durations, default=0)} | outcomes {settled}")
    quiet = [int(ms) for ms in re.findall(r"discovery explanation: quiet_ms=(\d+)", log)]
    if any(ms < 30_000 for ms in quiet):
        raise SystemExit("An explanation appeared during the remote-input quiet period.")
    print(f"explanations observed: {len(quiet)}")
    print(f"fallbacks {sum(pick[2] == 'true' for pick in picks)}/{len(picks)}")
    if history is not None:
        validate_history(history, strategies)


def validate_history(path, strategies):
    fields = {"strategy", "reason_type", "related_id", "related_title"}
    related = 0
    with path.open(encoding="utf-8") as content:
        for line in content:
            row = json.loads(line)
            if not fields <= row.keys() or row["strategy"] not in strategies | {None}:
                raise SystemExit("Playback export lacks valid discovery fields.")
            if row["strategy"] == "related" and row["reason_type"] in {"liked", "completed", "bookmarked"}:
                if not row["related_id"] or not row["related_title"]:
                    raise SystemExit("Related playback is missing its reference.")
                related += 1
    print(f"exported related attempts with a reference: {related}")


def main():
    parser = argparse.ArgumentParser(description=__doc__,
        epilog="Save sample output as TSV, label each actual value after reviewing the video, then run score.")
    commands = parser.add_subparsers(dest="command", required=True)
    live = commands.add_parser("sample", help="Write live upload and search samples as TSV.")
    live.add_argument("channel_id")
    live.add_argument("query")
    labelled = commands.add_parser("score", help="Score a sample after filling in its actual column.")
    labelled.add_argument("tsv", type=Path)
    tv = commands.add_parser("device", help="Read strategy and outcome logs from the connected TV.")
    tv.add_argument("--history", type=Path, help="Validate fullscreen_history.jsonl from a device export.")
    args = parser.parse_args()
    if args.command == "sample":
        sample(args.channel_id, args.query)
    elif args.command == "score":
        score(args.tsv)
    else:
        device(args.history)


if __name__ == "__main__":
    main()
