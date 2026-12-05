package com.homeswitch.ui;

import java.text.BreakIterator;
import java.util.Arrays;
import java.util.Locale;

public final class MorphDiff {
    public static int heldWidth(int incoming, int outgoing) {
        return Math.max(incoming, outgoing);
    }

    public final int prefix, suffix, direction;

    public MorphDiff(String oldText, String newText) {
        this(oldText, boundaries(oldText), newText, boundaries(newText));
    }

    public MorphDiff(String oldText, int[] before, String newText, int[] after) {
        int length = Math.min(before.length, after.length) - 1;
        int start = 0, end = 0;
        while (start < length && same(oldText, before, start, newText, after, start)) start++;
        while (end < length - start && same(oldText, before, before.length - end - 2,
                newText, after, after.length - end - 2)) end++;
        prefix = start;
        suffix = end;
        direction = digitDirection(oldText.codePoints().toArray(), newText.codePoints().toArray());
    }

    public static int[] boundaries(String text) {
        BreakIterator chars = BreakIterator.getCharacterInstance(Locale.ROOT);
        chars.setText(text);
        int[] offsets = new int[text.length() + 1];
        int count = 0;
        for (int offset = chars.first(); offset != BreakIterator.DONE; offset = chars.next())
            offsets[count++] = offset;
        return Arrays.copyOf(offsets, count);
    }

    private static boolean same(String oldText, int[] before, int a, String newText, int[] after, int b) {
        int length = before[a + 1] - before[a];
        return length == after[b + 1] - after[b] && oldText.regionMatches(before[a], newText, after[b], length);
    }

    private static int digitDirection(int[] before, int[] after) {
        int direction = 0;
        int a = 0, b = 0;
        while (a < before.length && b < after.length) {
            if (Character.isDigit(before[a]) && Character.isDigit(after[b])) {
                int aEnd = a, bEnd = b;
                while (aEnd < before.length && Character.isDigit(before[aEnd])) aEnd++;
                while (bEnd < after.length && Character.isDigit(after[bEnd])) bEnd++;
                int aStart = a, bStart = b;
                while (aStart < aEnd && Character.digit(before[aStart], 10) == 0) aStart++;
                while (bStart < bEnd && Character.digit(after[bStart], 10) == 0) bStart++;
                int difference = Integer.compare(bEnd - bStart, aEnd - aStart);
                while (difference == 0 && aStart < aEnd && bStart < bEnd) {
                    difference = Integer.compare(Character.digit(after[bStart++], 10),
                            Character.digit(before[aStart++], 10));
                }
                boolean negative = a > 0 && (before[a - 1] == '-' || before[a - 1] == '−')
                        && (a == 1 || Character.isWhitespace(before[a - 2]));
                if (direction == 0) direction = negative ? -difference : difference;
                a = aEnd;
                b = bEnd;
            } else if (before[a++] != after[b++]) {
                return 0;
            }
        }
        return a == before.length && b == after.length ? direction : 0;
    }
}
