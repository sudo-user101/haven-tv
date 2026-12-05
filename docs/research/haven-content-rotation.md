# Haven content rotation — repetition audit and design

Status: **Stage 1 audit complete; design awaiting approval** (2026-11-19). [V] = verified in code.

## 1. Root causes of repetition [V]
1. **Full-screen trailers use list adjacency, not ranking.** `HomeActivity` full-screen Up Next (≈ lines 5760–5790): when the item is neither a creator video nor ranked music, `next = adjacent` = the next pool entry after the current index. No history, no ranking, no session memory → Next walks a fixed order and restarts on re-entry: *a short playlist*.
2. **Full-screen exposure isn't penalised.** `ForYou.pick` repeat penalty uses `seen.impressed` (dock impressions, 2 h) only (`ForYou.java:320, 339`); full-screen plays set `seen.played` but carry no cooldown.
3. **Skips aren't remembered for selection.** FULL_SKIP is session-affinity only; the skipped *item* stays eligible immediately. Only completion (`watched` < 7 d) excludes.
4. **Constraint relaxation re-admits seen items.** `pickNextVideo` falls back to `diverse=false`, then `newOnly=false` when nothing passes.
5. **No session memory in full screen.** `recentShown` (≤ 30, ≤ n/2) exists only for dock `pickNext`.
6. **No parent grouping.** Several trailers/teasers of one title are independent ids (`feedId` = `youtube:<id>`), so the same film can recur back-to-back.
7. **One structure for everything.** The ≤ 150-link per-app pool is also the only catalogue; dock DailyRotation uses 40/day; there is no larger on-disk catalogue to draw unseen items from.
Not causes: canonical id for YouTube is already `youtube:<id>` (dedupe by video id works); dislike exclusion works per mode.

## 2. Research (selection method) [L]
- Exposure/cooldown penalties and *diversity-aware re-ranking* (MMR, Carbonell & Goldstein 1998) are the standard tools; Codex's earlier review: measure MMR vs existing rules before adding it.
- **Weighted random sampling over the top-k** (softmax/temperature) gives variety without losing relevance; seeded in tests.
- *Shuffle-bag* gives no-repeat-until-exhausted cycles cheaply; Haven's session set + cooldowns achieve the same with relevance.

## 3. Proposed design (minimal; reuses ForYou, HistoryDb, pools)
**Three structures:** (a) **catalogue** — new SQLite table in `history.db` (schema v3): `catalogue(provider, content_id, url, title, creator, kind, genre, parent_id, published, first_seen, last_verified, availability, confidence, source, PK(provider, content_id))`, indexed by `parent_id`; target ≤ 20 000 rows (~4–6 MB, [A] measure); pools refill from it; (b) **candidate pool** — the existing ≤ 150 per app, now refreshed from catalogue + network; (c) **queue** — the existing single prepared next (unchanged handover).
**Exposure** — extend `ForYou.Seen` (per scope, already persisted and isolated): `fullShown`, `lastFull`, `skips`, `completes`, plus a per-scope `parentLast` map. Updated only from full-screen events (FULL_PLAYING, settle tiers, FULL_SKIP) — idempotent per attempt id. Dock unchanged (impressions only).
**One selection path for all full-screen items** (trailers, creators, music): `dedupe → availability → mode filters/👎 → exposure → score (existing ForYou + mood) → parent/creator diversity → weighted random over top-8 (temperature 0.7) → queue`.
**Cooldowns (automatic picks only; explicit replay always allowed):**
| Exposure | Rule |
|---|---|
| Shown in full screen this session | excluded |
| Full-screen shown < 48 h | −3 |
| Completed < 30 d | excluded |
| Skipped (≥ 1) | −1.5 per skip, decays over 7 d; ≥ 3 skips → excluded 14 d |
| Same parent title shown < 24 h | −2.5; never consecutive |
| Same creator/artist | ≤ 2 in a row (existing variety rule) |
**Exhaustion ladder:** unseen cached in pool → unseen in catalogue (same app/mode) → adjacent genres/creators (mode interests) → other verified sources → async refill (coalesced, ≤ 1 in flight, backoff) → relax soft cooldowns (48 h, skips) — never "this session" or 👎 → if still empty: show "You're all caught up" in the pill and replay the best-rated, longest-unseen item.
**Rapid Next:** 3 Nexts within 20 s → temperature 1.0 and prefer a different genre/creator for the next 3 picks; triggers one coalesced refill if unseen eligible < 10. Skip semantics unchanged (session-only).
**Discovery scheduler:** reuse existing refreshes (Feeds 30 min, music BD every 2 advances, area finder 10 min); add catalogue writes on every discovery and one refill trigger (pool unseen < 10 or mode switch); no per-Next network.
**Music:** recording identity = normalised artist + title (strip "(Official Video)", "Live", "Remix" kept as distinct type); parent = recording; artist ≤ 2 in a row (coordinate with BD music refresh, no second scheduler).
**Pill:** "New from <artist>" only when `published` < 14 d; "New to you" is never labelled "New".

## 4. Metrics & tests
Seeded simulations: duplicate rate over 20/50/100 Nexts for pool sizes 8/40/150 (report pool size with every number), same-parent back-to-back count, artist runs, exhaustion ladder order, restart persistence. TV: 50 Nexts per mode, log unique/total; DB latency; PSS before/after.

## 5. Implementation stages (each a small Codex brief, Claude review + TV test)
S3 exposure fields + idempotent updates · S4 unified full-screen selection with cooldowns (fixes causes 1–5) · S5 weighted top-k + rapid-Next · S6 catalogue table v3 + refill ladder · S7 parent/recording grouping (trailers, music) · S8 pill wording (new vs new-to-you) · S9–10 measurement + long session.
