package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.snow.Constants;
import com.snow.core.Camera;
import com.snow.core.DepthOrder;
import com.snow.core.Projection;
import com.snow.core.SceneConfig;
import com.snow.core.SnowfallField;
import com.snow.core.TerrainField;
import com.snow.core.TreeShape;
import com.snow.core.WorldMap;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Draws the snowy title-screen scene.
 *
 * <p>Design: the whole scene is projected on the CPU into the GUI's existing
 * orthographic space and drawn back-to-front (painter's algorithm). The
 * projection matrix and depth test are never changed; {@link SnowMenuBackground}
 * owns the small state contract around it.</p>
 */
public final class SnowSceneRenderer {
    private static final ResourceLocation SNOWFLAKE =
            new ResourceLocation(Constants.MODID, "textures/gui/snowflake.png");

    private static final float FOG_DENSITY = 0.028f;
    private static final float TREE_FOG_DENSITY = 0.018f;
    private static final int SKY_BANDS = 24;
    private static final int TERRAIN_COLUMNS = 22;
    private static final float WORLD_MAX_DISTANCE = 110.0f;
    private static final String WORLD_MAP_RESOURCE = "/assets/snow/menu-world.json";

    private static final float DAY_FOG_R = 0.881f;
    private static final float DAY_FOG_G = 0.898f;
    private static final float DAY_FOG_B = 0.918f;
    private static final float NIGHT_FOG_R = 0.060f;
    private static final float NIGHT_FOG_G = 0.070f;
    private static final float NIGHT_FOG_B = 0.130f;
    private static final float PLAYER_EYE_HEIGHT = 1.62f;

    private final Camera camera = new Camera();
    private final SnowfallField snowfall = new SnowfallField(SceneConfig.SNOWFLAKE_COUNT, 0x5EEDL);
    private final TreeShape tree;
    private final DepthOrder depthOrder = new DepthOrder(SceneConfig.SNOWFLAKE_COUNT);
    private final DepthOrder treeOrder;
    private final float[] treeDepth;
    private final float[] projected = new float[3];
    private final float[] ringZ;
    private final float[] flakeDepth = new float[SceneConfig.SNOWFLAKE_COUNT];
    private final float[] flakeScreenX = new float[SceneConfig.SNOWFLAKE_COUNT];
    private final float[] flakeScreenY = new float[SceneConfig.SNOWFLAKE_COUNT];

    private double time;
    private float fogR = DAY_FOG_R;
    private float fogG = DAY_FOG_G;
    private float fogB = DAY_FOG_B;
    private boolean night;
    private WorldMap worldMap;
    private boolean worldMapLoaded;

    public SnowSceneRenderer() {
        this.tree = TreeShape.grow(0x7A11L, SceneConfig.TREE_X,
                TerrainField.height(SceneConfig.TREE_X, SceneConfig.TREE_Z), SceneConfig.TREE_Z);
        this.treeOrder = new DepthOrder(this.tree.segments().length);
        this.treeDepth = new float[this.tree.segments().length];
        this.ringZ = buildRings();
    }

    public void render(float deltaSeconds, int width, int height) {
        this.time += deltaSeconds;
        WorldMap map = this.worldMap();
        this.night = map != null && map.isNight();
        if (map != null) {
            this.camera.update((float) this.time,
                    map.playerY() - map.minHeight() + PLAYER_EYE_HEIGHT,
                    -map.pitchDegrees(), -map.yawDegrees());
        } else {
            this.camera.update((float) this.time);
        }
        this.fogR = this.night ? NIGHT_FOG_R : DAY_FOG_R;
        this.fogG = this.night ? NIGHT_FOG_G : DAY_FOG_G;
        this.fogB = this.night ? NIGHT_FOG_B : DAY_FOG_B;
        float windX = (float) (Math.sin(this.time * 0.13) * 0.6 + Math.sin(this.time * 0.37) * 0.2);
        float windZ = (float) (Math.cos(this.time * 0.09) * 0.15);
        this.snowfall.update(deltaSeconds, windX, windZ, (float) this.time);

        float focal = Projection.focalLength(SceneConfig.FOV_DEG, height);
        this.drawWorld(width, height, focal);
        this.drawSnow(width, height, focal);
    }

    // ------------------------------------------------------------------ world

    private void drawWorld(int width, int height, float focal) {
        Matrix4f matrix = new Matrix4f();
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        this.drawSky(buffer, matrix, width, height);

        if (this.worldMap() != null) {
            this.drawWorldMap(buffer, matrix, width, height, focal);
        } else {
            boolean treeDrawn = false;
            for (int i = this.ringZ.length - 1; i > 0; i--) {
                float zNear = this.ringZ[i - 1];
                float zFar = this.ringZ[i];
                // Far-to-near traversal: once a whole ring is nearer than the tree,
                // the tree must be painted BEFORE it so near terrain occludes it.
                if (!treeDrawn && zFar <= SceneConfig.TREE_Z) {
                    this.drawTree(buffer, matrix, width, height, focal);
                    treeDrawn = true;
                }
                this.drawTerrainRing(buffer, matrix, zNear, zFar, width, height, focal);
            }
            if (!treeDrawn) {
                this.drawTree(buffer, matrix, width, height, focal);
            }
        }

        BufferUploader.drawWithShader(buffer.end());
    }

    private void drawSky(BufferBuilder buffer, Matrix4f matrix, int width, int height) {
        float bandHeight = height / (float) SKY_BANDS;
        for (int i = 0; i < SKY_BANDS; i++) {
            float t0 = i / (float) SKY_BANDS;
            float t1 = (i + 1) / (float) SKY_BANDS;
            int top = skyColor(t0);
            int bottom = skyColor(t1);
            float y0 = i * bandHeight;
            float y1 = (i + 1) * bandHeight;
            gradientQuad(buffer, matrix, 0.0f, y0, width, y1, top, bottom);
        }
    }

    private int skyColor(float t) {
        if (this.night) {
            float r = 0.015f + (0.10f - 0.015f) * t;
            float g = 0.020f + (0.11f - 0.020f) * t;
            float b = 0.060f + (0.20f - 0.060f) * t;
            return argb(r, g, b, 1.0f);
        }
        float r = 0.78f + (0.92f - 0.78f) * t;
        float g = 0.80f + (0.93f - 0.80f) * t;
        float b = 0.83f + (0.94f - 0.83f) * t;
        return argb(r, g, b, 1.0f);
    }

    private WorldMap worldMap() {
        if (!this.worldMapLoaded) {
            this.worldMapLoaded = true;
            try (InputStream stream = SnowSceneRenderer.class.getResourceAsStream(
                    WORLD_MAP_RESOURCE)) {
                if (stream != null) {
                    this.worldMap = WorldMap.fromJson(
                            new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                }
            } catch (IOException | RuntimeException ignored) {
                this.worldMap = null;
            }
        }
        return this.worldMap;
    }

    /**
     * Paints the extracted world map far-to-near: each column's top face plus a
     * front wall down to the nearer, lower column. Small camera yaw keeps the
     * row order a valid painter's order.
     */
    private void drawWorldMap(BufferBuilder buffer, Matrix4f matrix, int width, int height,
                              float focal) {
        WorldMap map = this.worldMap;
        int size = map.size();
        float half = size * 0.5f;
        float viewX = (float) Math.sin(this.camera.yaw());
        float viewZ = (float) Math.cos(this.camera.yaw());
        float light = this.night ? 0.45f : 1.0f;
        int[] order = map.farToNearOrder();
        for (int index : order) {
            int x = index % size;
            int z = index / size;
            if (!map.has(x, z)) {
                continue;
            }
            float wx = x - half;
            float wz = z - half;
            if (wx * wx + wz * wz > WORLD_MAX_DISTANCE * WORLD_MAX_DISTANCE) {
                continue;
            }
            float h = map.heightAt(x, z);
            int color = map.colorAt(x, z);
            worldQuad(buffer, matrix, width, height, focal,
                    wx, h, wz, wx + 1.0f, h, wz, wx + 1.0f, h, wz + 1.0f, wx, h, wz + 1.0f,
                    color, light);
            wall(buffer, matrix, map, x, z, -1, 0, viewX, viewZ, h, color, light,
                    width, height, focal);
            wall(buffer, matrix, map, x, z, 1, 0, viewX, viewZ, h, color, light,
                    width, height, focal);
            wall(buffer, matrix, map, x, z, 0, -1, viewX, viewZ, h, color, light,
                    width, height, focal);
            wall(buffer, matrix, map, x, z, 0, 1, viewX, viewZ, h, color, light,
                    width, height, focal);
        }
    }

    private void wall(BufferBuilder buffer, Matrix4f matrix, WorldMap map, int x, int z,
                      int dx, int dz, float viewX, float viewZ, float h, int color,
                      float light, int width, int height, float focal) {
        if (dx * viewX + dz * viewZ <= 0.05f) {
            return;
        }
        int nx = x + dx;
        int nz = z + dz;
        float hNear = map.has(nx, nz) ? map.heightAt(nx, nz) : 0.0f;
        if (hNear >= h) {
            return;
        }
        int size = map.size();
        float half = size * 0.5f;
        float x0 = x - half;
        float z0 = z - half;
        float wallLight = light * 0.72f;
        if (dx != 0) {
            float planeX = dx > 0 ? x0 + 1.0f : x0;
            worldQuad(buffer, matrix, width, height, focal,
                    planeX, h, z0, planeX, h, z0 + 1.0f,
                    planeX, hNear, z0 + 1.0f, planeX, hNear, z0,
                    color, wallLight);
        } else {
            float planeZ = dz > 0 ? z0 + 1.0f : z0;
            worldQuad(buffer, matrix, width, height, focal,
                    x0, h, planeZ, x0 + 1.0f, h, planeZ,
                    x0 + 1.0f, hNear, planeZ, x0, hNear, planeZ,
                    color, wallLight);
        }
    }

    private void worldQuad(BufferBuilder buffer, Matrix4f matrix, int width, int height,
                           float focal, float x0, float y0, float z0,
                           float x1, float y1, float z1, float x2, float y2, float z2,
                           float x3, float y3, float z3, int color, float light) {
        if (!Projection.project(x0, y0, z0, this.camera, focal, width, height, this.projected)) {
            return;
        }
        float ax = this.projected[0];
        float ay = this.projected[1];
        float ad = this.projected[2];
        if (!Projection.project(x1, y1, z1, this.camera, focal, width, height, this.projected)) {
            return;
        }
        float bx = this.projected[0];
        float by = this.projected[1];
        float bd = this.projected[2];
        if (!Projection.project(x2, y2, z2, this.camera, focal, width, height, this.projected)) {
            return;
        }
        float cx = this.projected[0];
        float cy = this.projected[1];
        float cd = this.projected[2];
        if (!Projection.project(x3, y3, z3, this.camera, focal, width, height, this.projected)) {
            return;
        }
        float dx = this.projected[0];
        float dy = this.projected[1];
        float dd = this.projected[2];

        float r = ((color >> 16) & 0xFF) / 255.0f * light;
        float g = ((color >> 8) & 0xFF) / 255.0f * light;
        float b = (color & 0xFF) / 255.0f * light;

        vertex(buffer, matrix, ax, ay, worldColor(r, g, b, ad));
        vertex(buffer, matrix, bx, by, worldColor(r, g, b, bd));
        vertex(buffer, matrix, cx, cy, worldColor(r, g, b, cd));
        vertex(buffer, matrix, dx, dy, worldColor(r, g, b, dd));
    }

    private int worldColor(float r, float g, float b, float depth) {
        float fog = 1.0f - (float) Math.exp(-depth * FOG_DENSITY);
        return argb(mix(r, this.fogR, fog), mix(g, this.fogG, fog), mix(b, this.fogB, fog), 1.0f);
    }

    private void drawTerrainRing(BufferBuilder buffer, Matrix4f matrix, float zNear, float zFar,
                                 int width, int height, float focal) {
        float halfNear = zNear * 1.3f + 3.0f;
        float halfFar = zFar * 1.3f + 3.0f;
        float stepNear = halfNear * 2.0f / TERRAIN_COLUMNS;
        float stepFar = halfFar * 2.0f / TERRAIN_COLUMNS;

        for (int column = 0; column < TERRAIN_COLUMNS; column++) {
            float xNearA = -halfNear + column * stepNear;
            float xNearB = xNearA + stepNear;
            float xFarA = -halfFar + column * stepFar;
            float xFarB = xFarA + stepFar;

            float yNearA = TerrainField.height(xNearA, zNear);
            float yNearB = TerrainField.height(xNearB, zNear);
            float yFarA = TerrainField.height(xFarA, zFar);
            float yFarB = TerrainField.height(xFarB, zFar);

            if (!Projection.project(xNearA, yNearA, zNear, this.camera, focal, width, height, this.projected)) {
                continue;
            }
            float ax = this.projected[0];
            float ay = this.projected[1];
            float ad = this.projected[2];
            if (!Projection.project(xNearB, yNearB, zNear, this.camera, focal, width, height, this.projected)) {
                continue;
            }
            float bx = this.projected[0];
            float by = this.projected[1];
            float bd = this.projected[2];
            if (!Projection.project(xFarB, yFarB, zFar, this.camera, focal, width, height, this.projected)) {
                continue;
            }
            float cx = this.projected[0];
            float cy = this.projected[1];
            float cd = this.projected[2];
            if (!Projection.project(xFarA, yFarA, zFar, this.camera, focal, width, height, this.projected)) {
                continue;
            }
            float dx = this.projected[0];
            float dy = this.projected[1];
            float dd = this.projected[2];

            int colorA = terrainColor(xNearA, zNear, ad);
            int colorB = terrainColor(xNearB, zNear, bd);
            int colorC = terrainColor(xFarB, zFar, cd);
            int colorD = terrainColor(xFarA, zFar, dd);

            vertex(buffer, matrix, ax, ay, colorA);
            vertex(buffer, matrix, bx, by, colorB);
            vertex(buffer, matrix, cx, cy, colorC);
            vertex(buffer, matrix, dx, dy, colorD);
        }
    }

    private int terrainColor(float x, float z, float depth) {
        float shade = TerrainField.shade(x, z);
        float variation = 0.012f * (float) Math.sin(x * 3.1f + z * 2.3f);
        float fog = 1.0f - (float) Math.exp(-depth * FOG_DENSITY);
        float r = mix(0.930f * shade + variation, this.fogR, fog);
        float g = mix(0.945f * shade + variation, this.fogG, fog);
        float b = mix(0.965f * shade + variation, this.fogB, fog);
        return argb(r, g, b, 1.0f);
    }

    private void drawTree(BufferBuilder buffer, Matrix4f matrix, int width, int height, float focal) {
        TreeShape.Segment[] segments = this.tree.segments();
        for (int i = 0; i < segments.length; i++) {
            TreeShape.Segment segment = segments[i];
            this.treeDepth[i] = 0.0f;
            if (Projection.project((segment.x1 + segment.x2) * 0.5f,
                    (segment.y1 + segment.y2) * 0.5f, (segment.z1 + segment.z2) * 0.5f,
                    this.camera, focal, width, height, this.projected)) {
                this.treeDepth[i] = this.projected[2];
            }
        }
        int[] order = this.treeOrder.sort(this.treeDepth, segments.length);
        for (int k = 0; k < segments.length; k++) {
            TreeShape.Segment segment = segments[order[k]];
            if (this.treeDepth[order[k]] <= 0.0f) {
                continue;
            }
            if (!Projection.project(segment.x1, segment.y1, segment.z1, this.camera, focal,
                    width, height, this.projected)) {
                continue;
            }
            float ax = this.projected[0];
            float ay = this.projected[1];
            float ad = this.projected[2];
            if (!Projection.project(segment.x2, segment.y2, segment.z2, this.camera, focal,
                    width, height, this.projected)) {
                continue;
            }
            float bx = this.projected[0];
            float by = this.projected[1];
            float bd = this.projected[2];

            float dirX = bx - ax;
            float dirY = by - ay;
            float length = (float) Math.sqrt(dirX * dirX + dirY * dirY);
            if (length < 0.05f) {
                continue;
            }
            float perpX = -dirY / length;
            float perpY = dirX / length;

            float widthA = Math.max(0.45f, Math.min(9.0f, segment.width1 * focal / ad));
            float widthB = Math.max(0.35f, Math.min(9.0f, segment.width2 * focal / bd));

            float halfA = widthA * 0.5f;
            float halfB = widthB * 0.5f;

            int colorA = treeColor(ad);
            int colorB = treeColor(bd);

            vertex(buffer, matrix, ax + perpX * halfA, ay + perpY * halfA, colorA);
            vertex(buffer, matrix, bx + perpX * halfB, by + perpY * halfB, colorB);
            vertex(buffer, matrix, bx - perpX * halfB, by - perpY * halfB, colorB);
            vertex(buffer, matrix, ax - perpX * halfA, ay - perpY * halfA, colorA);
        }
    }

    private int treeColor(float depth) {
        float fog = 1.0f - (float) Math.exp(-depth * TREE_FOG_DENSITY);
        float r = mix(0.165f, this.fogR, fog);
        float g = mix(0.150f, this.fogG, fog);
        float b = mix(0.140f, this.fogB, fog);
        return argb(r, g, b, 1.0f);
    }

    // ------------------------------------------------------------------- snow

    private void drawSnow(int width, int height, float focal) {
        int count = this.snowfall.count();
        for (int i = 0; i < count; i++) {
            this.flakeDepth[i] = 0.0f;
            float worldX = this.camera.x() + this.snowfall.x(i);
            float worldY = this.snowfall.y(i);
            float worldZ = this.camera.z() + this.snowfall.z(i);
            if (Projection.project(worldX, worldY, worldZ, this.camera, focal, width, height,
                    this.projected)) {
                this.flakeScreenX[i] = this.projected[0];
                this.flakeScreenY[i] = this.projected[1];
                this.flakeDepth[i] = this.projected[2];
            }
        }

        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, SNOWFLAKE);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

        Matrix4f matrix = new Matrix4f();
        int[] order = this.depthOrder.sort(this.flakeDepth, count);
        for (int k = 0; k < count; k++) {
            int i = order[k];
            float depth = this.flakeDepth[i];
            if (depth <= 0.0f) {
                continue;
            }
            float half = Math.min(6.5f, Math.max(0.5f, this.snowfall.scale(i) * focal / depth * 0.02f));
            float alpha = Math.min(0.90f, Math.max(0.16f, 0.95f - depth / 90.0f));
            int a = (int) (alpha * 255.0f);
            int r = 236;
            int g = 242;
            int b = 248;
            float x0 = this.flakeScreenX[i] - half;
            float x1 = this.flakeScreenX[i] + half;
            float y0 = this.flakeScreenY[i] - half;
            float y1 = this.flakeScreenY[i] + half;

            buffer.vertex(matrix, x0, y1, 0.0f).uv(0.0f, 1.0f).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, x1, y1, 0.0f).uv(1.0f, 1.0f).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, x1, y0, 0.0f).uv(1.0f, 0.0f).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, x0, y0, 0.0f).uv(0.0f, 0.0f).color(r, g, b, a).endVertex();
        }

        BufferUploader.drawWithShader(buffer.end());
    }

    // ----------------------------------------------------------------- helpers

    private static float[] buildRings() {
        int count = 0;
        float z = 1.2f;
        float step = 0.7f;
        while (z < 130.0f) {
            z += step;
            step *= 1.055f;
            count++;
        }
        float[] rings = new float[count + 1];
        rings[0] = 1.2f;
        z = 1.2f;
        step = 0.7f;
        for (int i = 1; i < rings.length; i++) {
            z += step;
            step *= 1.055f;
            rings[i] = z;
        }
        return rings;
    }

    private static void gradientQuad(BufferBuilder buffer, Matrix4f matrix,
                                    float x0, float y0, float x1, float y1,
                                    int topColor, int bottomColor) {
        vertex(buffer, matrix, x0, y1, bottomColor);
        vertex(buffer, matrix, x1, y1, bottomColor);
        vertex(buffer, matrix, x1, y0, topColor);
        vertex(buffer, matrix, x0, y0, topColor);
    }

    private static void vertex(BufferBuilder buffer, Matrix4f matrix,
                               float x, float y, int color) {
        int a = (color >>> 24) & 0xFF;
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        buffer.vertex(matrix, x, y, 0.0f).color(r, g, b, a).endVertex();
    }

    private static int argb(float r, float g, float b, float a) {
        int ri = clamp255(r);
        int gi = clamp255(g);
        int bi = clamp255(b);
        int ai = clamp255(a);
        return (ai << 24) | (ri << 16) | (gi << 8) | bi;
    }

    private static int clamp255(float value) {
        int v = Math.round(value * 255.0f);
        return Math.max(0, Math.min(255, v));
    }

    private static float mix(float from, float to, float t) {
        return from + (to - from) * t;
    }
}
