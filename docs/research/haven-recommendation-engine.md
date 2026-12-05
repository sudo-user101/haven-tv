# Haven — recommendation engine, video intelligence & local activity history

Status: **research + design, no implementation yet** (2026-11-19). Lead: Claude. Independent review: Codex (see §16, pending).
Legend: **[V]** verified in code or on the TV · **[D]** from official documentation (cited) · **[L]** published literature (not re-measured here) · **[A]** assumption, to be measured.

---

## 1. Existing architecture audit

### 1.1 What exists [V]

| Area | Implementation | Files |
|---|---|---|
| Discovery | Per dock app, a pool of up to **150 links** (`Feeds.MAX_LINKS`), topped up **20 per round** (`PER_ROUND`); full refresh ≤ every **30 min**, extra discovery ≤ every 10 min per app in full screen. Sources: YouTube channel **RSS feeds** (keyless), YouTube **search-page scraping** (`TrendingClient.searchFirst/searchPage`), TMDB/TVmaze/IMDb lookups for credits/genres, Plex server API, providers registry (`assets/providers.json`, verified channel IDs). View-mode additions via `ModeEffects` + `ModeCatalogue` (74 verified channels) + `AreaFinder` (1 search / 10 min). | `Feeds`, `TrendingClient`, `Providers`, `ModeEffects`, `AreaFinder` |
| Thumbnails | Streamed `i.ytimg.com/vi/<id>/maxresdefault.jpg`; decoded RGB_565 into an `LruCache` of 1/8 memory class; portraits LRU 12. | `Images` |
| Dock previews | YouTube **IFrame embed in a WebView** (CSS hides all but `<video>`, AdShield, hidden 3.5 s warm-up, half-res 960×540 ×2 layout); Plex via `SurfaceView` + `MediaPlayer`. | `Backdrop` |
| Full screen | Same player retained (no reload), framing animated; Up Next with an optional **second WebView** preloaded during the 10 s countdown when MemAvailable ≥ 350 MB (measured gap 88 ms on the TV). | `Backdrop`, `HomeActivity` |
| Ranking | `ForYou`: weighted affinity per key `channel/genre/kind/provider` (weights 1/.7/.5/.4), 14-day half-life, 30-min session boosts, clamp [−6, 12], score = 1.2·Σaffinity + .4·log10(views) + freshness(10 d) + noise − repeat penalty; 20 % exploration of new channels/genres; diversity rule over last 7 items. | `ForYou` |
| Daily set | `DailyRotation`: 40 items/app/day, ≤ 3 shows each, ≥ 2 h or 15 items apart. | `DailyRotation` |
| Learning signals | IMPRESSION, HOME_WATCH(×fraction, w 2), HOME_SKIP(−1), FULLSCREEN(3), FULL_PLAYING, FINISHED(4), OPEN(3), REWATCH(2, automatic). **FULL_SKIP(−2) is defined but never recorded.** | `ForYou`, `HomeActivity.recordSignal` |
| Storage | One JSON per scope `files/for-you-<profile>[:<mode>].json` via `AtomicFile`, **whole file rewritten** (debounced) on change; `history` capped 2 000 and pruned after 30 days; SharedPreferences for rotation, watchlist, modes, finder; watchlist JSON per profile. No SQLite. | `ForYouStore`, `WatchlistStore`, `ModePrefs` |
| Profiles & modes | Local profiles (`AppPrefs`, id `p1` = owner); **view modes are a layer inside a profile** (`ViewingModes`: Just Me / Wife / Guest / Person 1 + custom). For You scope = `profile` for Just Me, `profile:mode` otherwise (`ModeTastes.scope`) → modes don't contaminate each other; two profiles with a same-named mode are isolated because ids are profile-scoped. | `AppPrefs`, `ViewingModes`, `ModePrefs`, `ModeTastes` |
| Pill / remote | Island scheduler, PillTimeline, MorphText; full-screen key map (▲ controls, ▼ dock/buttons, OK/OK-OK). | `HomeActivity`, `Island*`, `Pill*` |
| Build | Plain Java 8, no Gradle, **no libraries**; minSdk 26 / target 30. | `build.sh`, manifest |

### 1.2 Weaknesses and failure points [V unless marked]

1. **Dock previews train the model** (IMPRESSION/HOME_WATCH/HOME_SKIP) — contradicts the program's rule that passive wallpaper must not learn.
2. **No explicit feedback** (no like/dislike); the strongest signals are implicit.
3. **No event log** — only aggregated affinities; history can't be exported, audited or rebuilt, and a bug in weighting is unrecoverable.
4. **Full-screen skip not recorded** (`FULL_SKIP` unused); "short watch" isn't distinguished from "interrupted".
5. **Whole-file JSON rewrite** per change (up to 2 000 history + 2 000 affinities) — O(n) write amplification on the main persistence path.
6. **Availability not verified**: removed/private/region-blocked videos are only discovered when the embed errors (`Bridge.error` → error ladder).
7. **Metadata staleness**: titles/views from scraping are never refreshed; no 30-day rule.
8. **Scraping fragility**: `ytInitialData` layout changes break discovery silently (seen: OkHttp "too many follow-ups", audit FD-6).
9. Launcher PSS ~198 MB [V, AK build] vs 120 MB target; dock jank 12.7 % [V].

---

## 2. Research findings

### 2.1 Provider policy [D]
YouTube API Services — Developer Policies (https://developers.google.com/youtube/terms/developer-policies):
- **III.E.6** must not scrape; **III.I.14** must not use technology other than the API to retrieve API data.
- **III.I.5** must not modify, interfere with, replace or **block advertisements**.
- **III.I.6** must not modify/block any portion of a YouTube player; **III.I.7** must not separate/isolate/modify audio or video components; **III.I.9** no background player.
- **III.E.4.b/c** non-authorized API data (e.g. statistics) **≤ 30 days**, then delete or refresh; **III.E.4.e** keep stored data consistent with current data.
- **III.E.4.g** users must be able to request deletion; delete within 7 days.
- **III.I.2** must not automate views/likes/dislikes without user action.

### 2.2 Preloading [D]
Media3 `PreloadManager`/`DefaultPreloadManager` (https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager) preloads **ExoPlayer `MediaSource`s** in a one-dimensional list ranked by distance from the current item. **Not applicable to Haven today**: (a) the project has no libraries/Gradle, Media3 would be a new dependency; (b) YouTube plays through the IFrame embed, not an ExoPlayer `MediaSource` (and extracting the stream to feed ExoPlayer would violate III.I.7). Plex (`MediaPlayer`) could move to ExoPlayer later, but the gain is unmeasured **[A]**.

### 2.3 Recommendation techniques [L]
- Two-stage **candidate retrieval → ranking** is the standard industrial pattern (Covington et al., *Deep Neural Networks for YouTube Recommendations*, RecSys 2016). Haven already has it in miniature: per-app pools (retrieval) → `ForYou.pick` (ranking).
- **Contextual bandits** (Li et al., *A Contextual-Bandit Approach to Personalized News Article Recommendation*, WWW 2010 — LinUCB) and **Thompson sampling** balance exploration/exploitation with uncertainty estimates; LinUCB needs a d×d matrix per arm or shared model.
- **Diversity-aware reranking** (MMR, Carbonell & Goldstein, SIGIR 1998) penalises similarity to already-chosen items.
- Implicit feedback is noisy; explicit feedback is sparse but reliable (Hu, Koren & Volinsky, *Collaborative Filtering for Implicit Feedback Datasets*, ICDM 2008 — confidence-weighted implicit signals).
- Embeddings / matrix factorisation need many users or many interactions; a single household has neither.

---

## 3. Algorithm comparison

Scale: ●●● best … ● worst, for **one household on a 2 GB box**.

| Approach | Accuracy w/ little data | CPU | RAM | Storage | Network | Complexity | Verdict |
|---|---|---|---|---|---|---|---|
| Content-based weighted scoring (current) | ●●● | ●●● | ●●● | ●●● | ●●● | ●●● | **Keep as core** |
| + explicit feedback & completion tiers | ●●● | ●●● | ●●● | ●●● | ●●● | ●●● | **Add** |
| + two-timescale (long-term vs session) | ●●● | ●●● | ●●● | ●●● | ●●● | ●●● | **Already partial — formalise** |
| + count-based uncertainty bonus (UCB-lite) | ●●● | ●●● | ●●● | ●●● | ●●● | ●●● | **Replace the flat 20 % exploration** |
| LinUCB / full contextual bandit | ●● | ●● | ●● | ●● | ●●● | ● | Not justified (features are categorical; UCB-lite captures the benefit) |
| Thompson sampling (Beta per key) | ●●● | ●●● | ●●● | ●●● | ●●● | ●● | Viable alternative to UCB-lite; slightly more state |
| MMR diversity rerank | ●●● | ●●● | ●●● | — | — | ●●● | **Use for the queue (top-k)** |
| Matrix factorisation / embeddings | ● | ● | ● | ●● | ●● | ● | **Reject** (one household, no co-occurrence data) |
| On-device neural model | ● | ● | ● | ● | ● | ● | **Reject** |

---

## 4. Recommended architecture

**Keep the existing hybrid scorer; change *what it learns from* and *how it explores*.** No new frameworks.

```
Dock (wallpaper)                         Full screen (personal feed)
 per-app pool → DailyRotation → muted     per-app pool + mode tastes → candidate filter
 popularity+freshness+mode tastes only     → ForYou score (UCB-lite) → MMR top-5 queue
 NO learning, NO history                   → play → events → SQLite history → affinities
```

- **Dock**: selection uses DailyRotation + popularity/freshness + the active mode's tastes (static priors). **It records nothing** (no IMPRESSION/HOME_WATCH/HOME_SKIP learning). Only explicit actions taken on the dock (OK to open the app, bookmark) count. *Needs owner approval — changes current behaviour.*
- **Full screen**: the only place implicit learning happens.

---

## 5. Scoring strategy

Per (profile, mode) scope. Keys unchanged: channel (1.0), genre (.7), kind (.5), provider (.4).

| Event | Long-term delta | Session delta (30 min) | Notes |
|---|---|---|---|
| LIKE | +5 | +2 | strongest positive |
| DISLIKE | −6 on keys; item **excluded** in this mode | −3 | channel-level block only after 2 dislikes of the same channel in 30 days |
| Bookmark / watchlist add | +3 | +1 | |
| Completed (≥ 90 % or `ended`) | +3 | +1 | |
| Mostly (50–90 %) | +2 | +1 | |
| Partial (10–50 % and ≥ 30 s) | +0.5 | +0.5 | |
| Opened (< 10 % or < 15 s) | 0 | 0 | never inferred as dislike |
| Early skip (< 15 s, Next pressed) | **0** | −1 | session only: "wanted something else", decays in 30 min |
| Replay / resume | +2 | +1 | replaces automatic REWATCH-on-impression |
| Watchlist remove | −1 | 0 | weak |

- **Per-event cap**: one event changes a key by at most its delta × weight; key clamp [−6, 12] (existing); 14-day half-life long-term (existing; consider 30 d for explicit LIKE/DISLIKE — **[A] test**).
- **Score** = 1.2·Σ affinity(long+session) + 0.4·log10(views+10) + freshness(10 d) + **UCB-lite** − repeat penalty.
  - UCB-lite: `+0.6 · sqrt(ln(N+1)/(n_key+1))` for channel and genre, where N = events in scope, n_key = events touching that key. Replaces the flat 20 % random exploration; new modes (N≈0) naturally explore; decays as evidence grows.
  - Repeat penalty: −2 if impressed in full screen < 2 h (existing) ; excluded if completed < 7 d (existing).
- **Cold start**: mode tastes (interests/favourites/artists/genres) give priors of +1 per matching key, never stored as events.

## 6. Content discovery pipeline

`discover → validate → dedupe → verify availability → filter → rank → queue → play → feedback → history`

1. **Discover** (existing sources, unchanged cadence; AreaFinder 1 req/10 min).
2. **Validate**: id regex (`[\w-]{11}` for YouTube, numeric for TMDB/TVmaze, Plex ratingKey), provider tag, canonical URL `https://www.youtube.com/watch?v=<id>`.
3. **Dedupe** by `provider:content_id` (existing `feedId`).
4. **Availability** (new, lazy): only for items entering the full-screen queue — YouTube oEmbed `https://www.youtube.com/oembed?url=…&format=json` (200 = public/embeddable; 401/403/404 = drop) **[A: verify response codes on the TV]**; result cached 7 days. Embed `onError` 100/101/150 → mark unavailable for 30 days.
5. **Filter**: mode `avoid` genres, disliked items, unavailable, completed < 7 d.
6. **Rank** (§5) → **MMR top-k** (λ = 0.7 relevance / 0.3 dissimilarity on channel+genre).
7. **Attribution**: never claim a YouTube trailer is "on Netflix" unless the channel is the verified official channel (existing `Providers` rule) or TMDB watch-providers (ZA) confirms availability.
8. **Staleness**: metadata older than 30 days is refreshed or dropped (aligns with III.E.4.c for API-sourced fields).
9. **Failures**: network errors back off (existing `Backoff`); a failed candidate is replaced from the pool without blocking UI.

## 7. Queue management

- One **session queue** per full-screen session: size **5** (scored), replenished asynchronously when < 3, from the local pool (no network per Next).
- **Prepare only the next item**: the existing second-WebView preload during Up Next (gated MemAvailable ≥ 350 MB, destroyed after swap). Never more than 2 decoders.
- Adaptive: if MemAvailable < 350 MB or the previous handover failed, queue size 3 and no preload.
- Measure before/after: handover gap (logged `full next: gap=`), PSS during countdown, rebuffer count.

## 8. Local history database

Framework **`android.database.sqlite`** (`SQLiteOpenHelper`, API 1+, no dependency; Room is unavailable without Gradle). WAL on (`enableWriteAheadLogging`). One file `files/history.db`.

```sql
-- schema v1
CREATE TABLE event(
  id INTEGER PRIMARY KEY, profile TEXT NOT NULL, mode TEXT NOT NULL, session TEXT NOT NULL,
  type TEXT NOT NULL,            -- started|progress_final|completed|skipped|liked|disliked|bookmarked|watchlist_add|watchlist_remove|resumed|replayed
  ts INTEGER NOT NULL, provider TEXT NOT NULL, content_id TEXT NOT NULL, url TEXT,
  title TEXT, creator TEXT, category TEXT, duration_ms INTEGER, played_ms INTEGER,
  completion TEXT                -- opened|partial|mostly|completed
);
CREATE INDEX event_scope_ts ON event(profile, mode, ts);
CREATE INDEX event_scope_item ON event(profile, mode, provider, content_id);
CREATE TABLE feedback(           -- current explicit state, one row per item per scope
  profile TEXT, mode TEXT, provider TEXT, content_id TEXT, value INTEGER, ts INTEGER,
  PRIMARY KEY(profile, mode, provider, content_id));
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);   -- schema_version, last_prune
```

- **One row per playback session item**: `started` on first frame in full screen; a single `progress_final` with played_ms/completion written when the item ends/changes/app pauses (no per-second rows). Idempotency: (session, content_id, type) unique for started/progress_final.
- **Writes**: single-thread executor, batched in one transaction every 5 s or on pause; crash-safe via WAL.
- **Affinities** stay in the existing JSON (small) but become **rebuildable** from events (`rebuild(scope)`), so weighting bugs are recoverable.
- **Retention**: per scope 180 days or 20 000 events, pruned daily; title/creator fields cleared after 30 days for scraped/API metadata **[policy-driven; see §12]**.
- **Migrations**: `onUpgrade` with explicit versioned steps; unit-tested on a fixture DB.
- Bookmarks/watchlist keep `WatchlistStore` (already per profile); events mirror adds/removes.

## 9. Text export

Settings → Privacy → **Export history** writes to `getExternalFilesDir("exports")` (user-accessible over USB/adb, no permission needed on API 26+):
- `fullscreen_history.jsonl` (events, streamed from a cursor, one JSON object per line, human-readable fields: time ISO-8601, mode *name*, title, creator, completion)
- `likes_dislikes.jsonl`, `watchlist.json` (from WatchlistStore), `README.txt` (field glossary).
Export is on demand only (never rewritten per event). **Delete history** per mode / per profile / all (honours III.E.4.g spirit).

## 10. Performance targets [A until measured]

| Metric | Today | Target |
|---|---|---|
| Launcher PSS (home, preview playing) | ~198 MB [V] | ≤ 150 MB (stretch 120) |
| Dock janky frames | 12.7 % [V] | ≤ 5 % |
| Event write (batched txn) | — | < 5 ms on worker, 0 ms main thread |
| Queue replenish | — | < 8 ms main-thread time |
| Full-screen handover gap | 88 ms (preloaded) [V] | ≤ 300 ms preloaded, ≤ 2 s fallback |
| Export 10 000 events | — | < 3 s, < 5 MB RAM (streamed) |
| history.db size | — | < 5 MB / 20 000 events |

Investigate separately: decoder count (never > 2), WebView memory after swaps, GC churn in `ForYou.pick` (allocates lists per call), image LRU sizing.

## 11. Compliance findings & conflicts

| Feature (current) | Policy | Status |
|---|---|---|
| AdShield ad blocking | III.I.5 | **Violates** — kept by owner decision 2026-11-19 (personal use, risk accepted) |
| Hiding player chrome/branding via CSS | III.I.6 | **Violates** — same decision |
| Hidden 3.5 s warm-up playback | III.I.6 / III.I.9 (arguable) | Risk — same decision |
| Search-page / heat-map scraping, AreaFinder | III.E.6 / III.I.14 | **Violates** — same decision; API alternative = YouTube Data API `search.list` (100 quota units/call; 10 000/day default → ~100 searches/day) |
| Storing titles/view counts long-term | III.E.4.b/c | Mitigate: 30-day refresh/clear (§8) |
| Local activity records (user-generated) | — | Allowed; deletion on request (§9) |
| Downloading AV content | III.I.7 | **Not done; never do** |

**This program (§11) instructs not to implement ad blocking / hidden playback / scraping; the owner previously chose to keep them.** No change is made here — **owner decision required** (keep as-is, or plan a compliant path: API search with a key, visible player chrome, no AdShield).

## 12. Testing strategy

Android-free unit tests (existing harness `scripts/test.sh`) for: scoring table (§5), UCB-lite decay, MMR, completion tiers, early-skip session-only, dislike exclusion, scope isolation (two profiles with a same-named mode), avoid-genre filter, queue replenish, availability cache. Instrumented-on-TV checks: history.db write/prune/migrate on a fixture, crash mid-transaction (kill -9) then restart, 10 000-event export timing, PSS before/after, handover gap. Scenario scripts per §12 of the program (new mode, favourite artists, repeated likes, repeated dislikes, skips without dislike, removed video, offline, 2-hour session, Wife ↔ Just Me switching).

## 13. Implementation roadmap (each step needs approval; smallest first)

| # | Step | Risk | Size |
|---|---|---|---|
| R1 | Record FULL_SKIP/early-skip **session-only**; completion tiers; stop REWATCH-on-impression | low | S |
| R2 | **Dock stops learning** (approval) | behaviour change | S |
| R3 | SQLite history (`event`, `feedback`) + batched writer + prune + migrations + tests | medium | M |
| R4 | Like / Dislike in the full-screen button row (pill) + exclusion + scoring table | low | S–M |
| R5 | UCB-lite exploration + MMR top-5 queue + replenish | low | S |
| R6 | Availability check (oEmbed) + unavailable cache | low | S |
| R7 | Export + Delete in Settings → Privacy | low | S |
| R8 | Affinity rebuild from events; metadata 30-day refresh | medium | M |
| R9 | Performance pass (PSS, jank) with measurements | — | M |

## 14. Risks and limitations

- Scraped discovery can break without notice; the API alternative needs a key and quota.
- oEmbed availability semantics on the TV are unverified **[A]**.
- With one or two viewers per mode, any personalisation needs weeks of full-screen use; priors from mode tastes carry the early experience.
- Excluding dock learning reduces signal volume; explicit likes must be one press to compensate.
- SQLite adds ~1–3 MB RAM for the connection/page cache **[A]**.

## 15. Verified vs assumed — summary
Verified: §1 tables, signal list, storage layout, 150/20/30-min cadence, scope isolation, 88 ms handover, PSS 198 MB, jank 12.7 %. Documented: §2.1, §2.2. Literature: §2.3. Assumed (to measure): oEmbed codes, SQLite RAM, export timing, PSS/jank targets.

## 16. Codex independent review (2026-11-19 17:09) and resolutions

Codex reviewed the code *after* R1/R2 had been applied (so its "already zero" notes describe the new code, not an audit error).

| # | Codex finding | Resolution |
|---|---|---|
| 1 | Max-position tracking inflates completion (seeks, dock→full-screen start offset); `settleFull(true)` runs on playback start, not on a Next press | **Accepted.** Track **actual played ms** (sum of forward deltas < 3 s), the start offset, and an explicit **end reason** (`ended`/`next`/`exit`/`error`). Early skip only when reason = `next`. |
| 2 | UCB-lite unjustified (bonus 0 at N=0; grows for unseen keys from unrelated events) | **Accepted — dropped.** Keep current popularity-weighted exploration as baseline; revisit only with measured shortfall. |
| 3 | MMR needs measurement vs existing channel/genre rules | **Accepted — deferred.** |
| 4 | Scoring table overlaps; vote replacement; two-dislike channel block too broad | **Accepted.** Tiers by played fraction: <10 % opened · 10–50 % partial · 50–90 % mostly · ≥90 % or `ended` completed; early skip = reason `next` and played < 15 s (overrides tiers). A new vote **replaces** the previous one (undo = press again). Channel-level block dropped; dislike affects keys + excludes the item only. |
| 5 | Schema: uniqueness absent; `(session,content_id,type)` collapses replays | **Accepted.** `playback(id TEXT PRIMARY KEY` = attempt UUID`, …, start/final columns)`; `feedback` keys `NOT NULL`, `value IN (-1,1)`; default DB dir; helper versioning. |
| 6 | "Crash-safe via WAL" overstated; buffered events can be lost | **Accepted.** Acceptable loss = ≤ 1 in-progress playback row. Explicit feedback committed immediately in one transaction with its event. |
| 7 | Retention/rebuild underspecified | **Accepted.** Limits apply together (180 d AND 20 000 rows per scope); explicit votes are kept until changed or deleted; "Delete history" also resets that scope's affinities, rotation and finder caches. Rebuild deferred (needs channel/genre keys stored → added to the row). |
| 8 | oEmbed not a hard gate; bridge error is generic | **Accepted.** No pre-play probe. Bridge to report IFrame codes (100/101/150/153); unavailable items marked per code (100/101/150 → 30 days; others → retry later). |
| 9 | Compliance table incomplete | **Accepted.** Add: Required Minimum Functionality (hidden/simultaneous autoplay), III.E.1.a (AV caching — not done), III.E.4.d (non-authorized data retention), III.E.4.h (views in ranking). Owner decision on §11 still stands/pending. |
| 10 | Roadmap scope | **Accepted.** Next: reliable playback outcomes → one event store → explicit feedback. No second ranking stack, no adaptive queue sizing, no oEmbed stage. |
| 11 | Resource baselines unverified by Codex | Needs measurement (planned in R9 with p50/p95 handover, PSS incl. WebView renderers). |

### Revised next steps
- **R1b** played-time + end-reason tracking (fixes #1, #4).
- **R3** SQLite `playback` + `feedback` store per #5–7.
- **R4** 👍/👎 in the full-screen button row; vote replace/undo; dislike excludes item in that mode.
- R5–R9 as before minus UCB-lite/MMR/oEmbed.

## 17. Follow-on research (2026-11-19)
- Pill UX, state model and timing: `haven-pill-ux.md`.
- Related / personal / exploratory discovery, explanations, music classification, cross-platform rules: `haven-hybrid-discovery.md`.
- Measurements and protocol: `haven-performance-validation.md`.
- [Time-of-day and visit moods](#time-of-day-and-visit-moods)

### Time-of-day and visit moods

- Park, Thom, Mennicken, Cramer and Macy found that listeners tended to choose lower-energy music late at night and early in the morning, with more energetic listening later in the day and on weekend nights. Haven uses these patterns as a music-genre prior. [Nature Human Behaviour 3, 230–236 (2019)](https://doi.org/10.1038/s41562-018-0508-z)
- Golder and Macy found that positive affect tended to peak in the morning, decline in the afternoon, and recover in the evening. The study measured mood in social media posts. [Science 333, 1878–1881 (2011)](https://doi.org/10.1126/science.1202775)
- **Assumption.** Daytime gets a boost for comedy, reality, family and animation, evening for drama and romance, and night for horror, thrillers and mystery. Short, light options get a boost while a visit winds down. The rule also nudges practical interests toward morning, food and fashion toward evening, and gaming and cars toward afternoon and night. These are product choices that each mode's learned preferences can outweigh.

Clock phases start at 06:00, 11:00, 17:00, 21:00 and 02:00. Friday and Saturday nights keep the weekend music boost until 02:00. Visitor modes use the last switch-on time that day or a six-hour estimate. The first quarter is lighter, the middle is more social, the final hour takes priority for wind-down, and the prior is neutral after departure. Mood weights range from 0.6 to 1.5, affect ordering only, and work alongside Liked Genres, learning, and hard dislike and avoid rules. Just Me has a neutral mood prior.
