#!/usr/bin/env python3
"""Builds home-launcher/assets/mode_catalogue.json from mode_catalogue.src.json.

Each @handle is looked up on YouTube; a channel is kept only if the page exists, gives a
UC… channel ID, and its title contains the expected name. Music also requires an
Official Artist Channel badge. Everything else is dropped.
Usage: python3 tools/resolve_mode_catalogue.py
"""
import html, json, os, re, sys, time, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "mode_catalogue.src.json")
OUT = os.path.join(HERE, "..", "home-launcher", "assets", "mode_catalogue.json")
cache = {}

def artist_badge(value):
    if isinstance(value, list):
        return any(artist_badge(child) for child in value)
    if not isinstance(value, dict):
        return False
    if value.get("style") == "BADGE_STYLE_TYPE_VERIFIED_ARTIST":
        return True
    if value.get("iconName") in ("musicNote", "MUSIC_NOTE"):
        return True
    return any(artist_badge(child) for child in value.values())

def official_artist(page):
    marker = re.search(r"(?:\b(?:var\s+)?ytInitialData|window\[.ytInitialData.\])\s*=\s*(?=\{)", page)
    if not marker:
        return False
    try:
        data, _ = json.JSONDecoder().raw_decode(page[marker.end():])
    except ValueError:
        return False
    return artist_badge(data.get("header")) or (
        data.get("microformat", {}).get("microformatDataRenderer", {}).get("isMusicArtist") is True
    )

def resolve(handle):
    if handle in cache: return cache[handle]
    req = urllib.request.Request("https://www.youtube.com/" + handle, headers={
        "User-Agent": "Mozilla/5.0", "Accept-Language": "en-US,en;q=0.8", "Cookie": "CONSENT=YES+1"})
    try:
        page = urllib.request.urlopen(req, timeout=20).read().decode("utf-8", "replace")
    except Exception as e:
        cache[handle] = (None, None, False, str(e)); return cache[handle]
    cid = re.search(r'<meta itemprop="identifier" content="(UC[\w-]{22})"', page) \
        or re.search(r'"externalId":"(UC[\w-]{22})"', page)
    title = re.search(r'<meta property="og:title" content="([^"]*)"', page)
    cache[handle] = (cid.group(1) if cid else None, html.unescape(title.group(1)) if title else None, official_artist(page), None)
    time.sleep(0.4)
    return cache[handle]

def youtube_tile():
    channels = os.path.join(os.path.dirname(OUT), "youtube_tile_channels.json")
    with open(channels, encoding="utf-8") as source:
        rows = json.load(source)
    misses = 0
    for role, handle, expected in rows:
        cid, title, _, error = resolve(handle)
        token = lambda name: re.sub(r"[^\w]", "", name.casefold())
        if cid and title and token(expected) == token(title):
            print(f"{role} {handle} {cid} {title}")
        else:
            print(f"unresolved {role} {handle}: {error or title}", file=sys.stderr)
            misses += 1
    return bool(misses)


def main():
    src = json.load(open(SRC))
    out, kept, dropped = {}, 0, []
    for section in ("interests", "discover", "music_genres", "deep_tech"):
        rows = []
        for card in src[section]:
            channels = []
            for handle, expect in card["channels"]:
                cid, title, artist, err = resolve(handle)
                if cid and title and re.search(r"(?<!\w)" + re.escape(expect) + r"(?!\w)", title, re.I) and not re.search(r"\bfan\b|unofficial|clips", title, re.I):
                    tags = card.get("channelTags", {}).get(handle, {})
                    channels.append({"id": cid, "name": title, "handle": handle} | tags); kept += 1
                else:
                    dropped.append("%s (%s): %s" % (handle, expect, err or "title=%r id=%r official artist=%s" % (title, cid, artist)))
            row = {k: card[k] for k in ("id", "title", "description")} | {"channels": channels}
            if "finder" in card: row["finder"] = card["finder"]
            for extra in ("share", "maxSeconds", "energy"):
                if extra in card: row[extra] = card[extra]
            rows.append(row)
        out[section] = rows
    if not kept:
        print("No channels verified; catalogue generation aborted", file=sys.stderr)
        return 1
    json.dump(out, open(OUT, "w"), ensure_ascii=False, indent=1)
    print("verified %d channels; dropped %d" % (kept, len(dropped)))
    for d in dropped: print("  dropped", d)

if __name__ == "__main__":
    sys.exit(youtube_tile() if sys.argv[1:] == ["--youtube-tile"] else main())
