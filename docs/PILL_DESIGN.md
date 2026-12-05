# Home launcher pill

The pill should make useful information easy to absorb while the preview plays. Its sequence is predictable for each kind of item. Time and weather are the resting state.

## Principles

- Give each piece of information room to read. Start informational steps at least four seconds apart. The 3.3-second arrival, three-second runtime and its return to the clock, loading changes, alerts, and the final fade have their own timing.
- Label the circle value in the adjoining text. Use Runtime, Critics for Rotten Tomatoes, IMDb for an IMDb score, and Rating for a TMDB or TVmaze score. Pair a cast portrait with AS and the character or ACTOR and the name. Pair a channel portrait with the channel name. Write view counts with the word “views”.
- Skip unavailable details. Movies and TV shows get ratings, cast, production credits, and release or airing years. Creator videos get the channel, collaborators, and views. Clips and live items get their kind and channel.
- Keep the order within each kind. When an entry is absent, move the next entry up. Drop an entry that cannot fit in full.
- Let alerts take over through the existing Island priority rules. The preview clock keeps running under the alert, so dismissal reveals the current step and skips expired ones. Buffering holds the preview clock.

## Arrival and loading

At focus settle, show the profile circle with time and weather for 3.3 seconds. During loading below 50%, show ❚❚ and the item kind. At 50%, replace pause with the film, TV, or video icon and show the genre or category. When the ETA reaches three seconds, trace the rounded ▶ outline over 420 ms and fill it over 180 ms. Replace play with the kind icon about 600 ms after the video reveals. If the video reveals before the ETA cue or during arrival, start the play cue at reveal.

Keep preview labels visible for at least 900 ms. Circle changes can happen while a label finishes its hold. Use the kind when no genre or category is available. Clips and live items pair the kind with the channel where available. Reduced Motion uses fades for icon changes. A failed load uses the animated dots and orange treatment, with static dots in Reduced Motion.

The preview ring appears after 800 ms of loading. Native previews use MediaPlayer buffering updates and elapsed load time. YouTube embeds use their player samples and elapsed load time on every tile. The ring completes at reveal. Mid-play stalls retain their 400 ms threshold.

The pill expands over about 340 ms with a small overshoot and collapses over about 250 ms with critical damping.

## Movies and TV

| Start on the video clock | Circle | Text |
| --- | --- | --- |
| Reveal | ▶ for 600 ms, then film or TV icon | Genre |
| 4 s | Runtime value for 3 s | Runtime |
| 7 s | Profile | Time · weather |
| 10 s | 🍅 percentage for 6.5 s | Critics |
| 16.5 s | ★ score for 6.5 s | IMDb or Rating |
| 23 s | Actor portrait | AS character for 7.5 s, then ACTOR name for 7.3 s. Up to two actors. |
| After the actors | Director portrait or initial | DIRECTOR and name for 7.5 s |
| Next | Producer or creator portrait or initial | PRODUCER or CREATED BY and name for 7.5 s |
| Next | Start year | Released 2025, Since 2008, or 2008–2014 for 5 s |
| After the opening sequence | Profile | Time · weather |
| End − 30 s | 🍅 then ★ for 6.5 s each | Critics, then IMDb or Rating |
| End − 2.5 s | Profile, with the video fading to the still | Time · weather |

In fullscreen, show the title for the first five seconds, then begin the genre-led sequence. If the character is unavailable, show the actor name for 7.3 seconds. Previews under 75 seconds show genre, runtime, ratings, one actor, and the director in that order as space permits. For longer previews, the closing ratings take priority over any opening entry that would overlap them.

## YouTube creator videos

At reveal, show ▶ for 600 ms and then the video icon, with the category alongside. At 6 seconds, show the channel portrait and name for 7.5 seconds. Follow with up to two collaborators for 7.5 seconds each, then a compact view count such as “1.2M views” for 5 seconds. Rest on time and weather. Repeat the channel for 7.5 seconds starting 30 seconds before the end if it fits. Short creator previews skip the repeat. Clips and live items show their kind and channel during loading and at reveal, then rest.

The player fades to the still 2.5 seconds before the natural end. For a capped preview, the cap is the end for the closing block and the player fades at the cap. The timeline starts at reveal and uses player position for all playback phases.
