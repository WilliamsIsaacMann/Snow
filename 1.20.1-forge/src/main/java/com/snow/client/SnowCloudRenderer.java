package com.snow.client;

import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.core.AtmosphereSky;
import com.snow.core.CloudDrift;
import com.snow.core.CloudRenderMode;
import com.snow.core.CloudVolume;
import com.snow.core.FrameProfile;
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
import java.util.Locale;

/**
 * Smooth, realistic snow-weather cloud decks replacing vanilla's blocky clouds.
 *
 * <p>Vanilla clouds are cancelled for gameplay overworlds and replaced by world-anchored
 * textured cloud layers using smooth tileable RGBA cloud sheets built from realistic cloud
 * morphology (see {@code Snow/tools/make_cloud_textures.py}: domain-warped wind-stretched cloud
 * banks with heavily blurred soft billows, smooth stratocumulus, altostratus, nimbostratus,
 * blizzard and scud sheets - no hard cellular grid and no scattered speckles):</p>
 *
 * <ul>
 *   <li><b>Clear weather ({@code /snowweather clear}):</b> the sky stays clear blue by day
 *       (full Milky Way at night) but sparse fair-weather clouds ({@code clouds_clear.png},
 *       the dense cores of the same smooth broken-stratocumulus field) keep drifting across
 *       the sky. A clear&lt;-&gt;snow transition grows/shrinks the same cloud clumps.</li>
 *   <li><b>Plain snow (light snow, harshness 0):</b> broken stratocumulus banks
 *       ({@code clouds_stratus.png}) with genuine open sky between them.</li>
 *   <li><b>Medium snow (1/3):</b> smooth altostratus veil ({@code clouds_medium.png}).</li>
 *   <li><b>Heavy snow (2/3):</b> soft dark nimbostratus deck ({@code clouds_heavy.png}).</li>
 *   <li><b>Blizzard (1):</b> smooth wind-streaked storm deck
 *       ({@code clouds_blizzard.png}) plus low soft scud shreds ({@code clouds_scud.png}).</li>
 * </ul>
 *
 * <p><b>Cloud mode (default 3D with depth, selectable in Video Settings):</b> {@link
 * com.snow.client.SnowVideoSettings} adds a <em>Snow clouds: 3D / 2D</em> button to vanilla
 * Video Settings, persisted in {@code config/snow-client.json} ({@code cloudMode}) and read
 * through {@link SnowClientConfig}. In <b>3D mode</b> (round 26) the whole sky between
 * {@link CloudVolume#DECK_MIN_ALTITUDE} and {@link CloudVolume#DECK_MAX_ALTITUDE} (158..298
 * blocks) is ONE continuous raymarched cloud volume per active deck, not fixed-height slabs:
 * the fragment shader intersects every view ray with that altitude range and takes
 * {@link CloudVolume#VOLUME_STEPS} samples. The cloud sheet's alpha and baked luminance decide
 * how much cloud exists at each location ({@link CloudVolume#shape}): thin locations stay a
 * light, short wispy veil near the middle altitude, while dense bright cores grow much
 * thicker and extend both downward and upward ({@link CloudVolume#baseAltitude} /
 * {@link CloudVolume#thicknessBlocks}) - real sky-wide cloud cover with strong thin-versus-thick
 * height variation. Height-dependent wind shear and cross-wind warp sample different structure
 * at every altitude; a smooth vertical density profile, Beer-Lambert extinction, shaded cool
 * underside and bright top make the mass visibly volumetric from below. Horizon haze is merged
 * into the same fragment pass, and each deck is a single draw call (scud uses its own low
 * 132..210 volume). In <b>2D mode</b> the same shader branches on {@code Volume3D < 0.5} and
 * draws the accepted flat multi-altitude planes (normal + mask passes). Both modes share the
 * smooth sheets, drift and weather crossfades. Every UV is computed per fragment on a static
 * unit-direction dome VBO - no per-frame CPU vertex generation, no coarse polygon UV
 * projection, so edges stay smooth and the clouds never read as blocky.</p>
 *
 * <p><b>Texture structure, no repeating grid:</b> each sheet is wind-structured along its
 * texture U axis. In 3D mode the main deck uses one world-anchored tile of 2000 blocks (larger
 * than the reachable dome radius min(3072, 0.92 * renderDistanceChunks * 64) = 1884 blocks at
 * 32 chunks, so the volume never repeats inside the visible dome); scud uses a 900-block tile
 * correlated with its own low range. In 2D mode the accepted composite still uses the three
 * flat deck planes at 282/240/200 blocks (tiles 3400/2200/1400) and two scud planes at
 * 180/166 blocks (tiles 1300/800).</p>
 *
 * <p><b>No horizon line / band (aerial perspective):</b> the 3D volume fades its cloud color
 * into the exact horizon/fog color near the horizon ({@link AtmosphereSky#CLOUD_HAZE_END_ELEVATION},
 * ~24 degrees) inside the same raymarch pass, so distant clouds dissolve into haze while still
 * covering the sky and no cloud-free band or bright fringe appears. In 2D mode each sheet still
 * has a white-RGB {@code *_mask.png} twin drawn in horizon color with alpha rising toward the
 * horizon ({@link AtmosphereSky#cloudHorizonFade}).</p>
 *
 * <p><b>Phase-continuous, gentle drift:</b> cloud travel is accumulated incrementally through
 * {@link CloudDrift} (real tick delta times current speed) instead of multiplying absolute
 * world age by a speed that changes during transitions. Speeds stay gentle: 0.022 blocks/tick
 * in plain snow, 0.038 in blizzard, 0.032..0.040 for scud.</p>
 *
 * <p><b>No horizon line / band (aerial perspective):</b> every sheet has a white-RGB
 * {@code *_mask.png} twin carrying only the coverage alpha. Cloud layers are drawn normally
 * first (alpha fading out toward the horizon over {@link AtmosphereSky#CLOUD_HAZE_END_ELEVATION},
 * ~24 degrees) and then the mask pass draws the same coverage in the exact horizon/fog color
 * with alpha rising toward the horizon ({@link AtmosphereSky#cloudHorizonFade}). Distant
 * clouds dissolve into haze color while still covering the sky, so no cloud-free band or
 * bright fringe appears. The shader computes the same fade per fragment from the ray's
 * elevation angle.</p>
 *
 * <p>Weather transitions crossfade adjacent cloud types by harshness while always keeping a
 * cloud deck present. Only Overworld gameplay levels are handled; the title-screen menu world,
 * other dimensions, underwater views and clear normal overworlds keep vanilla/cloudless
 * behaviour. If the cloud shader is unavailable (failed to load), the renderer automatically
 * falls back to the previous CPU flat-plane path so clouds never disappear. All GL state is
 * restored in a finally block.</p>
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

    /** Cloud deck altitudes in world blocks (above terrain and trees). */
    private static final float CLOUD_BASE_HEIGHT = 200.0f;
    private static final float SCUD_BASE_HEIGHT = 166.0f;
    /** Shared wind direction (radians in the X/Z plane); texture U runs along the wind. */
    private static final float WIND_ANGLE_RADIANS = 0.60f;
    private static final float WIND_COS = (float) Math.cos(WIND_ANGLE_RADIANS);
    private static final float WIND_SIN = (float) Math.sin(WIND_ANGLE_RADIANS);
    private static final float BASE_DRIFT_BLOCKS_PER_TICK = 0.022f;
    private static final float STORM_DRIFT_BLOCKS_PER_TICK = 0.016f;
    private static final float SCUD_DRIFT_BLOCKS_PER_TICK = 0.032f;
    private static final float SCUD_STORM_DRIFT_BLOCKS_PER_TICK = 0.008f;
    /** Dome radius fraction of the projection far plane (always inside it) and hard cap. */
    private static final float DOME_RADIUS_FRACTION = 0.92f;
    private static final float MAX_DOME_RADIUS = 3072.0f;
    /** Cap on ray-to-cloud-plane distance for UV projection near the horizon. */
    private static final float MAX_UV_RAY_DISTANCE = 6000.0f;

    /**
     * Dense static dome directions for the GPU cloud shader: one camera-centered unit direction
     * per row/segment. The fragment shader normalizes the interpolated direction per pixel, so
     * 18 non-uniform elevation bands (dense near the horizon haze ramp) x 40 segments makes
     * every ray exact and completely smooth regardless of screen resolution.
     */
    private static final int DOME_SEGMENTS = 40;
    private static final int DOME_SEGMENT_COLS = DOME_SEGMENTS + 1;
    private static final float[] DOME_ELEVATIONS = {
            -0.06f, -0.02f, 0.0f, 0.035f, 0.07f, 0.11f, 0.16f, 0.22f, 0.29f, 0.36f,
            AtmosphereSky.CLOUD_HAZE_END_ELEVATION, 0.50f, 0.60f, 0.73f, 0.88f, 1.05f,
            1.25f, 1.48f, (float) (Math.PI / 2.0d)};
    private static final int DOME_ROW_COUNT = DOME_ELEVATIONS.length;
    private static final int DOME_VERTEX_COUNT = DOME_ROW_COUNT * DOME_SEGMENT_COLS;
    private static final float[] DOME_X = new float[DOME_VERTEX_COUNT];
    private static final float[] DOME_Y = new float[DOME_VERTEX_COUNT];
    private static final float[] DOME_Z = new float[DOME_VERTEX_COUNT];

    /** Legacy CPU fallback mesh tables (same 11-band dome as round 22). */
    private static final float[] ELEVATIONS = {
            -0.02f, 0.0f, 0.05f, 0.11f, 0.19f, 0.29f,
            AtmosphereSky.CLOUD_HAZE_END_ELEVATION, 0.60f, 0.86f, 1.20f,
            (float) (Math.PI / 2.0d)};
    private static final int SEGMENTS = 28;
    private static final int SEGMENT_COLS = SEGMENTS + 1;
    private static final float[] COS = new float[SEGMENT_COLS];
    private static final float[] SIN = new float[SEGMENT_COLS];
    private static final int ELEVATION_COUNT = ELEVATIONS.length;
    private static final float[] ELEV_COS = new float[ELEVATION_COUNT];
    private static final float[] ELEV_SIN = new float[ELEVATION_COUNT];
    private static final float[] PROFILE_NORMAL = new float[ELEVATION_COUNT];
    private static final float[] PROFILE_HAZE = new float[ELEVATION_COUNT];
    private static final int CLOUD_VERTEX_COUNT = ELEVATION_COUNT * SEGMENT_COLS;
    private static final float[] CLOUD_X = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_Y = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_Z = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_U = new float[CLOUD_VERTEX_COUNT];
    private static final float[] CLOUD_V = new float[CLOUD_VERTEX_COUNT];
    private static final float[] ROW_ALPHA = new float[ELEVATION_COUNT];

    private static final float TIER_MEDIUM = 1.0f / 3.0f;
    private static final float TIER_HEAVY = 2.0f / 3.0f;

    /** Static unit-direction cloud dome VBO (POSITION only), uploaded once on render thread. */
    private static VertexBuffer domeBuffer;
    private static boolean domeBufferFailed;

    private static final class CloudLayer {
        final float tileBlocks;
        final float rotationRadians;
        final float alphaScale;
        final float driftScale;
        final float offsetU;
        final float offsetV;
        final float altitudeOffsetBlocks;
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

    private static final CloudLayer[] DECK_LAYERS = {
            new CloudLayer(3400.0f, -WIND_ANGLE_RADIANS + 0.22f, 0.50f, 1.20f, 0.71f, 0.19f, 82.0f),
            new CloudLayer(2200.0f, -WIND_ANGLE_RADIANS - 0.17f, 0.68f, 0.86f, 0.27f, 0.53f, 40.0f),
            new CloudLayer(1400.0f, -WIND_ANGLE_RADIANS + 0.04f, 0.90f, 1.00f, 0.58f, 0.79f, 0.0f),
    };
    private static final CloudLayer[] SCUD_LAYERS = {
            new CloudLayer(1300.0f, -WIND_ANGLE_RADIANS + 0.14f, 0.55f, 1.06f, 0.29f, 0.47f, 14.0f),
            new CloudLayer(800.0f, -WIND_ANGLE_RADIANS - 0.08f, 0.66f, 1.22f, 0.71f, 0.18f, 0.0f),
    };

    private static final CloudDrift DECK_DRIFT = new CloudDrift();
    private static final CloudDrift SCUD_DRIFT = new CloudDrift();

    private record ActiveDeck(ResourceLocation texture, ResourceLocation mask, CloudLayer[] layers,
                              float altitude, float radiusFraction, float weight, float brightness,
                              double travelBlocks, boolean scud) {
    }

    private static boolean activationLogged;
    private static boolean lastLoggedManaged;
    private static String lastLoggedKind = "";
    private static CloudRenderMode lastLoggedMode = CloudRenderMode.DEFAULT;
    private static boolean lastLoggedShaderPath;
    private static boolean legacyFallbackLogged;
    private static boolean errorLogged;

    static {
        for (int i = 0; i < DOME_ROW_COUNT; i++) {
            double elevation = (double) DOME_ELEVATIONS[i];
            double cosElevation = Math.cos(elevation);
            double sinElevation = Math.sin(elevation);
            int row = i * DOME_SEGMENT_COLS;
            for (int segment = 0; segment < DOME_SEGMENT_COLS; segment++) {
                double angle = Math.PI * 2.0d * (double) segment / (double) DOME_SEGMENTS;
                DOME_X[row + segment] = (float) (cosElevation * Math.cos(angle));
                DOME_Y[row + segment] = (float) sinElevation;
                DOME_Z[row + segment] = (float) (cosElevation * Math.sin(angle));
            }
        }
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
            float fairWeather = managed ? ClientSnowWeather.fairWeather() : 0.0f;
            long cloudStart = FrameProfiler.start();
            try {
                drawCloudDeck(level, colors, harshness, snowfall, fairWeather, partialTick,
                        poseStack, projectionMatrix, camX, camY, camZ);
            } finally {
                FrameProfiler.record(FrameProfile.Stage.CLOUDS, cloudStart);
            }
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
                                      float harshness, float snowfall, float fairWeather,
                                      float partialTick, PoseStack poseStack,
                                      Matrix4f projectionMatrix, double camX, double camY,
                                      double camZ) {
        float h = clamp01(harshness);
        float fair = clamp01(fairWeather);
        int renderDistanceChunks = Math.max(1, Minecraft.getInstance().options.getEffectiveRenderDistance());
        float farPlane = (float) renderDistanceChunks * 16.0f * 4.0f;
        float domeRadius = Math.min(MAX_DOME_RADIUS, farPlane * DOME_RADIUS_FRACTION);
        if (domeRadius < 32.0f) {
            return;
        }
        double gameTime = (double) level.getGameTime() + (double) partialTick;
        float deckDriftRate = BASE_DRIFT_BLOCKS_PER_TICK + STORM_DRIFT_BLOCKS_PER_TICK * h;
        double deckTravel = DECK_DRIFT.advance(gameTime, deckDriftRate);
        float scudDriftRate = SCUD_DRIFT_BLOCKS_PER_TICK + SCUD_STORM_DRIFT_BLOCKS_PER_TICK * h;
        double scudTravel = SCUD_DRIFT.advance(gameTime, scudDriftRate);

        List<ActiveDeck> active = new ArrayList<>(5);
        if (h <= TIER_MEDIUM) {
            AtmosphereSky.CloudSheetWeights w = AtmosphereSky.cloudSheetWeights(fair, h);
            addDeck(active, CLOUDS_CLEAR, CLOUDS_CLEAR_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, w.clearWeight(), 1.0f, deckTravel, false);
            addDeck(active, CLOUDS_STRATUS, CLOUDS_STRATUS_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, w.stratusWeight(), 1.0f, deckTravel, false);
            addDeck(active, CLOUDS_MEDIUM, CLOUDS_MEDIUM_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, w.mediumWeight(), 1.0f, deckTravel, false);
        } else if (h <= TIER_HEAVY) {
            float t = (h - TIER_MEDIUM) / (TIER_HEAVY - TIER_MEDIUM);
            addDeck(active, CLOUDS_MEDIUM, CLOUDS_MEDIUM_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, 1.0f - t, 1.0f, deckTravel, false);
            addDeck(active, CLOUDS_HEAVY, CLOUDS_HEAVY_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, t, 1.0f, deckTravel, false);
        } else {
            float t = (h - TIER_HEAVY) / (1.0f - TIER_HEAVY);
            addDeck(active, CLOUDS_HEAVY, CLOUDS_HEAVY_MASK, DECK_LAYERS, CLOUD_BASE_HEIGHT,
                    1.0f, 1.0f - t, 1.0f, deckTravel, false);
            addDeck(active, CLOUDS_BLIZZARD, CLOUDS_BLIZZARD_MASK, DECK_LAYERS,
                    CLOUD_BASE_HEIGHT, 1.0f, t, 1.0f, deckTravel, false);
        }
        float scud = smoothstep(0.50f, 0.95f, h);
        if (scud > 0.02f) {
            addDeck(active, CLOUDS_SCUD, CLOUDS_SCUD_MASK, SCUD_LAYERS, SCUD_BASE_HEIGHT, 0.90f,
                    scud, 0.78f, scudTravel, true);
        }
        if (active.isEmpty()) {
            return;
        }

        CloudRenderMode mode = SnowClientConfig.cloudMode();
        ShaderInstance cloudShader = SnowShaders.clouds();
        boolean useShader = cloudShader != null && ensureDomeBuffer();
        logIfNeeded(colors, harshness, snowfall, fairWeather, mode, useShader);
        if (!useShader && !legacyFallbackLogged) {
            legacyFallbackLogged = true;
            LOGGER.warn("[snow] snow:clouds shader/dome unavailable - falling back to the "
                    + "legacy flat-plane cloud path this session");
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

            if (useShader) {
                RenderSystem.setShader(() -> cloudShader);
                domeBuffer.bind();
                long drawStart = FrameProfiler.start();
                try {
                    if (CloudVolume.isThreeD(mode)) {
                        // One continuous sky-wide volume draw per active deck: the shader
                        // raymarches the whole altitude range and merges horizon haze into the
                        // same pass (replaces the old per-layer / normal+haze slice draws).
                        for (ActiveDeck deck : active) {
                            drawDeckVolumeShader(cloudShader, deck, colors, poseStack,
                                    projectionMatrix, domeRadius, camX, camY, camZ);
                        }
                    } else {
                        // Accepted 2D mode: flat multi-altitude sheets, normal + haze passes.
                        for (ActiveDeck deck : active) {
                            drawDeckPass2DShader(cloudShader, deck, false, colors, poseStack,
                                    projectionMatrix, domeRadius, camX, camY, camZ);
                        }
                        for (ActiveDeck deck : active) {
                            drawDeckPass2DShader(cloudShader, deck, true, colors, poseStack,
                                    projectionMatrix, domeRadius, camX, camY, camZ);
                        }
                    }
                } finally {
                    FrameProfiler.record(FrameProfile.Stage.CLOUD_DRAW, drawStart);
                    VertexBuffer.unbind();
                }
            } else {
                RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
                long drawStart = FrameProfiler.start();
                try {
                    for (ActiveDeck deck : active) {
                        drawDeckPassLegacy(deck, false, colors, domeRadius, camX, camY, camZ);
                    }
                    for (ActiveDeck deck : active) {
                        drawDeckPassLegacy(deck, true, colors, domeRadius, camX, camY, camZ);
                    }
                } finally {
                    FrameProfiler.record(FrameProfile.Stage.CLOUD_DRAW, drawStart);
                }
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
                                double travelBlocks, boolean scud) {
        float clampedWeight = clamp01(weight);
        if (clampedWeight <= 0.001f) {
            return;
        }
        active.add(new ActiveDeck(texture, mask, layers, altitude, radiusFraction, clampedWeight,
                brightness, travelBlocks, scud));
    }

    // ---------------------------------------------------------------------------------------
    // GPU cloud path (default continuous 3D volume, plus accepted flat 2D sheets)
    // ---------------------------------------------------------------------------------------

    /**
     * Uploads the static unit-direction dome VBO once. Every frame, deck, layer and pass reuses
     * it through the {@code snow:clouds} shader with different uniforms - zero per-frame vertex
     * generation and zero buffer uploads.
     */
    private static boolean ensureDomeBuffer() {
        if (domeBuffer != null && !domeBuffer.isInvalid()) {
            return true;
        }
        if (domeBufferFailed) {
            return false;
        }
        try {
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            for (int row = 0; row + 1 < DOME_ROW_COUNT; row++) {
                int row0 = row * DOME_SEGMENT_COLS;
                int row1 = (row + 1) * DOME_SEGMENT_COLS;
                for (int segment = 0; segment < DOME_SEGMENTS; segment++) {
                    emitDomeVertex(buffer, row0 + segment);
                    emitDomeVertex(buffer, row0 + segment + 1);
                    emitDomeVertex(buffer, row1 + segment + 1);
                    emitDomeVertex(buffer, row1 + segment);
                }
            }
            VertexBuffer newBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            try {
                newBuffer.bind();
                newBuffer.upload(buffer.end());
            } finally {
                VertexBuffer.unbind();
            }
            domeBuffer = newBuffer;
            LOGGER.info("[snow] static cloud dome uploaded once: vertices={} ({} elevation rows "
                            + "x {} segments) mode=STATIC_GPU_BUFFER perFrameCloudMeshBuilds=0",
                    (DOME_ROW_COUNT - 1) * DOME_SEGMENTS * 4, DOME_ROW_COUNT - 1,
                    DOME_SEGMENTS);
            return true;
        } catch (Throwable failure) {
            domeBufferFailed = true;
            LOGGER.error("[snow] static cloud dome upload failed - legacy cloud fallback active",
                    failure);
            return false;
        }
    }

    private static void emitDomeVertex(BufferBuilder buffer, int index) {
        buffer.vertex(DOME_X[index], DOME_Y[index], DOME_Z[index]).endVertex();
    }

    /**
     * Draws one deck as a single continuous raymarched 3D cloud volume spanning the whole sky
     * altitude range. The texture's alpha/luminance decides thin, light cloud versus thick,
     * heavy cloud towers with real height variation; wind shear/warp evolve the structure with
     * altitude; horizon haze is merged inside the same fragment pass.
     */
    private static void drawDeckVolumeShader(ShaderInstance shader, ActiveDeck deck,
                                             AtmosphereSky.SkyColors colors, PoseStack poseStack,
                                             Matrix4f projectionMatrix, float domeRadius,
                                             double camX, double camY, double camZ) {
        boolean scud = deck.scud();
        // The near layer supplies the volume's rotation, UV offset and drift speed; the volume
        // itself uses one world-anchored texture tile for the whole sky field.
        CloudLayer baseLayer = scud ? SCUD_LAYERS[1] : DECK_LAYERS[2];
        float minAltitude = CloudVolume.minAltitude(CloudRenderMode.THREE_D, scud);
        float maxAltitude = CloudVolume.maxAltitude(CloudRenderMode.THREE_D, scud);
        float tileBlocks = CloudVolume.volumeTileBlocks(CloudRenderMode.THREE_D, scud);
        double driftBlocks = deck.travelBlocks() * (double) baseLayer.driftScale();
        double driftX = driftBlocks * (double) WIND_COS;
        double driftZ = driftBlocks * (double) WIND_SIN;
        double cosRotation = baseLayer.cosRotation;
        double sinRotation = baseLayer.sinRotation;
        float uvOffsetU = baseLayer.offsetU()
                + (float) ((driftX * cosRotation - driftZ * sinRotation) / (double) tileBlocks);
        float uvOffsetV = baseLayer.offsetV()
                + (float) ((driftX * sinRotation + driftZ * cosRotation) / (double) tileBlocks);
        AtmosphereSky.RGB color = colors.cloudTint().scale(deck.brightness());
        float alpha = clamp01(deck.weight());

        setFloatUniform(shader, "DomeRadius", domeRadius);
        setVec3Uniform(shader, "CamPos", (float) camX, (float) camY, (float) camZ);
        setVec3Uniform(shader, "HorizonColor", colors.horizon().r(), colors.horizon().g(),
                colors.horizon().b());
        setFloatUniform(shader, "Volume3D", 1.0f);
        setFloatUniform(shader, "VolumeMinAltitude", minAltitude);
        setFloatUniform(shader, "VolumeMaxAltitude", maxAltitude);
        setFloatUniform(shader, "LayerAltitude", 0.0f);
        setFloatUniform(shader, "TileBlocks", tileBlocks);
        setFloatUniform(shader, "RotCos", (float) cosRotation);
        setFloatUniform(shader, "RotSin", (float) sinRotation);
        setFloatUniform(shader, "UvOffsetU", uvOffsetU);
        setFloatUniform(shader, "UvOffsetV", uvOffsetV);
        setVec3Uniform(shader, "CloudColor", color.r(), color.g(), color.b());
        setFloatUniform(shader, "LayerAlpha", alpha);
        setFloatUniform(shader, "HazePass", 0.0f);
        setFloatUniform(shader, "WindDirX", WIND_COS);
        setFloatUniform(shader, "WindDirZ", WIND_SIN);
        setFloatUniform(shader, "VolumeShearBlocks",
                CloudVolume.shearBlocks(CloudRenderMode.THREE_D, scud));
        setFloatUniform(shader, "VolumeWarpBlocks",
                CloudVolume.warpBlocks(CloudRenderMode.THREE_D, scud));

        RenderSystem.setShaderTexture(0, deck.texture());
        Matrix4f pose = poseStack.last().pose();
        FrameProfiler.addCloudDeckDraw();
        FrameProfiler.addCloudDrawCall();
        domeBuffer.drawWithShader(pose, projectionMatrix, shader);
    }

    /**
     * Accepted flat 2D mode: one plane at each layer's own altitude, drawn in a normal pass
     * and a horizon-colored mask pass exactly like the accepted pre-3D multi-altitude sheets.
     */
    private static void drawDeckPass2DShader(ShaderInstance shader, ActiveDeck deck,
                                             boolean hazePass, AtmosphereSky.SkyColors colors,
                                             PoseStack poseStack, Matrix4f projectionMatrix,
                                             float domeRadius, double camX, double camY,
                                             double camZ) {
        ResourceLocation texture = hazePass ? deck.mask() : deck.texture();
        AtmosphereSky.RGB color = hazePass ? colors.horizon()
                : colors.cloudTint().scale(deck.brightness());
        setFloatUniform(shader, "DomeRadius", domeRadius);
        setVec3Uniform(shader, "CamPos", (float) camX, (float) camY, (float) camZ);
        setVec3Uniform(shader, "HorizonColor", colors.horizon().r(), colors.horizon().g(),
                colors.horizon().b());
        setFloatUniform(shader, "Volume3D", 0.0f);
        setFloatUniform(shader, "VolumeMinAltitude", 0.0f);
        setFloatUniform(shader, "VolumeMaxAltitude", 0.0f);
        setFloatUniform(shader, "HazePass", hazePass ? 1.0f : 0.0f);
        setFloatUniform(shader, "WindDirX", WIND_COS);
        setFloatUniform(shader, "WindDirZ", WIND_SIN);
        setFloatUniform(shader, "VolumeShearBlocks", 0.0f);
        setFloatUniform(shader, "VolumeWarpBlocks", 0.0f);
        setVec3Uniform(shader, "CloudColor", color.r(), color.g(), color.b());

        RenderSystem.setShaderTexture(0, texture);
        Matrix4f pose = poseStack.last().pose();
        for (CloudLayer layer : deck.layers()) {
            float alphaScale = clamp01(layer.alphaScale()) * deck.weight();
            if (alphaScale <= 0.02f) {
                continue;
            }
            float altitude = layer.altitudeAbove(deck.altitude());
            double driftBlocks = deck.travelBlocks() * (double) layer.driftScale();
            double driftX = driftBlocks * (double) WIND_COS;
            double driftZ = driftBlocks * (double) WIND_SIN;
            double tileBlocks = (double) layer.tileBlocks();
            double cosRotation = layer.cosRotation;
            double sinRotation = layer.sinRotation;
            float uvOffsetU = layer.offsetU()
                    + (float) ((driftX * cosRotation - driftZ * sinRotation) / tileBlocks);
            float uvOffsetV = layer.offsetV()
                    + (float) ((driftX * sinRotation + driftZ * cosRotation) / tileBlocks);
            setFloatUniform(shader, "LayerAltitude", altitude);
            setFloatUniform(shader, "TileBlocks", (float) tileBlocks);
            setFloatUniform(shader, "RotCos", (float) cosRotation);
            setFloatUniform(shader, "RotSin", (float) sinRotation);
            setFloatUniform(shader, "UvOffsetU", uvOffsetU);
            setFloatUniform(shader, "UvOffsetV", uvOffsetV);
            setFloatUniform(shader, "LayerAlpha", alphaScale);

            FrameProfiler.addCloudDeckDraw();
            FrameProfiler.addCloudDrawCall();
            domeBuffer.drawWithShader(pose, projectionMatrix, shader);
        }
    }

    private static void setFloatUniform(ShaderInstance shader, String name, float value) {
        Uniform uniform = shader.getUniform(name);
        if (uniform != null) {
            uniform.set(value);
        }
    }

    private static void setVec3Uniform(ShaderInstance shader, String name, float x, float y,
                                       float z) {
        Uniform uniform = shader.getUniform(name);
        if (uniform != null) {
            uniform.set(x, y, z);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Legacy CPU fallback path (flat planes, one classic position_tex_color draw per layer)
    // ---------------------------------------------------------------------------------------

    private static void drawDeckPassLegacy(ActiveDeck deck, boolean hazePass,
                                           AtmosphereSky.SkyColors colors, float domeRadius,
                                           double camX, double camY, double camZ) {
        ResourceLocation texture = hazePass ? deck.mask() : deck.texture();
        AtmosphereSky.RGB color = hazePass ? colors.horizon()
                : colors.cloudTint().scale(deck.brightness());
        for (CloudLayer layer : deck.layers()) {
            drawDeckLayerLegacy(texture, layer, deck.altitude(), deck.radiusFraction(), deck.weight(),
                    color, deck.travelBlocks(), domeRadius, camX, camY, camZ, hazePass);
        }
    }

    private static void drawDeckLayerLegacy(ResourceLocation texture, CloudLayer layer,
                                            float altitude, float radiusFraction, float weight,
                                            AtmosphereSky.RGB color, double travelBlocks,
                                            float domeRadius, double camX, double camY, double camZ,
                                            boolean hazePass) {
        float alphaScale = clamp01(layer.alphaScale()) * clamp01(weight);
        if (alphaScale <= 0.02f) {
            return;
        }
        float[] profile = hazePass ? PROFILE_HAZE : PROFILE_NORMAL;
        float layerRadius = domeRadius * radiusFraction;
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
        FrameProfiler.addCloudDeckDraw();
        FrameProfiler.addCloudDrawCall();

        for (int ring = 0; ring + 1 < ELEVATION_COUNT; ring++) {
            float rawAlpha0 = alphaScale * profile[ring];
            float rawAlpha1 = alphaScale * profile[ring + 1];
            if (rawAlpha0 <= 0.095f && rawAlpha1 <= 0.095f) {
                continue;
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
                                    float snowfall, float fairWeather, CloudRenderMode mode,
                                    boolean shaderActive) {
        boolean managed = ClientSnowWeather.isManaged();
        String regime = managed ? "snow-world" : "normal-overworld";
        String kind = managed ? ClientSnowWeather.targetKind().name() : "normal";
        if (activationLogged && lastLoggedManaged == managed && kind.equals(lastLoggedKind)
                && mode == lastLoggedMode && lastLoggedShaderPath == shaderActive) {
            return;
        }
        activationLogged = true;
        lastLoggedManaged = managed;
        lastLoggedKind = kind;
        lastLoggedMode = mode;
        lastLoggedShaderPath = shaderActive;
        float h = clamp01(harshness);
        String sheet = clamp01(fairWeather) > 0.999f ? "FAIR_WEATHER_SPARSE"
                : clamp01(fairWeather) < 0.001f ? "SNOW_DECK" : "CLEAR_TO_SNOW_BLEND";
        String geometry = shaderActive
                ? (CloudVolume.isThreeD(mode) ? "3D_CONTINUOUS_VOLUME_FIELD" : "2D_PLANAR_SHEETS")
                : "2D_PLANAR_SHEETS_LEGACY_FALLBACK";
        int elevationBands = shaderActive ? DOME_ROW_COUNT - 1 : ELEVATION_COUNT - 1;
        int segments = shaderActive ? DOME_SEGMENTS : SEGMENTS;
        String volumeDetails;
        if (shaderActive && CloudVolume.isThreeD(mode)) {
            volumeDetails = String.format(Locale.ROOT,
                    "skyWideContinuousVolume=true raymarchSteps=%d "
                            + "volumeAltitudesDeck=[%.1f, %.1f] "
                            + "volumeAltitudesScud=[%.1f, %.1f] "
                            + "thicknessRangeDeck=[%.1f, %.1f] "
                            + "thicknessRangeScud=[%.1f, %.1f] "
                            + "baseRangeDeck=[%.1f, %.1f] thinToThick=true "
                            + "variableHeightByDensity=true mergedHorizonHaze=true "
                            + "oneVolumePerDeck=true drawCallsSettled=1to2 "
                            + "shearDeck=%.1f warpDeck=%.1f",
                    CloudVolume.VOLUME_STEPS,
                    CloudVolume.DECK_MIN_ALTITUDE, CloudVolume.DECK_MAX_ALTITUDE,
                    CloudVolume.SCUD_MIN_ALTITUDE, CloudVolume.SCUD_MAX_ALTITUDE,
                    CloudVolume.thicknessBlocks(CloudVolume.DECK_MIN_ALTITUDE,
                            CloudVolume.DECK_MAX_ALTITUDE, 0.0f),
                    CloudVolume.thicknessBlocks(CloudVolume.DECK_MIN_ALTITUDE,
                            CloudVolume.DECK_MAX_ALTITUDE, 1.0f),
                    CloudVolume.thicknessBlocks(CloudVolume.SCUD_MIN_ALTITUDE,
                            CloudVolume.SCUD_MAX_ALTITUDE, 0.0f),
                    CloudVolume.thicknessBlocks(CloudVolume.SCUD_MIN_ALTITUDE,
                            CloudVolume.SCUD_MAX_ALTITUDE, 1.0f),
                    CloudVolume.baseAltitude(CloudVolume.DECK_MIN_ALTITUDE,
                            CloudVolume.DECK_MAX_ALTITUDE, 1.0f),
                    CloudVolume.baseAltitude(CloudVolume.DECK_MIN_ALTITUDE,
                            CloudVolume.DECK_MAX_ALTITUDE, 0.0f),
                    CloudVolume.DECK_SHEAR_BLOCKS, CloudVolume.DECK_WARP_BLOCKS);
        } else if (shaderActive) {
            volumeDetails = "flatPlanarLayers=true sliceCountDeck=1 sliceCountScud=1";
        } else {
            volumeDetails = "legacyFlatPlanarLayers=true";
        }
        LOGGER.info("[snow] realistic cloud deck active: regime={} kind={} harshness={} "
                        + "snowfall={} fairWeather={} cloudSheet={} cloudType={} scudAlpha={} "
                        + "compositeLayers={} tiles=[{}, {}, {}] windAligned=true "
                        + "rotationsDeg=[{}, {}, {}] hazeFadeDegrees={} horizonHazeCoverage=true "
                        + "cloudsAlwaysPresent=true driftPhaseContinuous=true "
                        + "cloudMode={} cloudGeometry={} shaderPath={} staticDomeVbo={} "
                        + "perFrameVertexBuilds={} elevationBands={} segments={} "
                        + "cachedLayerRotations=true {} deckAltitudes=[{}, {}, {}] "
                        + "scudAltitudes=[{}, {}] driftBlocksPerTick={} scudDriftBlocksPerTick={} "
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
                mode.name(), geometry, shaderActive, shaderActive, shaderActive ? 0 : 1,
                elevationBands, segments, volumeDetails,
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
