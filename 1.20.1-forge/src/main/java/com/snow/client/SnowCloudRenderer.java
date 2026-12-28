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
 * world-anchored textured cloud layers using procedural tileable RGBA fractal cloud sheets
 * (see {@code Snow/tools/make_cloud_textures.py}):</p>
 *
 * <ul>
 *   <li><b>No precipitation (clear weather):</b> nothing is drawn - a clear day sky is
 *       cloudless and a clear night shows the full Milky Way.</li>
 *   <li><b>Plain snow (light snow, harshness 0):</b> broken stratocumulus / altostratus -
 *       soft bright cloud sheets with genuine open sky between them
 *       ({@code clouds_stratus.png}).</li>
 *   <li><b>Medium snow (1/3):</b> thicker altostratus / stratus opacus with fewer breaks
 *       ({@code clouds_medium.png}).</li>
 *   <li><b>Heavy snow (2/3):</b> nimbostratus - a thick, nearly solid gray layer with broad
 *       rolling billows ({@code clouds_heavy.png}).</li>
 *   <li><b>Blizzard (1):</b> dark turbulent storm nimbostratus deck
 *       ({@code clouds_blizzard.png}) plus ragged stratus fractus / pannus scud fragments
 *       ({@code clouds_scud.png}) racing faster below the deck.</li>
 * </ul>
 *
 * <p><b>No repeating grid:</b> every deck is composited from three copies of the same sheet,
 * each rotated to a different azimuth (0, 49 and 113 degrees), scaled to a different world tile
 * (1080, 1860 and 3180 blocks) and drifting at a slightly different speed. The dome radius
 * (max 3072 blocks) is smaller than the largest tile and the three rotations/periods never line
 * up, so no repeated blob, row or grid can appear anywhere in the sky; the scud uses its own
 * two-layer rotated composite. Weather transitions crossfade adjacent real cloud types by
 * their weather harshness.</p>
 *
 * <p><b>No horizon line / band:</b> cloud layers are drawn with their texture color
 * ({@link AtmosphereSky#cloudTint()} multiplied onto the baked sheet) and their vertex alpha
 * fades smoothly to zero over the lowest {@link AtmosphereSky#CLOUD_HAZE_END_ELEVATION}
 * (~33 degrees) of elevation ({@link AtmosphereSky#cloudHorizonFade(float)}). Distant clouds
 * therefore dissolve gradually into the sky-dome horizon color, which equals the terrain fog
 * color, with no bright horizon-colored fringe and no horizon-parallel edge. The 3D fog
 * volume shells ({@code SnowFogVolumeRenderer}) are drawn later at the tail of the level
 * render and veil the clouds together with everything else in blizzard conditions.</p>
 *
 * <p>Only Overworld gameplay levels are handled (normal worlds and Snow worlds); the
 * title-screen menu world (loading or active), other dimensions and underwater views keep
 * vanilla clouds. All GL state is restored in a finally block.</p>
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
    /**
     * Dome elevation bands (radians) from just below the horizon up to the zenith. Denser near
     * the horizon where the wide haze alpha ramp runs.
     */
    private static final float[] ELEVATIONS = {
            -0.02f, 0.0f, 0.05f, 0.10f, 0.16f, 0.23f, 0.31f, 0.40f, 0.50f,
            AtmosphereSky.CLOUD_HAZE_END_ELEVATION, 0.68f, 0.82f, 1.00f, 1.24f,
            (float) (Math.PI / 2.0d)};
    /** Cap on ray-to-cloud-plane distance for UV projection near the horizon. */
    private static final float MAX_UV_RAY_DISTANCE = 6000.0f;

    private static final int SEGMENTS = 40;
    private static final int SEGMENT_COLS = SEGMENTS + 1;
    private static final float[] COS = new float[SEGMENT_COLS];
    private static final float[] SIN = new float[SEGMENT_COLS];

    private static final float TIER_MEDIUM = 1.0f / 3.0f;
    private static final float TIER_HEAVY = 2.0f / 3.0f;

    /**
     * One compositing layer of a cloud deck: a world tile size in blocks, a rotation of the
     * planar world projection (radians), the layer alpha scale and a drift-speed multiplier.
     * The three deck layers use unrelated periods, rotations and drift speeds so the
     * composited sky never repeats in a visible grid.
     */
    private record CloudLayer(float tileBlocks, float rotationRadians, float alphaScale,
                              float driftScale) {
    }

    /** Three rotated, differently scaled and differently drifting layers for every deck. */
    private static final CloudLayer[] DECK_LAYERS = {
            new CloudLayer(3180.0f, 1.97f, 0.58f, 1.16f),
            new CloudLayer(1860.0f, 0.86f, 0.72f, 0.82f),
            new CloudLayer(1080.0f, 0.00f, 0.86f, 1.00f),
    };
    /** Two low, fast, ragged layers for stratus fractus / pannus scud. */
    private static final CloudLayer[] SCUD_LAYERS = {
            new CloudLayer(1310.0f, 1.45f, 0.55f, 1.06f),
            new CloudLayer(720.0f, 0.35f, 0.66f, 1.22f),
    };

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
        if (!Level.OVERWORLD.equals(level.dimension()) || MenuWorldController.menuWorldBackground()) {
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
            // transitions never pop: broken stratus -> thicker stratus -> nimbostratus ->
            // blizzard nimbostratus.
            float drift = BASE_DRIFT_BLOCKS_PER_TICK + STORM_DRIFT_BLOCKS_PER_TICK * h;
            if (h <= TIER_MEDIUM) {
                float t = h / TIER_MEDIUM;
                drawTier(CLOUDS_STRATUS, DECK_LAYERS, CLOUD_BASE_HEIGHT, 1.0f, (1.0f - t) * snow,
                        tint, gameTime, drift, domeRadius, camX, camY, camZ);
                if (t > 0.001f) {
                    drawTier(CLOUDS_MEDIUM, DECK_LAYERS, CLOUD_BASE_HEIGHT, 1.0f, t * snow,
                            tint, gameTime, drift, domeRadius, camX, camY, camZ);
                }
            } else if (h <= TIER_HEAVY) {
                float t = (h - TIER_MEDIUM) / (TIER_HEAVY - TIER_MEDIUM);
                drawTier(CLOUDS_MEDIUM, DECK_LAYERS, CLOUD_BASE_HEIGHT, 1.0f, (1.0f - t) * snow,
                        tint, gameTime, drift, domeRadius, camX, camY, camZ);
                if (t > 0.001f) {
                    drawTier(CLOUDS_HEAVY, DECK_LAYERS, CLOUD_BASE_HEIGHT, 1.0f, t * snow,
                            tint, gameTime, drift, domeRadius, camX, camY, camZ);
                }
            } else {
                float t = (h - TIER_HEAVY) / (1.0f - TIER_HEAVY);
                drawTier(CLOUDS_HEAVY, DECK_LAYERS, CLOUD_BASE_HEIGHT, 1.0f, (1.0f - t) * snow,
                        tint, gameTime, drift, domeRadius, camX, camY, camZ);
                if (t > 0.001f) {
                    drawTier(CLOUDS_BLIZZARD, DECK_LAYERS, CLOUD_BASE_HEIGHT, 1.0f, t * snow,
                            tint, gameTime, drift, domeRadius, camX, camY, camZ);
                }
            }

            // Ragged stratus fractus / pannus scud: darker, lower and faster ragged fragments
            // under the heavy nimbostratus / blizzard deck.
            float scud = smoothstep(0.50f, 0.95f, h);
            if (scud > 0.02f) {
                float scudDrift = SCUD_DRIFT_BLOCKS_PER_TICK
                        + SCUD_STORM_DRIFT_BLOCKS_PER_TICK * h;
                drawTier(CLOUDS_SCUD, SCUD_LAYERS, SCUD_BASE_HEIGHT, 0.90f, scud * snow,
                        tint.scale(0.78f), gameTime, scudDrift, domeRadius, camX, camY, camZ);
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

    /** Draws every rotated/scaled compositing layer of one cloud sheet. */
    private static void drawTier(ResourceLocation texture, CloudLayer[] layers, float altitude,
                                 float radiusFraction, float weight, AtmosphereSky.RGB tint,
                                 double gameTimeTicks, float driftBlocksPerTick,
                                 float domeRadius, double camX, double camY, double camZ) {
        if (weight <= 0.001f) {
            return;
        }
        for (CloudLayer layer : layers) {
            drawDeckLayer(texture, layer, altitude, radiusFraction, weight, tint,
                    gameTimeTicks, driftBlocksPerTick, domeRadius, camX, camY, camZ);
        }
    }

    /**
     * Draws one rotated, world-anchored cloud layer. Planar UVs are projected onto the cloud
     * altitude and rotated by the layer's azimuth so the composite never repeats; vertex alpha
     * fades smoothly to zero toward the horizon over the wide
     * {@link AtmosphereSky#cloudHorizonFade(float)} band, while the color stays the pure cloud
     * tint multiplied onto the sheet (no bright horizon-colored fringe, no horizon line).
     */
    private static void drawDeckLayer(ResourceLocation texture, CloudLayer layer, float altitude,
                                      float radiusFraction, float weight, AtmosphereSky.RGB cloudTint,
                                      double gameTimeTicks, float driftBlocksPerTick,
                                      float domeRadius, double camX, double camY, double camZ) {
        float alphaScale = clamp01(layer.alphaScale()) * clamp01(weight);
        if (alphaScale <= 0.02f) {
            return;
        }
        float layerRadius = domeRadius * radiusFraction;
        float relativeY = Math.max(24.0f, altitude - (float) camY);
        double driftBlocks = gameTimeTicks * (double) (driftBlocksPerTick * layer.driftScale());
        double driftX = driftBlocks * (double) WIND_COS;
        double driftZ = driftBlocks * (double) WIND_SIN;
        double cosRotation = Math.cos((double) layer.rotationRadians());
        double sinRotation = Math.sin((double) layer.rotationRadians());
        double tileBlocks = (double) layer.tileBlocks();

        RenderSystem.setShaderTexture(0, texture);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

        for (int ring = 0; ring + 1 < ELEVATIONS.length; ring++) {
            float elev0 = ELEVATIONS[ring];
            float elev1 = ELEVATIONS[ring + 1];
            float alpha0 = alphaScale * cloudFadeIn(elev0);
            float alpha1 = alphaScale * cloudFadeIn(elev1);
            if (alpha0 <= 0.095f && alpha1 <= 0.095f) {
                continue; // shader discards alpha < 0.1; nothing of this band can be visible
            }
            for (int segment = 0; segment < SEGMENTS; segment++) {
                emitCloudVertex(buffer, elev0, segment, layerRadius, relativeY, camX, camZ,
                        driftX, driftZ, cosRotation, sinRotation, tileBlocks, cloudTint, alpha0);
                emitCloudVertex(buffer, elev0, segment + 1, layerRadius, relativeY, camX, camZ,
                        driftX, driftZ, cosRotation, sinRotation, tileBlocks, cloudTint, alpha0);
                emitCloudVertex(buffer, elev1, segment + 1, layerRadius, relativeY, camX, camZ,
                        driftX, driftZ, cosRotation, sinRotation, tileBlocks, cloudTint, alpha1);
                emitCloudVertex(buffer, elev1, segment, layerRadius, relativeY, camX, camZ,
                        driftX, driftZ, cosRotation, sinRotation, tileBlocks, cloudTint, alpha1);
            }
        }
        BufferUploader.drawWithShader(buffer.end());
    }

    private static void emitCloudVertex(BufferBuilder buffer, float elevation, int segment,
                                        float layerRadius, float relativeY,
                                        double camX, double camZ, double driftX, double driftZ,
                                        double cosRotation, double sinRotation, double tileBlocks,
                                        AtmosphereSky.RGB color, float alpha) {
        double cosElevation = Math.cos((double) elevation);
        double sinElevation = Math.sin((double) elevation);
        double dirX = cosElevation * (double) COS[segment];
        double dirZ = cosElevation * (double) SIN[segment];
        float x = (float) (dirX * (double) layerRadius);
        float y = (float) (sinElevation * (double) layerRadius);
        float z = (float) (dirZ * (double) layerRadius);
        // Ray-to-cloud-plane intersection distance for world-anchored planar UVs, capped near
        // the horizon where the wide alpha ramp already dissolves the layer into the sky.
        float uvDistance = Math.min(relativeY / Math.max((float) sinElevation, 0.02f),
                MAX_UV_RAY_DISTANCE);
        double worldX = camX + dirX * (double) uvDistance + driftX;
        double worldZ = camZ + dirZ * (double) uvDistance + driftZ;
        float u = (float) ((worldX * cosRotation - worldZ * sinRotation) / tileBlocks);
        float v = (float) ((worldX * sinRotation + worldZ * cosRotation) / tileBlocks);
        buffer.vertex(x, y, z)
                .uv(u, v)
                .color(color.r(), color.g(), color.b(), clamp01(alpha))
                .endVertex();
    }

    /** 0 at/below the horizon, rising smoothly to 1 at and above the haze end elevation. */
    private static float cloudFadeIn(float elevation) {
        return 1.0f - AtmosphereSky.cloudHorizonFade(elevation);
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
                        + "snowfall={} cloudType={} scudAlpha={} compositeLayers={} "
                        + "tiles=[{}, {}, {}] rotationsDeg=[{}, {}, {}] hazeFadeDegrees={} "
                        + "driftBlocksPerTick={} cloudTint=({}, {}, {}) horizon=({}, {}, {}) "
                        + "replacesVanillaClouds=true",
                regime, kind, harshness, snowfall,
                managed ? ClientSnowWeather.targetKind().name() : "RAIN_THUNDER_TIERED",
                smoothstep(0.50f, 0.95f, clamp01(harshness)), DECK_LAYERS.length,
                (int) DECK_LAYERS[0].tileBlocks(), (int) DECK_LAYERS[1].tileBlocks(),
                (int) DECK_LAYERS[2].tileBlocks(),
                Math.toDegrees(DECK_LAYERS[0].rotationRadians()),
                Math.toDegrees(DECK_LAYERS[1].rotationRadians()),
                Math.toDegrees(DECK_LAYERS[2].rotationRadians()),
                Math.toDegrees((double) AtmosphereSky.CLOUD_HAZE_END_ELEVATION),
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
