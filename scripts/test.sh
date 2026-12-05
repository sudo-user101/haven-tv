#!/bin/zsh
# Runs every off-device test with the JDK (17+). No Android SDK, emulator or TV needed.
# Usage: ./scripts/test.sh
set -euo pipefail
cd "${0:A:h}/.."
if [[ -z "${JAVA_HOME:-}" ]]; then
  for j in "$HOME/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home" "$(/usr/libexec/java_home 2>/dev/null || true)"; do
    [[ -n "$j" && -x "$j/bin/javac" ]] && { export JAVA_HOME=$j; break; }
  done
fi
[[ -n "${JAVA_HOME:-}" ]] && export PATH="$JAVA_HOME/bin:$PATH"
OUT=$(mktemp -d "${TMPDIR:-/tmp}/bedroom-tv-tests.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

AP=airplay-receiver/src/com/homeswitch/airplay
HL=home-launcher/src/com/homeswitch/launcher
MOTION=shared/src/com/homeswitch/motion
UI=shared/src/com/homeswitch/ui
# Only Android-free classes are compiled here.
javac -nowarn -d "$OUT" \
  $AP/Curve25519.java $AP/BPlist.java $AP/Pairing.java $AP/PinPairing.java $AP/Rtsp.java \
  $AP/CodeGuard.java $AP/NetPolicy.java airplay-receiver/test/*.java \
  apex/src/com/homeswitch/apex/KillCandidates.java apex/src/com/homeswitch/apex/PerformancePolicy.java \
  apex/src/com/homeswitch/apex/AirPlayPolicy.java apex/src/com/homeswitch/apex/PerformanceStats.java apex/test/*.java \
  shared/src/com/homeswitch/apps/AppsPress.java home-switch/test/AppsPressTest.java \
  $MOTION/Spring.java $MOTION/KeyMomentum.java \
  shared/src/com/homeswitch/reliability/CrashLog.java \
  $HL/LaunchOrder.java $HL/MetadataBudget.java $HL/PlaybackErrors.java $HL/FeedFields.java \
  $HL/MetadataMerge.java $HL/MetadataConsensus.java $HL/ModeVideoPolicy.java $HL/SongMatch.java $HL/SongVideo.java $HL/SongDetails.java $HL/SongDetailsSources.java $HL/LookupTitle.java $HL/PlaybackTime.java $HL/FullNextTiming.java $HL/HomeReturn.java $HL/IdleTimer.java $HL/Honeycomb.java $HL/Backoff.java $HL/JsonValue.java $HL/ChannelSearch.java $UI/GlassContrast.java $HL/Island.java $HL/ForYou.java $HL/FeedbackCards.java $HL/Discovery.java $HL/DiscoveryRanking.java $HL/DiscoverySchema.java \
  $HL/PlaybackInput.java $HL/PlaybackBackStack.java $HL/YouTubeTileRules.java $HL/DayPart.java $HL/OwnerMusic.java $HL/MusicSequence.java $HL/MusicVariety.java $HL/MusicGenre.java $HL/MusicRadio.java $HL/VibeSeed.java $HL/MusicVibe.java $HL/MusicVibeSource.java $HL/MusicListening.java $HL/ListeningSchema.java $HL/SharedLikes.java $HL/MusicTaste.java $HL/MusicDiscovery.java $HL/MixRules.java $HL/MixTracklist.java $HL/MixYouTube.java $HL/MixSchema.java $HL/ViewingModes.java $HL/MusicRules.java $HL/ModeTastes.java $HL/AreaFinder.java $HL/PlayerButtonFocus.java $HL/FullPlayback.java $HL/FullRotation.java $HL/TrailerParent.java $HL/RotationLadder.java $HL/CatalogueSchema.java $HL/RefillGate.java $HL/HistoryRetention.java $HL/HistoryScope.java $HL/HistoryExport.java $HL/FullNextPlan.java $HL/CreditMetadata.java $HL/Watchlist.java $HL/WatchlistSources.java \
  $UI/MorphDiff.java $HL/IslandInfoRules.java $HL/SmartHome.java $HL/Mjpeg.java $HL/PreviewProgress.java $HL/PreviewEta.java $HL/YouTubeHighlights.java $HL/StillVisibility.java $HL/PillTimeline.java $HL/TrailerPillCycle.java $HL/RatingValues.java $HL/SwipeSettle.java $HL/DailyRotation.java $HL/SongReserve.java $UI/PillSlotState.java $UI/PillMetrics.java home-launcher/test/*.java

rc=0
for t in com.homeswitch.apex.AirPlayPolicyTest com.homeswitch.apex.KillCandidatesTest com.homeswitch.apex.PerformancePolicyTest com.homeswitch.apps.AppsPressTest com.homeswitch.airplay.CryptoTest com.homeswitch.airplay.PairingTest \
         com.homeswitch.airplay.ParserTest com.homeswitch.airplay.PinPairingTest \
         com.homeswitch.airplay.CodeGuardTest com.homeswitch.airplay.NetPolicyTest com.homeswitch.launcher.FeedRulesTest \
         com.homeswitch.launcher.GlassContrastTest com.homeswitch.launcher.IslandTest \
         com.homeswitch.launcher.ForYouTest com.homeswitch.launcher.DiscoveryTest com.homeswitch.launcher.IslandInfoTest \
         com.homeswitch.launcher.SmartHomeTest com.homeswitch.launcher.MjpegTest com.homeswitch.launcher.PreviewSyncTest \
         com.homeswitch.launcher.ChannelSearchTest com.homeswitch.launcher.FluidMotionTest \
         com.homeswitch.launcher.SwipeSettleTest com.homeswitch.launcher.HoneycombTest \
         com.homeswitch.launcher.PillSlotStateTest com.homeswitch.launcher.HomeReturnTest com.homeswitch.launcher.RatingsTest com.homeswitch.launcher.PillTimelineTest com.homeswitch.launcher.TrailerPillCycleTest com.homeswitch.launcher.YouTubeHighlightsTest com.homeswitch.launcher.DailyRotationTest \
         com.homeswitch.launcher.ReliabilityTest com.homeswitch.launcher.IdleTimerTest com.homeswitch.launcher.PlaybackTimeTest com.homeswitch.launcher.FullNextTimingTest com.homeswitch.launcher.LookupTitleTest \
         com.homeswitch.launcher.PlayerButtonFocusTest com.homeswitch.launcher.PlaybackInputTest com.homeswitch.launcher.YouTubeTileTest com.homeswitch.launcher.CreditMetadataTest \
         com.homeswitch.launcher.ViewingModesTest com.homeswitch.launcher.PillMetricsTest com.homeswitch.launcher.WatchlistTest com.homeswitch.launcher.ModeTastesTest com.homeswitch.launcher.SharedLikesTest com.homeswitch.launcher.AreaFinderTest \
         com.homeswitch.launcher.HistoryFeedbackTest com.homeswitch.launcher.FeedbackCardsTest com.homeswitch.launcher.HistoryPrivacyQueueTest com.homeswitch.launcher.FullRotationTest com.homeswitch.launcher.CatalogueRotationTest com.homeswitch.launcher.MusicRulesTest \
         com.homeswitch.launcher.DayPartTest com.homeswitch.launcher.MusicVibeTest com.homeswitch.launcher.MusicDiscoveryTest com.homeswitch.launcher.MixDiscoveryTest com.homeswitch.launcher.MusicSequenceTest com.homeswitch.launcher.MusicVarietyTest com.homeswitch.launcher.MusicGenreTest com.homeswitch.launcher.MusicFlowTest com.homeswitch.launcher.MusicRadioTest com.homeswitch.launcher.MusicBalanceTest \
         com.homeswitch.launcher.ModeVideoPolicyTest com.homeswitch.launcher.MetadataMergeTest com.homeswitch.launcher.MetadataConsensusTest com.homeswitch.launcher.SongMatchTest com.homeswitch.launcher.SongDetailsTest com.homeswitch.launcher.SongReserveTest; do
  echo "== $t"
  java -cp "$OUT" "$t" || rc=1
done
echo "== history v3 to v5 fixture migration and retention"
python3 scripts/tests/mix-schema-test.py "$OUT" || rc=1
echo "== history v5 to v6 catalogue migration and restart"
python3 scripts/tests/catalogue-schema-test.py "$OUT" || rc=1
echo "== history v6 to v8 listening migration and index"
python3 scripts/tests/listening-schema-test.py "$OUT" || rc=1
echo "== Android-safe regex literals (ICU rejects bare { and })"
python3 tools/check_android_regex.py || rc=1
echo "== scripts/undo.sh and install.sh (simulated TV)"
zsh scripts/tests/undo-test.sh || rc=1
if (( rc == 0 )); then echo "All test suites passed."; else echo "SOME TESTS FAILED"; fi
exit $rc
