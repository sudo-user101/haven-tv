package com.homeswitch.launcher;

public final class HoneycombTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        Honeycomb single = new Honeycomb(1, 960, 540);
        check(single.x(0) == 0 && single.y(0) == single.centerY, "single circle and label are centred");
        Honeycomb grid = new Honeycomb(13, 1920 / 2f, 1080 / 2f);
        check(grid.rows == 3 && grid.columns == 5 && grid.start(2) == 9, "five/four row layout");
        check(grid.x(0) == -2 * grid.pitch && grid.x(4) == 2 * grid.pitch, "centred extents");
        check(Math.abs(grid.x(5) - grid.x(0) - grid.pitch / 2) < .001f, "offset rows");
        check(grid.y(0) < grid.centerY && grid.y(5) == grid.centerY && grid.y(9) > grid.centerY,
                "centred rows");
        check(grid.next(0, 0, 1) == 5 && grid.next(8, 0, 1) == 12, "nearest adjacent circle");
        check(grid.next(4, 1, 0) == 4 && grid.next(5, -1, 0) == 5, "no horizontal wrap");
        check(grid.next(4, 0, -1) == 4 && grid.next(12, 0, 1) == 12, "no vertical wrap");
        check(new Honeycomb(0, 960, 540).rows == 0, "empty catalog");

        for (int width : new int[]{320, 480, 720, 960, 1280, 1920}) {
            for (int height : new int[]{240, 540, 1080}) {
                for (int count : new int[]{1, 7, 13, 17, 23, 50}) {
                    checkLayout(new Honeycomb(count, width, height), width, height);
                }
            }
        }
    }

    private static void checkLayout(Honeycomb grid, int width, int height) {
        check(grid.diameter <= width / (grid.columns * 1.45f)
                && grid.diameter <= height / (grid.rows * 1.7f), "diameter fits available bounds");
        // Fast moves can leave two adjacent icons near their focused size at once.
        float radius = grid.diameter * Honeycomb.FOCUS_SCALE / 2;
        float halfWidth = Math.max(radius, grid.labelWidth / 2);
        for (int i = 0; i < grid.count; i++) {
            check(Math.abs(grid.x(i)) + halfWidth <= width / 2f, "horizontal bounds");
            check(grid.y(i) - radius >= -height / 2f
                    && grid.y(i) + radius + grid.labelGap + grid.labelHeight <= height / 2f, "vertical bounds");
            for (int j = i + 1; j < grid.count; j++) {
                check(Math.abs(grid.x(i) - grid.x(j)) >= 2 * halfWidth
                        || grid.y(j) - grid.y(i) >= 2 * radius + grid.labelGap + grid.labelHeight,
                        "focused circles and labels do not intersect");
            }
        }
    }
}
