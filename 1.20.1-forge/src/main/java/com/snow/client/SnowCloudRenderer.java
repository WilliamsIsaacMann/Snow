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
import com.snow.core.CloudDrift;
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

import java.util.ArrayList;
import java.util.List;

/**
 * Realistic snow-weather cloud decks replacing vanilla's blocky clouds.
 *
 * <p>Vanilla clouds are cancelled for gameplay overworlds and replaced by camera-centered,
 * world-anchored textured cloud layers using tileable RGBA cloud sheets built from real cloud
 * morphology (see {@code Snow/tools/make_cloud_textures.py}: Worley cellular billows for
 * stratocumulus, smooth wind-drawn altostratus, ragged dark nimbostratus bases and elongated
 * scud shreds - not isotropic random noise):</p>
 *
 * <ul>
 *   <li><b>Clear weather ({@code /snowweather clear}):</b> the sky stays clear blue by day
 *       (full Milky Way at night) but clouds are NOT removed - sparse fair-weather clouds
 *       ({@code clouds_clear.png}, the dense cores of the same broken-stratocumulus field)
 *       keep drifting across the sky. A clear&lt;-&gt;snow transition grows/shrinks the same
 *       cloud clumps (they never pop out in place; they drift past).</li>
 *   <li><b>Plain snow (light snow, harshness 0):</b> broken stratocumulus - cellular clumps in
 *       banks with genuine open sky between them ({@code clouds_stratus.png}).</li>
 *   <li><b>Medium snow (1/3):</b> altostratus veil - a continuous soft gray sheet with broad
 *       rolling billows ({@code clouds_medium.png}).</li>
 *   <li><b>Heavy snow (2/3):</b> nimbostratus - a thicker dark deck with ragged soft cloud-base
 *       billows ({@code clouds_heavy.png}).</li>
 *   <li><b>Blizzard (1):</b> dark turbulent storm nimbostratus deck
 *       ({@code clouds_blizzard.png}) plus low, fast, ragged stratus fractus / pannus shreds
 *       ({@code clouds_scud.png}) stretched along the wind.</li>
 * </ul>
 *
 * <p><b>Real cloud structure, no repeating grid and no random crosshatch:</b> every cloud sheet
 * is wind-structured along its texture U axis (cloud banks, rolls and streaks run along the
 * wind). The renderer composites three copies of each sheet at different world tile scales
 * (3180, 1860 and 1080 blocks), slightly different rotations around the shared wind heading
 * (so the structure stays wind-aligned instead of being rotated into random crosshatch) and
 * different UV offsets; the dome radius (max 3072 blocks) is smaller than the largest tile, so
 * no repeating grid can appear. The scud uses its own two-layer composite.</p>
 *
 * <p><b>Phase-continuous, gentle drift:</b> cloud travel is accumulated incrementally through
 * {@link CloudDrift} (real tick delta times the current speed) instead of multiplying the
 * absolute world age by a speed that changes during weather transitions. The old
 * {@code gameTime * drift(h)} formula slid the whole phase by {@code gameTime * deltaDrift}
 * during a 200-tick transition, making clouds race wildly and then stop. Speeds are gentle:
 * 0.022 blocks/tick in plain snow, rising to only 0.038 blocks/tick in blizzard (about 1.7x
 * plain, slightly above vanilla's 0.03) and 0.032..0.040 for the low scud.</p>
 *
 * <p><b>No horizon line / band (aerial perspective):</b> every sheet has a white-RGB
 * {@code *_mask.png} twin carrying only its coverage alpha. Cloud layers are drawn normally
 * first (alpha fading out toward the horizon over {@link AtmosphereSky#CLOUD_HAZE_END_ELEVATION},
 * ~24 degrees) and then the mask pass draws the same wind-aligned coverage in the exact
 * horizon/fog color with alpha rising toward the horizon ({@link AtmosphereSky#cloudHorizonFade}).
 * Distant clouds therefore dissolve into haze color while still covering the sky - they never
 * vanish into a cloud-free band, and no bright horizon-colored fringe or horizon-parallel edge
 * can appear at day or night. Combined with the sky dome and terrain fog sharing that same
 * horizon color and stars being extinguished toward the horizon
 * ({@link AtmosphereSky#starHorizonExtinction}), the low sky blends smoothly into the fogged
 * terrain.</p>
 *
 * <p>Weather transitions crossfade adjacent real cloud types by their weather harshness while
 * keeping a cloud deck present the whole time (weights in the light tier always sum to 1),
 * so {@code /snowweather clear} thins the same drifting clumps to sparse fair-weather clouds
 * instead of deleting them. Only Overworld gameplay levels are handled (normal worlds and
 * Snow worlds); the title-screen menu world (loading or active), other dimensions,
 * underwater views and clear normal overworlds keep their previous vanilla/cloudless
 * behaviour. All GL state is restored in a finally block.</p>
 */
public final class SnowCloudRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final ResourceLocation CLOUDS_CLEAR =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_clear.png");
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
    private static final ResourceLocation CLOUDS_CLEAR_MASK =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_clear_mask.png");
    private static final ResourceLocation CLOUDS_STRATUS_MASK =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_stratus_mask.png");
    private static final ResourceLocation CLOUDS_MEDIUM_MASK =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_medium_mask.png");
    private static final ResourceLocation CLOUDS_HEAVY_MASK =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_heavy_mask.png");
    private static final ResourceLocation CLOUDS_BLIZZARD_MASK =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_blizzard_mask.png");
    private static final ResourceLocation CLOUDS_SCUD_MASK =
            new ResourceLocation(Constants.MODID, "textures/environment/clouds_scud_mask.png");

    /**
     * Cloud deck altitudes in world blocks (above the terrain and trees). Each compositing
     * layer offsets its own altitude inside the deck (see {@link CloudLayer#altitudeOffsetBlocks}),
     * so every cloud is a flat 2D sheet on its own altitude plane; stacking the 2D sheets at
     * different heights gives the cloud deck real depth/parallax instead of one flat wall.
     */
    private static final float CLOUD_BASE_HEIGHT = 200.0f;
    private static final float SCUD_BASE_HEIGHT = 170.0f;
    /** Shared wind direction (radians in the X/Z plane); texture U runs along the wind. */
    private static final float WIND_ANGLE_RADIANS = 0.60f;
    private static final float WIND_COS = (float) Math.cos(WIND_ANGLE_RADIANS);
    private static final float WIND_SIN = (float) Math.sin(WIND_ANGLE_RADIANS);
    /**
     * Gentle cloud speeds in blocks per tick: plain snow 0.022 (about vanilla's 0.03), rising
     * only to 0.038 in blizzard (~1.7x plain instead of the old 0.088 = 3.1x plain). With the
     * phase-continuous {@link CloudDrift} accumulator transitions change only the slope.
     */
    private static final float BASE_DRIFT_BLOCKS_PER_TICK = 0.022f;
    private static final float STORM_DRIFT_BLOCKS_PER_TICK = 0.016f;
    private static final float SCUD_DRIFT_BLOCKS_PER_TICK = 0.032f;
    private static final float SCUD_STORM_DRIFT_BLOCKS_PER_TICK = 0.008f;
    /** Dome radius fraction of the projection far plane (always inside it) and hard cap. */
    private static final float DOME_RADIUS_FRACTION = 0.92f;
    private static final float MAX_DOME_RADIUS = 3072.0f;
    /**
     * Dome elevation bands (radians) from just below the horizon up to the zenith. Denser near
     * the horizon where the haze fade alpha ramp runs.
     */
    private static final float[] ELEVATIONS = {
            -0.02f, 0.0f, 0.05f, 0.11f, 0.19f, 0.29f,
            AtmosphereSky.CLOUD_HAZE_END_ELEVATION, 0.60f, 0.86f, 1.20f,
            (float) (Math.PI / 2.0d)};
    /** Cap on ray-to-cloud-plane distance for UV projection near the horizon. */
    private static final float MAX_UV_RAY_DISTANCE = 6000.0f;

    private static final int SEGMENTS = 28;
    private static final int SEGMENT_COLS = SEGMENTS + 1;
    private static final float[] COS = new float[SEGMENT_COLS];
    private static final float[] SIN = new float[SEGMENT_COLS];
    /** Precomputed elevation tables (same for every layer, both passes and every frame). */
    private static final int ELEVATION_COUNT = ELEVATIONS.length;
    private static final float[] ELEV_COS = new float[ELEVATION_COUNT];
    private static final float[] ELEV_SIN = new float[ELEVATION_COUNT];
    private static final float[] PROFILE_NORMAL = new float[ELEVATION_COUNT];
    private static final float[] PROFILE_HAZE = new float[ELEVATION_COUNT];
    private static final int CLOUD_VERTEX_COUNT = ELEVATION_COUNT * SEGMENT_COLS;
    // Unique per-layer vertex table: every elevation/segment vertex is computed once per
    // layer draw and then referenced by all quads that share it (no per-corner trig/division).
    private static final float[] CLOUD_X = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_Y = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_Z = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_U = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_V = new float[CLOUD_VERTEX_COUNT];
    private static final float[] ROW_ALPHA = new float[ELEVATION_COUNT];

    private static final float TIER_MEDIUM = 1.0f / 3.0f;
    private static final float TIER_HEAVY = 2.0f / 3.0f;

    /**
     * One compositing layer of a cloud deck: a world tile size in blocks, a rotation of the
     * planar world projection around the shared wind heading (radians), the layer alpha scale,
     * a drift-speed multiplier, fixed UV offsets that decorrelate the overlapping copies, and
     * the altitude offset of this 2D cloud plane above the deck base altitude (blocks). Using
     * a different altitude for each layer makes every cloud sheet a true flat 2D plane at its
     * own height, giving the overlapping sheets real depth and parallax (higher sheets are
     * farther when looking up, lower sheets nearer; flying up/down shifts them relative to
     * each other) instead of all layers sitting on one flat image.
     */
    private static final class CloudLayer {
        final float tileBlocks;
        final float rotationRadians;
        final float alphaScale;
        final float driftScale;
        final float offsetU;
        final float offsetV;
        final float altitudeOffsetBlocks;
        /** Trigonometric rotation constants computed once at class initialization. */
        final double cosRotation;
        final double sinRotation;

        CloudLayer(float tileBlocks, float rotationRadians, float alphaScale, float driftScale,
                   float offsetU, float offsetV, float altitudeOffsetBlocks) {
            this.tileBlocks = tileBlocks;
            this.rotationRadians = rotationRadians;
            this.alphaScale = alphaScale;
            this.driftScale = driftScale;
            this.offsetU = offsetU;
            this.offsetV = offsetV;
            this.altitudeOffsetBlocks = altitudeOffsetBlocks;
            this.cosRotation = Math.cos((double) rotationRadians);
            this.sinRotation = Math.sin((double) rotationRadians);
        }

        float tileBlocks() {
            return tileBlocks;
        }

        float rotationRadians() {
            return rotationRadians;
        }

        float alphaScale() {
            return alphaScale;
        }

        float driftScale() {
            return driftScale;
        }

        float offsetU() {
            return offsetU;
        }

        float offsetV() {
            return offsetV;
        }

        float altitudeOffsetBlocks() {
            return altitudeOffsetBlocks;
        }

        float altitudeAbove(float baseAltitude) {
            return baseAltitude + altitudeOffsetBlocks;
        }
    }

    /**
     * Three wind-aligned, differently scaled and differently drifting layers for every deck.
     * Rotations are all {@code -WIND_ANGLE} plus a small variation so the texture's
     * wind-stretched cloud banks stay aligned with the drift direction and overlap like real
     * layered cloud streets instead of crosshatching at unrelated angles.
     */
    private static final CloudLayer[] DECK_LAYERS = {
            // High/far thin veil (236 blocks), middle (216 blocks), near/lower thick sheet (200).
            new CloudLayer(3180.0f, -WIND_ANGLE_RADIANS + 0.10f, 0.58f, 1.16f, 0.37f, 0.61f, 36.0f),
            new CloudLayer(1860.0f, -WIND_ANGLE_RADIANS - 0.06f, 0.72f, 0.82f, 0.13f, 0.79f, 16.0f),
            new CloudLayer(1080.0f, -WIND_ANGLE_RADIANS + 0.02f, 0.86f, 1.00f, 0.52f, 0.23f, 0.0f),
    };
    /** Two low, ragged, wind-stretched 2D planes for stratus fractus / pannus scud (184/170). */
    private static final CloudLayer[] SCUD_LAYERS = {
            new CloudLayer(1310.0f, -WIND_ANGLE_RADIANS + 0.08f, 0.55f, 1.06f, 0.29f, 0.47f, 14.0f),
            new CloudLayer(720.0f, -WIND_ANGLE_RADIANS - 0.04f, 0.66f, 1.22f, 0.71f, 0.18f, 0.0f),
    };

    /** Phase-continuous wind travel accumulators (render thread only). */
    private static final CloudDrift DECK_DRIFT = new CloudDrift();
    private static final CloudDrift SCUD_DRIFT = new CloudDrift();

    /** One active deck draw: normal sheet + haze-mask twin, layers and compositing weight. */
    private record ActiveDeck(ResourceLocation texture, ResourceLocation mask, CloudLayer[] layers,
                              float altitude, float radiusFraction, float weight, float brightness,
                              double travelBlocks) {
    }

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
        for (int i = 0; i < ELEVATION_COUNT; i++) {
            float elevation = ELEVATIONS[i];
            ELEV_COS[i] = (float) Math.cos((double) elevation);
            ELEV_SIN[i] = (float) Math.sin((double) elevation);
            float haze = AtmosphereSky.cloudHorizonFade(elevation);
            PROFILE_HAZE[i] = haze;
            PROFILE_NORMAL[i] = 1.0f - haze;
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
            boolean managed = ClientSnowWeather.isManaged();
            float snowfall = SnowPalette.snowfall(level, partialTick);
            if (!managed && snowfall <= 0.001f) {
                return true; // normal overworld clear weather keeps its previous cloudless sky
            }
            AtmosphereSky.SkyColors colors = SnowPalette.palette(level, camera, partialTick);
            float harshness = SnowPalette.harshness(level, partialTick);
            // Snow worlds always keep clouds: the clear weather state swaps the full snowing
            // deck for the sparse fair-weather cloud sheet (fewer clumps, same cloud field),
            // and the blend is interpolated over weather transitions.
            float fairWeather = managed ? ClientSnowWeather.fairWeather() : 0.0f;
            drawCloudDeck(level, colors, harshness, fairWeather, partialTick, camX, camY, camZ);
            logIfNeeded(colors, harshness, snowfall, fairWeather);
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
                                      float harshness, float fairWeather, float partialTick,
                                      double camX, double camY, double camZ) {
        float h = clamp01(harshness);
        float fair = clamp01(fairWeather);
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

        // Phase-continuous wind travel: integrate the real tick delta * current speed once
        // per frame; weather transitions (and clear weather) only change the slope.
        float deckDriftRate = BASE_DRIFT_BLOCKS_PER_TICK + STORM_DRIFT_BLOCKS_PER_TICK * h;
        double deckTravel = DECK_DRIFT.advance(gameTime, deckDriftRate);
        float scudDriftRate = SCUD_DRIFT_BLOCKS_PER_TICK + SCUD_STORM_DRIFT_BLOCKS_PER_TICK * h;
        double scudTravel = SCUD_DRIFT.advance(gameTime, scudDriftRate);

        List<ActiveDeck> active = new ArrayList<>(5);
        // Clouds are ALWAYS present in a Snow world (clear weather keeps fewer fair-weather
        // clouds, never an empty sky) and their weights never drop to zero during weather
        // transitions: the same cloud clumps stay in place and keep drifting while weather
        // thins/grows their fringes or crossfades to the next deck type.
        //   - Light tier (harshness 0 .. 1/3): clear weather uses the sparse fair-weather
        //     sheet (dense cores of the SAME broken-stratocumulus field), snowing uses the
        //     fuller stratus sheet; both share DECK_LAYERS/UVs so clear<->snow grows/shrinks
        //     the same clouds without teleporting or popping them.
        //   - Medium / heavy / blizzard: crossfade stratus -> altostratus -> nimbostratus ->
        //     dark blizzard deck as before.
        if (h <= TIER_MEDIUM) {
            AtmosphereSky.CloudSheetWeights w = AtmosphereSky.cloudSheetWeights(fair, h);
            addDeck(active, CLOUDS_CLEAR, CLOUDS_CLEAR_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, w.clearWeight(), 1.0f, deckTravel);
            addDeck(active, CLOUDS_STRATUS, CLOUDS_STRATUS_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, w.stratusWeight(), 1.0f, deckTravel);
            addDeck(active, CLOUDS_MEDIUM, CLOUDS_MEDIUM_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, w.mediumWeight(), 1.0f, deckTravel);
        } else if (h <= TIER_HEAVY) {
            float t = (h - TIER_MEDIUM) / (TIER_HEAVY - TIER_MEDIUM);
            addDeck(active, CLOUDS_MEDIUM, CLOUDS_MEDIUM_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, 1.0f - t, 1.0f, deckTravel);
            addDeck(active, CLOUDS_HEAVY, CLOUDS_HEAVY_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, t, 1.0f, deckTravel);
        } else {
            float t = (h - TIER_HEAVY) / (1.0f - TIER_HEAVY);
            addDeck(active, CLOUDS_HEAVY, CLOUDS_HEAVY_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, 1.0f - t, 1.0f, deckTravel);
            addDeck(active, CLOUDS_BLIZZARD, CLOUDS_BLIZZARD_MASK, DECK_LAYERS,
                    CLOUD_BASE_HEIGHT, 1.0f, t, 1.0f, deckTravel);
        }
        // Ragged stratus fractus / pannus scud: darker, lower ragged shreds under the heavy
        // nimbostratus / blizzard deck.
        float scud = smoothstep(0.50f, 0.95f, h);
        if (scud > 0.02f) {
            addDeck(active, CLOUDS_SCUD, CLOUDS_SCUD_MASK, SCUD_LAYERS, SCUD_BASE_HEIGHT, 0.90f,
                    scud, 0.78f, scudTravel);
        }
        if (active.isEmpty()) {
            return;
        }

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

            // Pass 1: shaded cloud texture with normal tint, alpha fading out toward horizon.
            for (ActiveDeck deck : active) {
                drawDeckPass(deck, false, colors, domeRadius, camX, camY, camZ);
            }
            // Pass 2: aerial-perspective haze mask in the horizon/fog color: the same cloud
            // coverage becomes opaque haze color toward the horizon, so the deck merges into
            // the fogged horizon instead of disappearing into a cloud-free band.
            for (ActiveDeck deck : active) {
                drawDeckPass(deck, true, colors, domeRadius, camX, camY, camZ);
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

    private static void addDeck(List<ActiveDeck> active, ResourceLocation texture,
                                ResourceLocation mask, CloudLayer[] layers, float altitude,
                                float radiusFraction, float weight, float brightness,
                                double travelBlocks) {
        float clampedWeight = clamp01(weight);
        if (clampedWeight <= 0.001f) {
            return;
        }
        active.add(new ActiveDeck(texture, mask, layers, altitude, radiusFraction, clampedWeight,
                brightness, travelBlocks));
    }

    /** Draws every wind-aligned compositing layer of one deck as either normal or haze pass. */
    private static void drawDeckPass(ActiveDeck deck, boolean hazePass,
                                     AtmosphereSky.SkyColors colors, float domeRadius,
                                     double camX, double camY, double camZ) {
        ResourceLocation texture = hazePass ? deck.mask() : deck.texture();
        AtmosphereSky.RGB color = hazePass ? colors.horizon()
                : colors.cloudTint().scale(deck.brightness());
        for (CloudLayer layer : deck.layers()) {
            drawDeckLayer(texture, layer, deck.altitude(), deck.radiusFraction(), deck.weight(),
                    color, deck.travelBlocks(), domeRadius, camX, camY, camZ, hazePass);
        }
    }

    /**
     * Draws one rotated, world-anchored cloud layer. Planar UVs are projected onto the cloud
     * altitude, rotated so texture U runs along the wind, offset per layer and shifted by the
     * phase-continuous accumulated wind travel. Normal passes fade alpha out toward the horizon
     * while the haze pass fades its horizon-colored coverage in over the same elevation band.
     */
    private static void drawDeckLayer(ResourceLocation texture, CloudLayer layer, float altitude,
                                      float radiusFraction, float weight,
                                      AtmosphereSky.RGB color, double travelBlocks,
                                      float domeRadius, double camX, double camY, double camZ,
                                      boolean hazePass) {
        float alphaScale = clamp01(layer.alphaScale()) * clamp01(weight);
        if (alphaScale <= 0.02f) {
            return;
        }
        float[] profile = hazePass ? PROFILE_HAZE : PROFILE_NORMAL;
        float layerRadius = domeRadius * radiusFraction;
        // This layer is a flat 2D cloud plane at its own altitude. The planar UV projection
        // uses the layer's altitude (depth/parallax between stacked sheets) while the
        // directional mesh still covers the sky down to the horizon.
        float layerAltitude = layer.altitudeAbove(altitude);
        float relativeY = Math.max(24.0f, layerAltitude - (float) camY);
        double driftBlocks = travelBlocks * (double) layer.driftScale();
        double driftX = driftBlocks * (double) WIND_COS;
        double driftZ = driftBlocks * (double) WIND_SIN;
        double cosRotation = layer.cosRotation;
        double sinRotation = layer.sinRotation;
        double tileBlocks = (double) layer.tileBlocks();
        float offsetU = layer.offsetU();
        float offsetV = layer.offsetV();
        float red = color.r();
        float green = color.g();
        float blue = color.b();

        // Fill the per-layer unique vertex table and per-elevation row alphas once: every quad
        // corner below reuses these values, so there is no per-corner sin/cos/atan/division.
        for (int elevationIndex = 0; elevationIndex < ELEVATION_COUNT; elevationIndex++) {
            float rawAlpha = alphaScale * profile[elevationIndex];
            ROW_ALPHA[elevationIndex] = clamp01(rawAlpha);
            double cosElevation = ELEV_COS[elevationIndex];
            double sinElevation = ELEV_SIN[elevationIndex];
            float uvDistance = Math.min(relativeY / Math.max(ELEV_SIN[elevationIndex], 0.02f),
                    MAX_UV_RAY_DISTANCE);
            int row = elevationIndex * SEGMENT_COLS;
            for (int segment = 0; segment < SEGMENT_COLS; segment++) {
                double dirX = cosElevation * (double) COS[segment];
                double dirZ = cosElevation * (double) SIN[segment];
                int index = row + segment;
                CLOUD_X[index] = (float) (dirX * (double) layerRadius);
                CLOUD_Y[index] = (float) (sinElevation * (double) layerRadius);
                CLOUD_Z[index] = (float) (dirZ * (double) layerRadius);
                // Ray-to-cloud-plane intersection distance for world-anchored planar UVs,
                // capped near the horizon where the haze already dissolves the layer.
                double worldX = camX + dirX * (double) uvDistance + driftX;
                double worldZ = camZ + dirZ * (double) uvDistance + driftZ;
                CLOUD_U[index] = (float) ((worldX * cosRotation - worldZ * sinRotation)
                        / tileBlocks) + offsetU;
                CLOUD_V[index] = (float) ((worldX * sinRotation + worldZ * cosRotation)
                        / tileBlocks) + offsetV;
            }
        }

        RenderSystem.setShaderTexture(0, texture);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

        for (int ring = 0; ring + 1 < ELEVATION_COUNT; ring++) {
            float rawAlpha0 = alphaScale * profile[ring];
            float rawAlpha1 = alphaScale * profile[ring + 1];
            if (rawAlpha0 <= 0.095f && rawAlpha1 <= 0.095f) {
                continue; // shader discards alpha < 0.1; nothing of this band can be visible
            }
            float alpha0 = ROW_ALPHA[ring];
            float alpha1 = ROW_ALPHA[ring + 1];
            int row0 = ring * SEGMENT_COLS;
            int row1 = (ring + 1) * SEGMENT_COLS;
            for (int segment = 0; segment < SEGMENTS; segment++) {
                int inner0 = row0 + segment;
                int inner1 = inner0 + 1;
                int outer1 = row1 + segment + 1;
                int outer0 = row1 + segment;
                emitCloudVertex(buffer, inner0, red, green, blue, alpha0);
                emitCloudVertex(buffer, inner1, red, green, blue, alpha0);
                emitCloudVertex(buffer, outer1, red, green, blue, alpha1);
                emitCloudVertex(buffer, outer0, red, green, blue, alpha1);
            }
        }
        BufferUploader.drawWithShader(buffer.end());
    }

    private static void emitCloudVertex(BufferBuilder buffer, int index, float red, float green,
                                        float blue, float alpha) {
        buffer.vertex(CLOUD_X[index], CLOUD_Y[index], CLOUD_Z[index])
                .uv(CLOUD_U[index], CLOUD_V[index])
                .color(red, green, blue, alpha)
                .endVertex();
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
                                    float snowfall, float fairWeather) {
        boolean managed = ClientSnowWeather.isManaged();
        String regime = managed ? "snow-world" : "normal-overworld";
        String kind = managed ? ClientSnowWeather.targetKind().name() : "normal";
        if (activationLogged && lastLoggedManaged == managed && kind.equals(lastLoggedKind)) {
            return;
        }
        activationLogged = true;
        lastLoggedManaged = managed;
        lastLoggedKind = kind;
        float h = clamp01(harshness);
        String sheet = clamp01(fairWeather) > 0.999f ? "FAIR_WEATHER_SPARSE"
                : clamp01(fairWeather) < 0.001f ? "SNOW_DECK" : "CLEAR_TO_SNOW_BLEND";
        LOGGER.info("[snow] realistic cloud deck active: regime={} kind={} harshness={} "
                        + "snowfall={} fairWeather={} cloudSheet={} cloudType={} scudAlpha={} "
                        + "compositeLayers={} tiles=[{}, {}, {}] windAligned=true "
                        + "rotationsDeg=[{}, {}, {}] hazeFadeDegrees={} horizonHazeCoverage=true "
                        + "cloudsAlwaysPresent=true driftPhaseContinuous=true "
                        + "elevationBands={} segments={} cachedLayerRotations=true "
                        + "precomputedVertexTable=true cloudGeometry=2D_PLANAR_SHEETS "
                        + "multiAltitudeDepth=true deckAltitudes=[{}, {}, {}] "
                        + "scudAltitudes=[{}, {}] "
                        + "driftBlocksPerTick={} scudDriftBlocksPerTick={} "
                        + "cloudTint=({}, {}, {}) horizon=({}, {}, {}) replacesVanillaClouds=true",
                regime, kind, harshness, snowfall, fairWeather, sheet,
                managed ? ClientSnowWeather.targetKind().name() : "RAIN_THUNDER_TIERED",
                smoothstep(0.50f, 0.95f, h), DECK_LAYERS.length,
                (int) DECK_LAYERS[0].tileBlocks(), (int) DECK_LAYERS[1].tileBlocks(),
                (int) DECK_LAYERS[2].tileBlocks(),
                Math.toDegrees(DECK_LAYERS[0].rotationRadians()),
                Math.toDegrees(DECK_LAYERS[1].rotationRadians()),
                Math.toDegrees(DECK_LAYERS[2].rotationRadians()),
                Math.toDegrees((double) AtmosphereSky.CLOUD_HAZE_END_ELEVATION),
                ELEVATION_COUNT - 1, SEGMENTS,
                DECK_LAYERS[0].altitudeAbove(CLOUD_BASE_HEIGHT),
                DECK_LAYERS[1].altitudeAbove(CLOUD_BASE_HEIGHT),
                DECK_LAYERS[2].altitudeAbove(CLOUD_BASE_HEIGHT),
                SCUD_LAYERS[0].altitudeAbove(SCUD_BASE_HEIGHT),
                SCUD_LAYERS[1].altitudeAbove(SCUD_BASE_HEIGHT),
                BASE_DRIFT_BLOCKS_PER_TICK + STORM_DRIFT_BLOCKS_PER_TICK * h,
                SCUD_DRIFT_BLOCKS_PER_TICK + SCUD_STORM_DRIFT_BLOCKS_PER_TICK * h,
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
