# Haven hybrid discovery — related, personal and exploratory recommendations with honest explanations

Status: design for review (2026-11-19). Builds on `haven-recommendation-engine.md` (ForYou, history, votes) and tasks BC/BD/BE (metadata ladder, moods/visits, consensus). Legend as in the other docs.

## 1. What already exists [V]
ForYou: affinity per channel/genre/kind/provider (14-day half-life, 30-min session boosts), full-screen-only learning (tiers .5/2/3, early skip session-only), votes (+5/−6, exclusion), Liked-Genre prior, popularity, freshness, popularity-weighted exploration (~20 %), variety rule (channel/genre over last 7), repeat penalties, per-mode isolation. Candidates come from per-app pools (≤150), mode catalogue channels, area finder, music refresh (BD). **Missing:** item-to-item relations ("because you liked X"), music-specific item types, a tunable discovery mix, explanation evidence.

## 2. Research [L]
- **YouTube** — Covington, Adams & Sargin, *Deep Neural Networks for YouTube Recommendations*, RecSys 2016: two stages, *candidate generation* (broad, history-based) then *ranking* (rich features, expected watch time). Zhao et al., *Recommending What Video to Watch Next: A Multitask Ranking System*, RecSys 2019: "watch next" candidates come from related-item signals; ranking balances engagement and satisfaction (likes/dislikes), and corrects position bias. **Takeaway:** keep retrieval broad but *labelled by source*, rank with explicit satisfaction signals; Haven already ranks on completion + votes.
- **Spotify** — McInerney et al., *Explore, Exploit, and Explain: Personalizing Explainable Recommendations with Bandits*, RecSys 2018 (Spotify Home): recommendations carry an *explanation* ("Because you listened to…"); a bandit learns which explanation/recommendation pairs work per user and keeps controlled exploration. Familiarity vs discovery balance is learned, not fixed.
- **Not claimed:** any knowledge of YouTube's or Spotify's current production systems.

## 3. Design: three candidate strategies, one ranker
| Strategy | Candidates (all from existing pools/sources) | Evidence required |
|---|---|---|
| **Related** | items sharing ≥ 2 strong attributes with a positively rated item (👍, completed, bookmarked): same franchise/collection id, same creator/director, ≥ 2 shared top-5 cast, or (same genre set ≥ 2 AND era ± 5 y AND same kind). Music: same artist, featured artist, or verified related artist (MusicBrainz relations / channel's featured channels) | metadata from BE consensus with ids (TMDB/IMDb/TVmaze/MusicBrainz); **never** title-word overlap |
| **Personal** | mode tastes (interests, artists, music genres, liked genres) + high-affinity channels | the mode's own settings/history |
| **Explore** | channels/genres adjacent to the mode's (co-occur in the mode's own completed history or catalogue card neighbours), new releases from verified channels | adjacency counts ≥ 2 |
Each candidate keeps `{strategy, reasonType, relatedId, relatedTitle, evidence}`.

**Mix (tunable, not hard-coded):** a 3-arm **Beta-Bernoulli Thompson sampler per (profile, mode)** chooses which strategy fills the next queue slot; reward = completed or 👍 (1) vs early skip or 👎 (0). Priors α=β=1, exponential forgetting 30 days; floor 10 % per arm so nothing starves. State = 6 numbers per mode. *Justification:* McInerney 2018 used bandits for exactly this choice; unlike the rejected per-key UCB (Codex review #2) it has 3 arms with direct rewards. **[A: measure]** completion-rate and 👍-rate per strategy after 2 weeks.

**Ranking:** existing ForYou score + `0.8·similarity(related)` + source/metadata confidence (0–0.5) + BD mood multiplier; availability and 👎 exclusions unchanged.

## 4. Music specifics
Classify every music video from title/channel: `official_video | official_audio (Topic) | live | remix | cover | interview | fan/lyric` (pure rules; e.g. "(Official Video)", "Live at", "Remix", "Cover", "Interview", Topic/VEVO channels). Recommend official video/audio/live by default; remixes only if the artist is the remixer or the mode liked remixes; never fan/lyric re-uploads. Artist rotation: ≤ 2 consecutive by the same artist; ≥ 1 in 5 from a related or new artist (Explore arm).

## 5. Cross-platform rules
Separate four facts per item: (1) **preview source** (YouTube channel / Plex), (2) **associated title** (TMDB/IMDb/TVmaze id via BE), (3) **verified availability** (TMDB watch-providers ZA or JustWatch only; otherwise unknown), (4) **openable** (verified deep link or package launch). A related title found via another app's feed may appear on any tile, but the tile label/pill says only what is verified ("Trailer · Warner Bros." — never "On Netflix" without (3)).

## 6. Explanations in the pill
Templates (evidence-backed only): "Because you liked *X*" (related to a 👍 item) · "Like *X* you finished" (completed) · "More from *creator*" (channel affinity ≥ threshold) · "From your favourite artists" · "Similar to your saved films" (bookmark relation) · "Something new for you" (Explore arm). Shown as the **EXPLANATION** state (lowest priority, pill-ux §3): after the title phase, 4 s, at most **1 in 4 items**, never within 30 s of a key press, never during scrub/Up Next/feedback; text ≤ 34 chars, ellipsized title. No reason → title only.

## 7. History
Add to the existing `playback` row (schema v2 migration): `strategy`, `reason_type`, `related_id`, `related_title`. No new table; JSONL export gains the four fields. Bounded by existing retention.

## 8. Tasks (Stage 3, Codex) and tests
D1 candidate tagging + related finder (needs BE ids) · D2 Thompson strategy mix (pure, tested) · D3 music type classifier + artist rotation · D4 explanation selection + pill EXPLANATION state · D5 history v2 + export. Tests: related requires evidence (no word-overlap matches; "Dune" 1984 vs 2021), arm floors, isolation between modes, explanation never shown without evidence, classifier table (40 titles).

## 9. Limitations
Related quality depends on BE metadata coverage; MusicBrainz relations are sparse for some SA artists; bandit needs weeks of full-screen use per mode to separate arms.

## 10. Codex review (2026-11-19) — resolutions (override §3–§7 where they conflict)
- **Mix:** ship a **fixed slot rotation** Personal → Related → Personal → Explore (skip empty slots, dedupe across strategies), keep the current ranker; log requested/served strategy, fallback, duration, outcome. Thompson sampling deferred until logs show a measurable gap. (Spotify's BaRT used contextual ε-greedy, not per-mode Thompson — §2 corrected.) Mood weighting already exists in the ranker; BD's multiplier is that one, not an additional one.
- **"Full-screen-only learning"** is precise only for dock impressions/watches/skips (weight 0); `OPEN`, `FULLSCREEN`, `REWATCH` also carry weight.
- **Related evidence:** one verified strong relation (same collection/franchise id, credited creator/director, credited/featured artist) supports a specific explanation; genre/era/kind are weak and never produce an explanation. Featured channels = discovery hint only. "You finished X" for completion, "You liked X" for a current 👍.
- **History:** needs **schema v3** (v2 added `tile_label`); also fix the retention gap — prune must visit every scope, not only scopes with a row older than 180 days.
- **Music:** start with `performance | other | unknown`, artist identity tracked separately by canonical id; measure classifier precision/misses on uploads vs search separately.
