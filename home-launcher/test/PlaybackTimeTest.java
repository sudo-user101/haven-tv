package com.homeswitch.launcher;

public final class PlaybackTimeTest {
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    public static void main(String[] args) {
        checkNativeAudio();

        equal(4L, PlaybackTime.elapsed(4_999, 10_000));
        equal(6L, PlaybackTime.remaining(4_999, 10_000));
        equal(5L, PlaybackTime.remaining(5_000, 10_000));
        equal(0L, PlaybackTime.remaining(10_400, 10_000));
        equal(10L, PlaybackTime.elapsed(10_400, 10_000));
        equal(10L, PlaybackTime.remaining(-100, 10_000));
        equal(1L, PlaybackTime.remaining(10_000, 10_001));
        equal("59:59", PlaybackTime.clockLength(3_599_999));
        equal("1:00:00", PlaybackTime.clockLength(3_600_000));
        equal("2:03:04", PlaybackTime.clockLength(7_384_000));
    }
    private static void checkNativeAudio() {
        if (!FullPlayback.nativeAudioReady(true, false, true)
                || FullPlayback.nativeAudioReady(false, false, true)
                || FullPlayback.nativeAudioReady(true, true, true)
                || FullPlayback.nativeAudioReady(true, false, false)
                || !FullPlayback.retryNativeAudio(0) || FullPlayback.retryNativeAudio(1))
            throw new AssertionError("Native silence recovery requires playing video and retries volume once");
    }

}
