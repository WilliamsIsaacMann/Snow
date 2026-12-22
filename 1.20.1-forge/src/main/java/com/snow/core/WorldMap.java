package com.snow.core;

import com.google.gson.Gson;

/**
 * A compact terrain map extracted from a real Minecraft world
 * (see {@code tools/extract_menu_world.py}): one height and one colour per
 * column, plus where the player stood and what the world looked like
 * (time of day, weather). Pure Java so the parsing and lookups are unit
 * tested without launching the game; missing columns are holes, not errors.
 */
public final class WorldMap {
    public static final int MAX_SIZE = 512;
    private static final int MAX_HEIGHT = 1024;
    private static final int MISSING = -1;
    private static final int DAY_LENGTH = 24000;

    private final int originX;
    private final int originZ;
    private final int size;
    private final int minHeight;
    private final int maxHeight;
    private final float playerY;
    private final float yawDegrees;
    private final float pitchDegrees;
    private final int dayTime;
    private final boolean raining;
    private final int[][] heights;
    private final int[][] colors;
    private int[] painterOrder;

    @SuppressWarnings("unused")
    private static final class Document {
        int originX;
        int originZ;
        int size;
        int minHeight;
        int maxHeight;
        float playerY;
        float yaw;
        float pitch;
        int dayTime;
        boolean raining;
        int[][][] columns;
    }

    private WorldMap(Document document, int size, int[][] heights, int[][] colors) {
        this.originX = document.originX;
        this.originZ = document.originZ;
        this.size = size;
        this.minHeight = document.minHeight;
        this.maxHeight = document.maxHeight;
        this.playerY = document.playerY;
        this.yawDegrees = document.yaw;
        this.pitchDegrees = document.pitch;
        this.dayTime = document.dayTime;
        this.raining = document.raining;
        this.heights = heights;
        this.colors = colors;
    }

    public static WorldMap fromJson(String json) {
        Document document;
        try {
            document = new Gson().fromJson(json, Document.class);
        } catch (RuntimeException broken) {
            throw new IllegalArgumentException("world map is not valid JSON", broken);
        }
        if (document == null || document.columns == null || document.columns.length == 0) {
            throw new IllegalArgumentException("world map has no columns");
        }
        int size = Math.min(Math.min(document.size, MAX_SIZE), document.columns.length);
        int[][] heights = new int[size][size];
        int[][] colors = new int[size][size];
        for (int z = 0; z < size; z++) {
            int[][] row = document.columns[z] == null ? new int[0][] : document.columns[z];
            for (int x = 0; x < size; x++) {
                int[] cell = x < row.length ? row[x] : null;
                if (cell == null || cell.length < 4) {
                    heights[z][x] = MISSING;
                    colors[z][x] = 0xFFFFFF;
                } else {
                    heights[z][x] = Math.max(0, Math.min(MAX_HEIGHT, cell[0]));
                    colors[z][x] = pack(cell[1], cell[2], cell[3]);
                }
            }
        }
        return new WorldMap(document, size, heights, colors);
    }

    private static int pack(int r, int g, int b) {
        int red = Math.max(0, Math.min(255, r));
        int green = Math.max(0, Math.min(255, g));
        int blue = Math.max(0, Math.min(255, b));
        return (red << 16) | (green << 8) | blue;
    }

    public int originX() {
        return this.originX;
    }

    public int originZ() {
        return this.originZ;
    }

    public int size() {
        return this.size;
    }

    public int minHeight() {
        return this.minHeight;
    }

    public int maxHeight() {
        return this.maxHeight;
    }

    /** Player feet height in world coordinates (the window is centered on the player). */
    public float playerY() {
        return this.playerY;
    }

    public float yawDegrees() {
        return this.yawDegrees;
    }

    public float pitchDegrees() {
        return this.pitchDegrees;
    }

    public int dayTime() {
        return this.dayTime;
    }

    public boolean raining() {
        return this.raining;
    }

    /** Minecraft day cycle: 0 dawn, 6000 noon, 12000 dusk, 18000 midnight. */
    public boolean isNight() {
        int timeOfDay = Math.floorMod(this.dayTime, DAY_LENGTH);
        return timeOfDay >= 13000 && timeOfDay < 23000;
    }

    public boolean has(int x, int z) {
        return x >= 0 && z >= 0 && x < this.size && z < this.size
                && this.heights[z][x] != MISSING;
    }

    /** Relative column height (0 = world minimum); 0 for missing columns. */
    public int heightAt(int x, int z) {
        return has(x, z) ? this.heights[z][x] : 0;
    }

    /** Column colour as 0xRRGGBB. */
    public int colorAt(int x, int z) {
        return has(x, z) ? this.colors[z][x] : 0xFFFFFF;
    }

    /**
     * Cell indices (z * size + x) sorted far-to-near from the window center, the
     * painter's order for a camera standing in the middle looking any direction.
     */
    public int[] farToNearOrder() {
        if (this.painterOrder != null) {
            return this.painterOrder;
        }
        int center = this.size / 2;
        Integer[] boxed = new Integer[this.size * this.size];
        for (int i = 0; i < boxed.length; i++) {
            boxed[i] = i;
        }
        final int c = center;
        final int s = this.size;
        java.util.Arrays.sort(boxed, (a, b) -> {
            int ax = a % s - c;
            int az = a / s - c;
            int bx = b % s - c;
            int bz = b / s - c;
            return Integer.compare(bx * bx + bz * bz, ax * ax + az * az);
        });
        int[] order = new int[boxed.length];
        for (int i = 0; i < boxed.length; i++) {
            order[i] = boxed[i];
        }
        this.painterOrder = order;
        return order;
    }
}
