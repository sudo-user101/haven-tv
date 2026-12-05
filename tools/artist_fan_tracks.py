#!/usr/bin/env python3
"""Compile public ListenBrainz artist-radio results into Haven's candidate format."""
import argparse
import json
import urllib.parse
import urllib.request
import uuid

BASE = "https://api.listenbrainz.org/1"


def fetch(path, **query):
    url = BASE + path + "?" + urllib.parse.urlencode(query)
    request = urllib.request.Request(url, headers={"User-Agent": "Haven artist radio catalogue"})
    with urllib.request.urlopen(request, timeout=15) as response:
        return json.load(response)


def artist_tracks(name, mbid):
    radio = fetch(f"/lb-radio/artist/{mbid}", mode="medium", max_similar_artists=6,
                  max_recordings_per_artist=2, pop_begin=15, pop_end=85)
    by_artist = [[row for row in tracks if row.get("recording_mbid")]
                 for artist, tracks in radio.items() if artist != mbid]
    # Alternate artists before adding a second track from any one artist.
    entries = [rows[index] for index in range(2) for rows in by_artist if len(rows) > index]
    if not entries:
        return []
    metadata = fetch("/metadata/recording/", inc="recording artist",
                     recording_mbids=",".join(dict.fromkeys(row["recording_mbid"] for row in entries)))
    results = []
    seen = set()
    for row in entries:
        record = metadata.get(row["recording_mbid"], {})
        title = record.get("recording", {}).get("name", "")
        credits = record.get("artist", {}).get("artists", [])
        artist = credits[0]["name"] if credits else row.get("similar_artist_name", "")
        if not artist or not title or artist.casefold() == name.casefold():
            continue
        key = (artist.casefold(), title.casefold())
        if key in seen:
            continue
        seen.add(key)
        results.append({"seed": name, "artist": artist, "title": title,
                        "recording_mbid": row["recording_mbid"]})
    return results


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artists", nargs="+", metavar="NAME=MBID")
    args = parser.parse_args()
    results = []
    for value in args.artists:
        name, separator, identifier = value.rpartition("=")
        if not separator or not name.strip():
            parser.error("Provide artist names and MusicBrainz IDs as NAME=MBID")
        results.extend(artist_tracks(name.strip(), str(uuid.UUID(identifier))))
    print(json.dumps(results, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
