package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.core.AtmosphereSky;
import com.snow.menu.MenuWorldController;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix4f;
import org.slf4j.Logger;

/**
 * Realistic snow-weather cloud decks replacing vanilla's blocky clouds.
 *
 * <p>Vanilla clouds are cancelled for gameplay overworlds and replaced by camera-centered,
 * world-anchored textured cloud planes using procedural tileable RGBA fractal cloud sheets
 * (see {@code Snow/tools/make_cloud_textures.py}):</p>
 *
 * <ul>
 *   <li><b>No precipitation (clear weather):</b> nothing is drawn - a clear day sky is
 *       cloudless and a clear night shows the full Milky Way.</li>
 *   <li><b>Plain snow (light snow, harshness 0):</b> stratus nebulosus / altostratus veil -
 *       a bright, soft overcast sheet with thin breaks ({@code clouds_stratus.png}).</li>
 *   <li><b>Medium snow (1/3):</b> thicker stratus opacus / altostratus with fewer breaks
 *       ({@code clouds_medium.png}).</li>
 *   <li><b>Heavy snow (2/3):</b> nimbostratus - a thick, nearly uniform amorphous dark-gray
 *       layer producing continuous snow ({@code clouds_heavy.png}).</li>
 *   <li><b>Blizzard (1):</b> dense storm nimbostratus deck ({@code clouds_blizzard.png}) plus
 *       ragged stratus fractus / pannus scud fragments ({@code clouds_scud.png}) racing faster
 *       below the deck.</li>
 * </ul>
 *
 * <p>Weather transitions crossfade the adjacent real cloud types by their weather harshness
 * (symmetric alpha blend, continuous at every tier boundary) and fade the whole deck in/out
 * with the actual precipitation level. Cloud colors come from the shared atmosphere palette
 * ({@link AtmosphereSky}): bright white by day, warm at twilight, dark blue-gray at night,
 * multiplied onto the baked cloud shading. Each deck is a camera-centered dome (inside the projection far plane) with planar UVs
 * projected onto the cloud altitude and anchored to world blocks (tile 320 blocks, one shared
 * wind direction whose speed rises with weather harshness; scud moves faster and is darker).
 * The lowest ~9 degrees of elevation dissolve smoothly into the exact sky/fog horizon color,
 * so overcast reaches the horizon with no flat edge, detached band or hard line. Because the draw uses normal
 * alpha blending and texture alpha, gaps in thin stratus still reveal stars and the blue sky,
 * while nimbostratus hides them. The 3D fog volume shells ({@code SnowFogVolumeRenderer})
 * are drawn later at the tail of the level render and veil the clouds together with
 * everything else in blizzard conditions.</p>
 *
 * <p>Only Overworld gameplay levels are handled (normal worlds and Snow worlds); the
 * title-screen menu world, other dimensions and underwater views keep vanilla clouds. All GL
 * state is restored in a finally block.</p>
 */
public final class SnowCloudRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final ResourceLocation CLOUDS_STRATUS =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_stratus.png");
    private static final ResourceLocation CLOUDS_MEDIUM =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_medium.png");
    private static final ResourceLocation CLOUDS_HEAVY =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_heavy.png");
    private static final ResourceLocation CLOUDS_BLIZZARD =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_blizzard.png");
    private static final ResourceLocation CLOUDS_SCUD =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_scud.png");

    /** Cloud deck altitudes in world blocks (above the terrain and trees). */
    private static final float CLOUD_BASE_HEIGHT = 200.0f;
    private static final float SCUD_BASE_HEIGHT = 186.0f;
    /** World blocks covered by one 512x512 cloud texture tile. */
    private static final float CLOUD_TILE_BLOCKS = 320.0f;
    private static final float SCUD_TILE_BLOCKS = 200.0f;
    /** Shared wind direction (radians in the X/Z plane); speeds rise with harshness. */
    private static final float WIND_ANGLE_RADIANS = 0.60f;
    private static final float WIND_COS = (float) Math.cos(WIND_ANGLE_RADIANS);
    private static final float WIND_SIN = (float) Math.sin(WIND_ANGLE_RADIANS);
    private static final float BASE_DRIFT_BLOCKS_PER_TICK = 0.028f;
    private static final float STORM_DRIFT_BLOCKS_PER_TICK = 0.060f;
    private static final float SCUD_DRIFT_BLOCKS_PER_TICK = 0.100f;
    private static final float SCUD_STORM_DRIFT_BLOCKS_PER_TICK = 0.100f;
    /** Dome radius fraction of the projection far plane (always inside it) and hard cap. */
    private static final float DOME_RADIUS_FRACTION = 0.92f;
    private static final float MAX_DOME_RADIUS = 3072.0f;
    /** Dome elevation bands (radians) from just below the horizon up to the zenith. */
    private static final float[] ELEVATIONS =
            {-0.02f, 0.0f, 0.03f, 0.07f, 0.12f, 0.20f, 0.32f, 0.48f, 0.68f, 0.92f,
                    1.20f, (float) (Math.PI / 2.0d)};
    /** Clouds dissolve into the horizon color over the lowest ~9 degrees of elevation. */
    private static final float HORIZON_ALPHA_START = -0.02f;
    private static final float HORIZON_ALPHA_END = 0.16f;
    /** Cap on ray-to-cloud-plane distance for UV projection near the horizon. */
    private static final float MAX_UV_RAY_DISTANCE = 6000.0f;

    private static final int SEGMENTS = 40;
    private static final int SEGMENT_COLS = SEGMENTS + 1;
    private static final float[] COS = new float[SEGMENT_COLS];
    private static final float[] SIN = new float[SEGMENT_COLS];

    private static final float TIER_MEDIUM = 1.0f / 3.0f;
    private static final float TIER_HEAVY = 2.0f / 3.0f;

    private static boolean activationLogged;
    private static boolean lastLoggedManaged;
    private static String lastLoggedKind = "";
    private static boolean errorLogged;

    static {
        for (int i = 0; i < SEGMENT_COLS; i++) {
            double angle = Math.PI * 2.0d * (double) i / (double) SEGMENTS;
            COS[i] = (float) Math.cos(angle);
            SIN[i] = (float) Math.sin(angle);
        }
    }

    /**
     * Replaces vanilla cloud rendering for this frame. Returns {@code true} when this renderer
     * owns clouds (gameplay overworld - even when nothing is drawn because the sky is clear, so
     * the caller cancels the vanilla clouds), {@code false} to leave vanilla clouds untouched
     * (menu world, other dimensions).
     */
    public static boolean render(PoseStack poseStack, Matrix4f projectionMatrix, float partialTick,
                                 double camX, double camY, double camZ) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null) {
            return false;
        }
        ClientLevel level = minecraft.level;
        if (!Level.OVERWORLD.equals(level.dimension()) || MenuWorldController.menuWorldActive()) {
            return false;
        }
        Camera camera = minecraft.gameRenderer == null ? null
                : minecraft.gameRenderer.getMainCamera();
        if (camera != null && camera.getFluidInCamera() != FogType.NONE) {
            return true; // underwater/lava: cancel vanilla clouds, draw nothing
        }
        try {
            float snowfall = SnowPalette.snowfall(level, partialTick);
            if (snowfall <= 0.001f) {
                return true; // clear weather: cloudless sky
            }
            AtmosphereSky.SkyColors colors = SnowPalette.palette(level, camera, partialTick);
            if (colors.overcast() <= 0.001f) {
                return true;
            }
            float harshness = SnowPalette.harshness(level, partialTick);
            drawCloudDeck(level, colors, harshness, snowfall, partialTick, camX, camY, camZ);
            logIfNeeded(colors, harshness, snowfall);
            return true;
        } catch (Throwable failure) {
            if (!errorLogged) {
                errorLogged = true;
                LOGGER.error("[snow] realistic cloud renderer failed - vanilla clouds stay cancelled",
                        failure);
            }
            return true;
        }
    }

    private static void drawCloudDeck(ClientLevel level, AtmosphereSky.SkyColors colors,
                                      float harshness, float snowfall, float partialTick,
                                      double camX, double camY, double camZ) {
        float h = clamp01(harshness);
        float snow = clamp01(snowfall);
        int renderDistanceChunks = Math.max(1, Minecraft.getInstance().options.getEffectiveRenderDistance());
        // Camera-centered dome stays inside the projection far plane (4 * render distance
        // blocks) at every elevation, so clouds reach all the way down to the horizon without
        // clipping into a detached circle or hard line.
        float farPlane = (float) renderDistanceChunks * 16.0f * 4.0f;
        float domeRadius = Math.min(MAX_DOME_RADIUS, farPlane * DOME_RADIUS_FRACTION);
        if (domeRadius < 32.0f) {
            return;
        }
        double gameTime = (double) level.getGameTime() + (double) partialTick;
        AtmosphereSky.RGB tint = colors.cloudTint();
        AtmosphereSky.RGB horizon = colors.horizon();

        float[] previousColor = RenderSystem.getShaderColor();
        float previousRed = previousColor[0];
        float previousGreen = previousColor[1];
        float previousBlue = previousColor[2];
        float previousAlpha = previousColor[3];
        ShaderInstance previousShader = RenderSystem.getShader();
        try {
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);

            // Real-world snow cloud types by weather harshness, crossfading adjacent types so
            // transitions never pop: stratus -> medium stratus -> nimbostratus -> blizzard
            // nimbostratus.
            float drift = BASE_DRIFT_BLOCKS_PER_TICK + STORM_DRIFT_BLOCKS_PER_TICK * h;
            if (h <= TIER_MEDIUM) {
                float t = h / TIER_MEDIUM;
                drawDeckLayer(CLOUDS_STRATUS, CLOUD_BASE_HEIGHT, (1.0f - t) * snow, tint, horizon,
                        camX, camY, camZ, gameTime, drift, domeRadius, CLOUD_TILE_BLOCKS, 1.0f);
                if (t > 0.001f) {
                    drawDeckLayer(CLOUDS_MEDIUM, CLOUD_BASE_HEIGHT, t * snow, tint, horizon,
                            camX, camY, camZ, gameTime, drift, domeRadius, CLOUD_TILE_BLOCKS, 1.0f);
                }
            } else if (h <= TIER_HEAVY) {
                float t = (h - TIER_MEDIUM) / (TIER_HEAVY - TIER_MEDIUM);
                drawDeckLayer(CLOUDS_MEDIUM, CLOUD_BASE_HEIGHT, (1.0f - t) * snow, tint, horizon,
                        camX, camY, camZ, gameTime, drift, domeRadius, CLOUD_TILE_BLOCKS, 1.0f);
                if (t > 0.001f) {
                    drawDeckLayer(CLOUDS_HEAVY, CLOUD_BASE_HEIGHT, t * snow, tint, horizon,
                            camX, camY, camZ, gameTime, drift, domeRadius, CLOUD_TILE_BLOCKS, 1.0f);
                }
            } else {
                float t = (h - TIER_HEAVY) / (1.0f - TIER_HEAVY);
                drawDeckLayer(CLOUDS_HEAVY, CLOUD_BASE_HEIGHT, (1.0f - t) * snow, tint, horizon,
                        camX, camY, camZ, gameTime, drift, domeRadius, CLOUD_TILE_BLOCKS, 1.0f);
                if (t > 0.001f) {
                    drawDeckLayer(CLOUDS_BLIZZARD, CLOUD_BASE_HEIGHT, t * snow, tint, horizon,
                            camX, camY, camZ, gameTime, drift, domeRadius, CLOUD_TILE_BLOCKS, 1.0f);
                }
            }

            // Ragged stratus fractus / pannus scud: darker, lower and faster ragged fragments
            // under the heavy nimbostratus / blizzard deck.
            float scud = smoothstep(0.50f, 0.95f, h);
            if (scud > 0.02f) {
                float scudDrift = SCUD_DRIFT_BLOCKS_PER_TICK
                        + SCUD_STORM_DRIFT_BLOCKS_PER_TICK * h;
                drawDeckLayer(CLOUDS_SCUD, SCUD_BASE_HEIGHT, scud * snow, tint.scale(0.82f),
                        horizon, camX, camY, camZ, gameTime, scudDrift, domeRadius,
                        SCUD_TILE_BLOCKS, 0.90f);
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(previousRed, previousGreen, previousBlue, previousAlpha);
            if (previousShader != null) {
                RenderSystem.setShader(() -> previousShader);
            }
        }
    }

    /**
     * Draws one world-anchored cloud dome layer. Planar UVs are projected onto the cloud
     * altitude so cloud shapes stay anchored to world blocks and drift with the wind; the lowest
     * elevation bands fade both alpha and RGB into the exact sky/fog horizon color so overcast
     * reaches the horizon smoothly without a flat edge or detached band.
     */
    private static void drawDeckLayer(ResourceLocation texture, float altitude, float layerAlpha,
                                      AtmosphereSky.RGB cloudTint, AtmosphereSky.RGB horizonColor,
                                      double camX, double camY, double camZ, double gameTimeTicks,
                                      float driftBlocksPerTick, float domeRadius,
                                      float tileBlocks, float radiusFraction) {
        float alphaScale = clamp01(layerAlpha);
        if (alphaScale <= 0.01f) {
            return;
        }
        float layerRadius = domeRadius * radiusFraction;
        float relativeY = Math.max(24.0f, altitude - (float) camY);
        double driftBlocks = gameTimeTicks * (double) driftBlocksPerTick;
        float uDrift = (float) (driftBlocks * (double) WIND_COS / (double) tileBlocks);
        float vDrift = (float) (driftBlocks * (double) WIND_SIN / (double) tileBlocks);

        RenderSystem.setShaderTexture(0, texture);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

        for (int ring = 0; ring + 1 < ELEVATIONS.length; ring++) {
            float elev0 = ELEVATIONS[ring];
            float elev1 = ELEVATIONS[ring + 1];
            float fade0 = horizonFade(elev0);
            float fade1 = horizonFade(elev1);
            float alpha0 = alphaScale * (1.0f - fade0);
            float alpha1 = alphaScale * (1.0f - fade1);
            if (alpha0 <= 0.095f && alpha1 <= 0.095f) {
                continue; // shader discards alpha < 0.1; nothing of this band can be visible
            }
            AtmosphereSky.RGB color0 = cloudTint.lerp(horizonColor, fade0);
            AtmosphereSky.RGB color1 = cloudTint.lerp(horizonColor, fade1);
            for (int segment = 0; segment < SEGMENTS; segment++) {
                emitCloudVertex(buffer, elev0, segment, layerRadius, relativeY,
                        camX, camZ, uDrift, vDrift, tileBlocks, color0, alpha0);
                emitCloudVertex(buffer, elev0, segment + 1, layerRadius, relativeY,
                        camX, camZ, uDrift, vDrift, tileBlocks, color0, alpha0);
                emitCloudVertex(buffer, elev1, segment + 1, layerRadius, relativeY,
                        camX, camZ, uDrift, vDrift, tileBlocks, color1, alpha1);
                emitCloudVertex(buffer, elev1, segment, layerRadius, relativeY,
                        camX, camZ, uDrift, vDrift, tileBlocks, color1, alpha1);
            }
        }
        BufferUploader.drawWithShader(buffer.end());
    }

    private static void emitCloudVertex(BufferBuilder buffer, float elevation, int segment,
                                        float layerRadius, float relativeY,
                                        double camX, double camZ, float uDrift, float vDrift,
                                        float tileBlocks, AtmosphereSky.RGB color, float alpha) {
        float cosElevation = (float) Math.cos((double) elevation);
        float sinElevation = (float) Math.sin((double) elevation);
        float x = cosElevation * COS[segment] * layerRadius;
        float y = sinElevation * layerRadius;
        float z = cosElevation * SIN[segment] * layerRadius;
        // Ray-to-cloud-plane intersection distance for world-anchored planar UVs, capped near
        // the horizon where the alpha fade already dissolves the layer into horizon color.
        float uvDistance = Math.min(relativeY / Math.max(sinElevation, 0.02f),
                MAX_UV_RAY_DISTANCE);
        float u = (float) ((camX + cosElevation * COS[segment] * (double) uvDistance)
                / (double) tileBlocks) + uDrift;
        float v = (float) ((camZ + cosElevation * SIN[segment] * (double) uvDistance)
                / (double) tileBlocks) + vDrift;
        buffer.vertex(x, y, z)
                .uv(u, v)
                .color(color.r(), color.g(), color.b(), clamp01(alpha))
                .endVertex();
    }

    /** 0 above ~9 degrees elevation, smoothly rising to 1 at/below the horizon. */
    private static float horizonFade(float elevation) {
        return 1.0f - smoothstep(HORIZON_ALPHA_START, HORIZON_ALPHA_END, elevation);
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = clamp01((x - edge0) / (edge1 - edge0));
        return t * t * (3.0f - 2.0f * t);
    }

    private static float clamp01(float value) {
        if (!Float.isFinite(value)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private static void logIfNeeded(AtmosphereSky.SkyColors colors, float harshness,
                                    float snowfall) {
        boolean managed = ClientSnowWeather.isManaged();
        String regime = managed ? "snow-world" : "normal-overworld";
        String kind = managed ? ClientSnowWeather.targetKind().name() : "normal";
        if (activationLogged && lastLoggedManaged == managed && kind.equals(lastLoggedKind)) {
            return;
        }
        activationLogged = true;
        lastLoggedManaged = managed;
        lastLoggedKind = kind;
        LOGGER.info("[snow] realistic cloud deck active: regime={} kind={} harshness={} "
                        + "snowfall={} cloudType={} scudAlpha={} tileBlocks={} driftBlocksPerTick={} "
                        + "fadeToHorizon=true cloudTint=({}, {}, {}) horizon=({}, {}, {}) "
                        + "replacesVanillaClouds=true",
                regime, kind, harshness, snowfall,
                managed ? ClientSnowWeather.targetKind().name() : "RAIN_THUNDER_TIERED",
                smoothstep(0.50f, 0.95f, clamp01(harshness)), CLOUD_TILE_BLOCKS,
                BASE_DRIFT_BLOCKS_PER_TICK + STORM_DRIFT_BLOCKS_PER_TICK * clamp01(harshness),
                colors.cloudTint().r(), colors.cloudTint().g(), colors.cloudTint().b(),
                colors.horizon().r(), colors.horizon().g(), colors.horizon().b());
    }

    /** Logs a cloud-renderer failure once so the render loop never spams the log. */
    public static void logErrorOnce(String message, Throwable failure) {
        if (!errorLogged) {
            errorLogged = true;
            LOGGER.error(message, failure);
        }
    }

    private SnowCloudRenderer() {
    }
}
