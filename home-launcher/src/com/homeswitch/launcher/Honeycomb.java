package com.homeswitch.launcher;

/** Circle centres relative to the centre of the grid, in dp. */
final class Honeycomb {
    static final int MAX_DIAMETER = 112;
    static final float FOCUS_SCALE = 1.16f, NEIGHBOUR_SCALE = 1.04f;
    static final float WIDTH_FACTOR = 1.45f, HEIGHT_FACTOR = 1.7f;
    final int count, rows, columns;
    final float diameter, pitch, rowPitch, labelWidth, labelHeight, labelGap, centerY;
    private final int pairSize;
    private final float origin;

    Honeycomb(int count, float width, float height) {
        this.count = count;
        float availW = Math.max(0, width - 2 * Math.min(64, width * .08f));
        float availH = Math.max(0, height - 2 * Math.min(24, height * .05f));
        int preferredColumns = Math.max(1, (int) (availW / (MAX_DIAMETER * WIDTH_FACTOR)));
        columns = Math.max(1, Math.min(count, preferredColumns));
        pairSize = columns + Math.max(1, columns - 1);
        rows = count == 0 ? 0 : row(count - 1) + 1;
        diameter = Math.min(MAX_DIAMETER, Math.min(availW / (columns * WIDTH_FACTOR),
                availH / (Math.max(1, rows) * HEIGHT_FACTOR)));
        pitch = diameter * WIDTH_FACTOR;
        rowPitch = diameter * HEIGHT_FACTOR;
        labelWidth = diameter * 1.36f;
        labelHeight = Math.min(20, diameter * .30f);
        labelGap = Math.min(10, diameter * .10f);
        centerY = -(labelGap + labelHeight) / 2;
        origin = (columns - 1) * pitch / 2;
    }

    int row(int index) { return index / pairSize * 2 + (index % pairSize < columns ? 0 : 1); }
    int start(int row) { return row / 2 * pairSize + (row % 2) * columns; }
    int end(int row) { return Math.min(count, start(row + 1)); }
    float x(int index) {
        int row = row(index);
        return (index - start(row) + (columns > 1 ? .5f * (row % 2) : 0)) * pitch - origin;
    }
    float y(int index) { return (row(index) - (rows - 1) / 2f) * rowPitch + centerY; }

    int next(int index, int dx, int dy) {
        if (index < 0 || index >= count) return index;
        int row = row(index);
        if (dy == 0) {
            int next = index + dx;
            return next >= start(row) && next < end(row) ? next : index;
        }
        int adjacent = row + dy;
        if (adjacent < 0 || adjacent >= rows) return index;
        int best = start(adjacent);
        for (int i = best + 1; i < end(adjacent); i++) {
            if (Math.abs(x(i) - x(index)) < Math.abs(x(best) - x(index))) best = i;
        }
        return best;
    }
}
