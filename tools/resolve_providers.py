#!/usr/bin/env python3
"""
Builds home-launcher/assets/providers.json from tools/providers.src.json.

providers.src.json lists each streaming service once:
  {"name": "Netflix", "kind": "channel", "packages": ["com.netflix.ninja"], "handles": ["Netflix"]}

This script looks up every YouTube @handle, checks the channel really exists and has a
public video feed, and writes the verified channel IDs into providers.json (which the
launcher reads). Run it after adding or editing a service:

    python3 tools/resolve_providers.py
"""
import json, re, sys, time, urllib.request, html, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "tools", "providers.src.json")
OUT = os.path.join(ROOT, "home-launcher", "assets", "providers.json")
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36"

def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": "en"})
    return urllib.request.urlopen(req, timeout=20).read().decode("utf-8", "ignore")

def resolve(handle, cache):
    if handle in cache:
        return cache[handle]
    try:
        page = get("https://www.youtube.com/@" + handle)
        m = re.search(r'"externalId":"(UC[\w-]{22})"', page)
        t = re.search(r'<meta property="og:title" content="([^"]*)"', page)
        if not m:
            cache[handle] = None
            return None
        cid, title = m.group(1), html.unescape(t.group(1)) if t else handle
        feed = get("https://www.youtube.com/feeds/videos.xml?channel_id=" + cid)
        if "<yt:videoId>" not in feed:
            cache[handle] = None
            return None
        cache[handle] = (cid, title)
        time.sleep(0.3)
        return cache[handle]
    except Exception as e:
        print(f"  ! @{handle}: {e}", file=sys.stderr)
        cache[handle] = None
        return None

def main():
    src = json.load(open(SRC))
    cache, out, problems = {}, [], []
    for p in src["providers"]:
        chans = list(p.get("channelIds", []))          # already-verified IDs pass straight through
        for h in p.get("handles", []):
            r = resolve(h, cache)
            if r:
                chans.append({"id": r[0], "name": r[1]})
            else:
                problems.append(f'{p["name"]}: @{h}')
        entry = {k: v for k, v in p.items() if k not in ("handles", "channelIds")}
        entry["channels"] = chans
        out.append(entry)
        print(f'{p["name"]:<22} {p["kind"]:<9} {len(chans)} channels')
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    json.dump({"version": src.get("version", 1), "providers": out}, open(OUT, "w"), indent=1, ensure_ascii=False)
    print(f"\nwrote {OUT}")
    if problems:
        print("could not resolve:", ", ".join(problems))

if __name__ == "__main__":
    main()
