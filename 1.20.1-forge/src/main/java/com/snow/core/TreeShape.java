package com.snow.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Procedural leafless tree: a slightly leaning trunk and sparse recursive
 * branches, generated deterministically from a seed. Each segment is a 3D line
 * with a start and end width; the renderer turns them into camera-facing quads.
 */
public final class TreeShape {

    /** One tapered limb from (x1,y1,z1) to (x2,y2,z2). */
    public static final class Segment {
        public final float x1;
        public final float y1;
        public final float z1;
        public final float x2;
        public final float y2;
        public final float z2;
        public final float width1;
        public final float width2;

        Segment(float x1, float y1, float z1, float x2, float y2, float z2,
                float width1, float width2) {
            this.x1 = x1;
            this.y1 = y1;
            this.z1 = z1;
            this.x2 = x2;
            this.y2 = y2;
            this.z2 = z2;
            this.width1 = width1;
            this.width2 = width2;
        }
    }

    private final Segment[] segments;

    private TreeShape(Segment[] segments) {
        this.segments = segments;
    }

    public Segment[] segments() {
        return this.segments;
    }

    public static TreeShape grow(long seed, float baseX, float baseY, float baseZ) {
        Random random = new Random(seed);
        List<Segment> segments = new ArrayList<>();

        float x = baseX;
        float y = baseY;
        float z = baseZ;
        float width = 0.26f;
        int trunkSegments = 6;
        float trunkLength = 1.05f;
        float leanX = 0.06f;
        float leanZ = -0.02f;

        for (int i = 0; i < trunkSegments; i++) {
            float nextX = x + leanX * trunkLength;
            float nextY = y + trunkLength;
            float nextZ = z + leanZ * trunkLength;
            float nextWidth = width * 0.78f;
            segments.add(new Segment(x, y, z, nextX, nextY, nextZ, width, nextWidth));
            if (i >= 2) {
                int branches = i >= 4 ? 2 : 1;
                for (int b = 0; b < branches; b++) {
                    float angle = random.nextFloat() * (float) (Math.PI * 2.0);
                    float out = 0.55f + random.nextFloat() * 0.35f;
                    branch(segments, random, nextX, nextY, nextZ,
                            (float) Math.cos(angle) * out, 0.8f, (float) Math.sin(angle) * out,
                            1.7f + random.nextFloat() * 0.7f, nextWidth * 0.55f, 3);
                }
            }
            x = nextX;
            y = nextY;
            z = nextZ;
            width = nextWidth;
        }

        return new TreeShape(segments.toArray(new Segment[0]));
    }

    private static void branch(List<Segment> segments, Random random,
                               float x, float y, float z,
                               float dx, float dy, float dz,
                               float length, float width, int depth) {
        float magnitude = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (magnitude < 1.0e-4f) {
            return;
        }
        float nx = dx / magnitude;
        float ny = dy / magnitude;
        float nz = dz / magnitude;

        float x2 = x + nx * length;
        float y2 = y + ny * length;
        float z2 = z + nz * length;
        float width2 = width * 0.62f;
        segments.add(new Segment(x, y, z, x2, y2, z2, width, width2));
        if (depth <= 0) {
            return;
        }

        int children = depth >= 2 ? 2 : (random.nextBoolean() ? 2 : 1);
        for (int i = 0; i < children; i++) {
            float spread = 0.55f + random.nextFloat() * 0.35f;
            float ndx = nx + (random.nextFloat() - 0.5f) * spread;
            float ndy = ny + 0.25f + random.nextFloat() * 0.30f;
            float ndz = nz + (random.nextFloat() - 0.5f) * spread * 0.6f;
            branch(segments, random, x2, y2, z2, ndx, ndy, ndz,
                    length * (0.58f + random.nextFloat() * 0.14f), width2, depth - 1);
        }
    }
}
