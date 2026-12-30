package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.snow.core.CanopyDrift;
import com.snow.core.CanopySlant;
import com.snow.core.WeatherFog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

/**
 * Client-only volumetric overhead/level snow rendering for the Snow weather system, built
 * exclusively from the vanilla snow-sheet renderer (no weather particles).
 *
 * <p>The canopy uses <b>slanted</b> snow sheets that are parallel and world-anchored across
 * the whole world: every layer is a plane tilted by {@link CanopySlant#SLOPE} (24 degrees)
 * along the fixed world diagonal, with the integer layer index giving a plane every 1
 * vertical block in <b>every horizontal block column</b>. All sheets therefore form the same
 * evenly spaced layered volume as the original horizontal sheets, now slanted uniformly
 * around the player and fixed in world space as the camera moves. Per-layer drift headings
 * vary within +/-70 degrees of the downhill slant direction, so every layer's flakes fall
 * diagonally down the sheet in a different horizontal heading and never rise or slide flat.
 * Layers at and below the eye are included (only a thin 0.15-block band around the eye is
 * skipped), so the snow texture exists at the player's level and below, not only high
 * above. UVs remain planar world X/Z; the texture drift still runs at the vanilla 0.5
 * texture-pixel/tick speed, now turned into a diagonal fall along the slope.</p>
 *
 * <p><b>Symmetric layer band (no sky line):</b> the layer offsets are symmetric around the
 * camera column ({@code -12..+12}, 25 world block layers) instead of the old asymmetric
 * {@code -8..+14}. With parallel tilted planes, rays just above the plane-parallel sky
 * elevation cross only the above-eye sheets while rays just below cross only the below-eye
 * sheets; the old asymmetric band made those counts 14 vs 8, producing a visible flake
 * density step along the plane-parallel curve (a diagonal line across the snow sky). The
 * symmetric band keeps the above/below counts within one layer of each other, so the
 * volume is continuous across that curve and no line appears (verified by a raycast
 * simulation of the canopy for all four weather tiers).</p>
 *
 * <p>Each layer spans the entire loaded/rendered area around the camera: horizontal radius is
 * derived from the client render distance ({@code renderDistanceChunks * 16 * 1.5}, clamped
 * 128..1024 blocks), with a circular mesh that only alpha-fades to zero in the outermost 20%
 * near the horizon. UVs map directly to world block X/Z coordinates with the vanilla sheet
 * aspect (U = worldX, V = worldZ * 0.25), so every block layer carries the real square
 * 3x3-pixel snow texture aligned to the world grid. Every layer is drawn as opaque pure-white
 * flakes (layer opacity 1.0, only the far horizon bands alpha-fade to hide the outer circle),
 * matching the opaque white snow texture of vanilla's snow renderer. Per-layer hashed phase
 * offsets and full-circle random drift directions vary independently, like vanilla's
 * per-column snowfall drift variation. Every layer moves at the exact speed of vanilla's
 * vertical snow scroll: {@link CanopyDrift#BLOCKS_PER_TICK} (1/128 blocks/tick) on the
 * canopy's planar world UVs, giving 0.5 texture pixels/tick on both horizontal axes. Every
 * layer receives the same integrated virtual clock, active snow sheet, overlay opacity and
 * lightmap as the vanilla columns, and is skipped when {@code level.canSeeSky(eye)} is false
 * so it never snows through a roof or cave ceiling.</p>
 *
 * <p>Fog covers the snowflakes: every vertex alpha is multiplied by the precomputed
 * {@link WeatherFog.SnowflakeFade} lookup table for its camera distance and the current
 * weather fog harshness, and the mesh radius is capped to the fog fade end. Flakes render
 * with a full-bright lightmap (240,240) so every flake is strong pure white at any time of
 * day; they stay fully opaque white until 25% into the fog span and then fade along the fog
 * shader's smoothstep curve to zero at 80% of the span (blizzard 6.0 blocks opaque, fading
 * out by 19.2 blocks). Plain snow (visibility 1024) still spans the whole render-distance
 * radius because its fade end is beyond the normal view.</p>
 *
 * <p><b>Render cost:</b> the old renderer emitted up to 17,664 vertices per pass (twice
 * during density transitions) and called {@code Math.exp} three times per vertex inside the
 * fog visibility query. This version precomputes the radial ring table once per pass, computes
 * the unique per-layer vertices (7 rings x 25 columns = 175) once per layer/band instead of
 * once per quad corner, and fades them through the lookup-table curve - 14,400 emitted
 * vertices per pass with no {@code Math.exp}, no {@code Math.sqrt} per corner and no repeated
 * slant/UV math.</p>
 */
public final class SnowCanopyRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int SEGMENTS = 24;
    private static final int SEGMENT_COLS = SEGMENTS + 1;
    private static final double TWO_PI = Math.PI * 2.0;

    /**
     * Symmetric world-block layers relative to the player's current block Y (inclusive):
     * 25 layers, 12 above and 12 below the eye column, so the plane-parallel sky curve sees
     * the same number of sheets from either side and no density-step line appears.
     */
    private static final int MIN_BLOCK_OFFSET = -12;
    private static final int MAX_BLOCK_OFFSET = 12;
    /** Only layers within this thin vertical distance from the eye are omitted. */
    private static final float MIN_EYE_CLEARANCE = 0.15f;

    /** Vanilla sheet world mapping: 64x256 texture with square 3x3-pixel flakes. */
    private static final float U_SCALE = CanopyDrift.U_SCALE;
    private static final float V_SCALE = CanopyDrift.V_SCALE;
    /** Opaque white flakes (full layer alpha) near the camera. */
    private static final float LAYER_OPACITY = 1.0f;

    // Radial mesh from the camera's X/Z center out to the effective snow radius. The outer 20%
    // of the original render-distance radius (0.80R -> R) fades out so the circular coverage
    // boundary is invisible in the sky/air when it is visible past the fog fade.
    private static final float[] RING_FACTORS = {0.0f, 0.06f, 0.18f, 0.38f, 0.62f, 0.80f, 1.0f};
    private static final int RING_COUNT = RING_FACTORS.length;
    private static final int VERTEX_COUNT = RING_COUNT * SEGMENT_COLS;
    private static final float HORIZON_FADE_START = 0.80f;
    private static final float HORIZON_ALPHA_AT_START = 0.60f;

    private static final float[] COS = new float[SEGMENT_COLS];
    private static final float[] SIN = new float[SEGMENT_COLS];

    // Scratch geometry shared by every layer in a pass (single render thread).
    private static final float[] RING_X = new float[VERTEX_COUNT];
    private static final float[] RING_Z = new float[VERTEX_COUNT];
    private static final float[] RING_SLANT = new float[VERTEX_COUNT];
    private static final float[] RING_U = new float[VERTEX_COUNT];
    private static final float[] RING_V = new float[VERTEX_COUNT];
    private static final float[] RING_HORIZ_SQ = new float[VERTEX_COUNT];
    private static final float[] RING_HORIZON = new float[RING_COUNT];
    private static final float[] LAYER_Y = new float[VERTEX_COUNT];
    private static final float[] LAYER_ALPHA = new float[VERTEX_COUNT];

    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            double angle = TWO_PI * (double) i / (double) SEGMENTS;
            COS[i] = (float) Math.cos(angle);
            SIN[i] = (float) Math.sin(angle);
        }
    }

    private static boolean activationLogged;
    private static boolean errorLogged;

    /**
     * Draws the layered world-block snow volume for one weather sheet pass.
     *
     * @param lightTexture     vanilla lightmap wrapper (re-enabled around the canopy draw)
     * @param texture          active snow sheet (vanilla, dense or blizzard)
     * @param passAlpha        overlay pass opacity (1.0 for the opaque base sheet / settled, t for added flakes)
     * @param fogHarshness     interpolated weather fog harshness 0..1 used for the snowflake fog fade
     * @param virtualTimeTicks integrated virtual weather clock (includes interpolated speed)
     * @param camX             camera world X
     * @param camY             camera world Y (eye position)
     * @param camZ             camera world Z
     */
    public static void render(LightTexture lightTexture, ResourceLocation texture, float passAlpha,
                              float fogHarshness, double virtualTimeTicks,
                              double camX, double camY, double camZ) {
        if (texture == null || passAlpha <= 0.001f) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft == null ? null : minecraft.level;
        if (level == null) {
            return;
        }

        try {
            BlockPos eyePos = BlockPos.containing(camX, camY, camZ);
            if (!level.canSeeSky(eyePos)) {
                return; // indoors/under roof: never draw snow layers through a ceiling
            }
            // Full-bright lightmap: flake pixels stay strong pure white (1,1,1) at every
            // time of day instead of being darkened to gray by low sky/block light.
            int lightBlock = 0xF0;
            int lightSky = 0xF0;
            int renderDistanceChunks = Math.max(1, minecraft.options.getEffectiveRenderDistance());
            float radius = Math.max(128.0f,
                    Math.min(1024.0f, (float) renderDistanceChunks * 16.0f * 1.5f));
            // Fog covers the snow: no flake is drawn beyond the distance where fog has fully
            // swallowed it (80% of the fog span; blizzard 19.2 blocks). Plain snow's fade end is
            // beyond the normal view, so its canopy still spans the full render radius.
            float snowRadius = Math.min(radius, WeatherFog.snowflakeFadeEndBlocks(fogHarshness));
            if (snowRadius <= 0.05f) {
                return;
            }
            // World-fixed parallel slanted layers: plane worldY = layerIndex + 0.5 +
            // SLOPE * (worldX*SLANT_COS + worldZ*SLANT_SIN). Pick the integer layer indices
            // whose planes sit in the symmetric [-12..+12] vertical band at the camera column;
            // every horizontal block column gets the same evenly spaced stack because all
            // layers share one slant.
            double slantShift = (double) CanopySlant.SLOPE
                    * (camX * (double) CanopySlant.SLANT_COS + camZ * (double) CanopySlant.SLANT_SIN);
            int baseLayerIndex = (int) Math.floor(camY - slantShift - 0.5d);

            if (!activationLogged) {
                activationLogged = true;
                LOGGER.info("[snow] layered world snow-sheet volume active: blockLayers={} offsets=[{}..{}] "
                                + "eyeClearance={} radius={} snowflakeRadius={} (renderDistanceChunks={}) "
                                + "segments={} rings={} sheet={} planarWorldUV=true opaqueWhiteFlakes=true "
                                + "perLayerRandomDrift=true slanted=true allBlockColumns=true "
                                + "symmetricLayers=true parallelLayers=true worldAnchored=true "
                                + "slantDegrees={} slantSlope={} slantAzimuthDegrees={} "
                                + "windSpreadDegrees={} vanillaSnowSpeed=true windBlocksPerTick={} "
                                + "canSeeSkyGate=true precomputedFadeLut=true uniqueVertexPass=true "
                                + "fogCover=vertex-alpha fadeFraction={} fadeEnd={}m at harshness={}",
                        MAX_BLOCK_OFFSET - MIN_BLOCK_OFFSET + 1, MIN_BLOCK_OFFSET, MAX_BLOCK_OFFSET,
                        MIN_EYE_CLEARANCE, radius, snowRadius, renderDistanceChunks, SEGMENTS,
                        RING_COUNT, texture, CanopySlant.SLANT_ANGLE_DEGREES, CanopySlant.SLOPE,
                        (float) Math.toDegrees((double) CanopySlant.SLANT_AZIMUTH_RADIANS),
                        CanopySlant.MAX_WIND_OFFSET_DEGREES,
                        CanopyDrift.BLOCKS_PER_TICK, WeatherFog.SNOWFLAKE_FADE_END_FRACTION,
                        WeatherFog.snowflakeFadeEndBlocks(fogHarshness), fogHarshness);
            }

            WeatherFog.SnowflakeFade fade = WeatherFog.snowflakeFade(fogHarshness);
            prepareRingTable(radius, snowRadius);

            float[] previousColor = RenderSystem.getShaderColor();
            float previousRed = previousColor[0];
            float previousGreen = previousColor[1];
            float previousBlue = previousColor[2];
            float previousAlpha = previousColor[3];
            try {
                // Vanilla renderSnowAndRain leaves cull on, blending off, depth test on and the
                // depth mask at Minecraft.useShaderTransparency(). Mirror that state afterwards.
                RenderSystem.disableCull();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.enableDepthTest();
                RenderSystem.depthMask(false);
                RenderSystem.setShader(GameRenderer::getParticleShader);
                RenderSystem.setShaderTexture(0, texture);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, passAlpha);
                // The shadowed vanilla weather pass turned the lightmap off before returning;
                // the particle shader still samples Sampler2, so turn it back on for the volume
                // and restore the off state afterwards.
                lightTexture.turnOnLightLayer();

                BufferBuilder buffer = Tesselator.getInstance().getBuilder();
                buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
                // Above-eye layers: highest (farthest when looking up) first down to nearest.
                for (int offset = MAX_BLOCK_OFFSET; offset >= MIN_BLOCK_OFFSET; offset--) {
                    emitWorldLayerIfVisible(buffer, baseLayerIndex + offset, slantShift, camY,
                            camX, camZ, virtualTimeTicks, lightBlock, lightSky, true, fade);
                }
                // Below-eye layers: lowest (farthest when looking down) first up to nearest.
                for (int offset = MIN_BLOCK_OFFSET; offset <= MAX_BLOCK_OFFSET; offset++) {
                    emitWorldLayerIfVisible(buffer, baseLayerIndex + offset, slantShift, camY,
                            camX, camZ, virtualTimeTicks, lightBlock, lightSky, false, fade);
                }
                BufferUploader.drawWithShader(buffer.end());
            } finally {
                lightTexture.turnOffLightLayer();
                RenderSystem.enableCull();
                RenderSystem.disableBlend();
                RenderSystem.depthMask(Minecraft.useShaderTransparency());
                RenderSystem.setShaderColor(previousRed, previousGreen, previousBlue, previousAlpha);
            }
        } catch (Throwable failure) {
            if (!errorLogged) {
                errorLogged = true;
                LOGGER.error("[snow] layered world snow-sheet volume failed - vanilla snow remains", failure);
            }
        }
    }

    /**
     * Builds the radial ring table once per pass: x/z positions, the slant height offset (the
     * same for every layer), planar UV offsets, horizontal distance squared and the horizon
     * fade factor at each ring radius. All 25 layers reuse this table.
     */
    private static void prepareRingTable(float radius, float snowRadius) {
        for (int ring = 0; ring < RING_COUNT; ring++) {
            float ringRadius = snowRadius * RING_FACTORS[ring];
            RING_HORIZON[ring] = horizonAlpha(ringRadius / radius) * LAYER_OPACITY;
            int row = ring * SEGMENT_COLS;
            for (int segment = 0; segment <= SEGMENTS; segment++) {
                float x = COS[segment] * ringRadius;
                float z = SIN[segment] * ringRadius;
                int index = row + segment;
                RING_X[index] = x;
                RING_Z[index] = z;
                RING_SLANT[index] = CanopySlant.planeY(0.0f, x, z);
                RING_U[index] = x * U_SCALE;
                RING_V[index] = z * V_SCALE;
                RING_HORIZ_SQ[index] = x * x + z * z;
            }
        }
    }

    private static void emitWorldLayerIfVisible(BufferBuilder buffer, int layerIndex,
                                                double slantShift, double camY,
                                                double camX, double camZ,
                                                double virtualTimeTicks,
                                                int lightBlock, int lightSky,
                                                boolean above, WeatherFog.SnowflakeFade fade) {
        // Plane height at the camera's X/Z column relative to the eye: worldY(camera column)
        // minus camY. All layers share one slant, so adjacent layerIndex values stay exactly
        // 1 vertical block apart at every horizontal world position (all block columns).
        float relativeY = (float) ((double) layerIndex + 0.5d + slantShift - camY);
        if (above) {
            if (relativeY < MIN_EYE_CLEARANCE) {
                return;
            }
        } else if (relativeY > -MIN_EYE_CLEARANCE) {
            return;
        }
        emitLayer(buffer, layerIndex, relativeY, camX, camZ, virtualTimeTicks,
                lightBlock, lightSky, fade);
    }

    private static void emitLayer(BufferBuilder buffer, int layerIndex, float relativeY,
                                  double camX, double camZ, double virtualTimeTicks,
                                  int lightBlock, int lightSky, WeatherFog.SnowflakeFade fade) {
        // Stable per-world-layer variation: texture phase and a wind heading spread within
        // +/-70 degrees of the fixed downhill slant direction, so every layer falls diagonally
        // down the slanted sheet in a different horizontal heading (never uphill, never flat).
        // Speed is identical on every layer: the exact vanilla snow scroll speed
        // (1/128 blocks/tick -> 0.5 texture pixels/tick on both planar axes).
        float uOffset = hash01(layerIndex, 1);
        float vOffset = hash01(layerIndex, 2);
        double windAngle = (double) CanopySlant.driftAngle(hash01(layerIndex, 4));
        double windBlocks = CanopyDrift.windBlocks(virtualTimeTicks);
        double driftX = windBlocks * Math.cos(windAngle);
        double driftZ = windBlocks * Math.sin(windAngle);
        // Planar UVs anchored to the world block grid (phase modulo one texture tile for
        // float precision). Increasing U/V shifts the texture opposite the wind direction.
        float uBase = frac(camX * (double) U_SCALE + (double) uOffset
                + driftX * (double) U_SCALE);
        float vBase = frac(camZ * (double) V_SCALE + (double) vOffset
                + driftZ * (double) V_SCALE);

        // Unique per-layer vertices: y and fog/horizon alpha depend on the layer's anchor and
        // the precomputed ring offset; every quad corner reuses these values.
        for (int index = 0; index < VERTEX_COUNT; index++) {
            float relativeYAtVertex = relativeY + RING_SLANT[index];
            LAYER_Y[index] = relativeYAtVertex;
            float distanceSq = RING_HORIZ_SQ[index] + relativeYAtVertex * relativeYAtVertex;
            float distance = (float) Math.sqrt((double) distanceSq);
            LAYER_ALPHA[index] = RING_HORIZON[index / SEGMENT_COLS] * fade.visibility(distance);
        }

        for (int ring = 0; ring + 1 < RING_COUNT; ring++) {
            float innerHorizon = RING_HORIZON[ring];
            float outerHorizon = RING_HORIZON[ring + 1];
            if (innerHorizon <= 0.0001f && outerHorizon <= 0.0001f) {
                continue;
            }
            int innerRow = ring * SEGMENT_COLS;
            int outerRow = (ring + 1) * SEGMENT_COLS;
            for (int segment = 0; segment < SEGMENTS; segment++) {
                int inner0 = innerRow + segment;
                int inner1 = inner0 + 1;
                int outer1 = outerRow + segment + 1;
                int outer0 = outerRow + segment;
                float innerAlpha0 = LAYER_ALPHA[inner0];
                float innerAlpha1 = LAYER_ALPHA[inner1];
                float outerAlpha1 = LAYER_ALPHA[outer1];
                float outerAlpha0 = LAYER_ALPHA[outer0];
                if (innerAlpha0 <= 0.0001f && innerAlpha1 <= 0.0001f
                        && outerAlpha1 <= 0.0001f && outerAlpha0 <= 0.0001f) {
                    continue;
                }
                vertex(buffer, inner0, innerAlpha0, uBase, vBase, lightBlock, lightSky);
                vertex(buffer, inner1, innerAlpha1, uBase, vBase, lightBlock, lightSky);
                vertex(buffer, outer1, outerAlpha1, uBase, vBase, lightBlock, lightSky);
                vertex(buffer, outer0, outerAlpha0, uBase, vBase, lightBlock, lightSky);
            }
        }
    }

    private static void vertex(BufferBuilder buffer, int index, float alpha, float uBase,
                               float vBase, int lightBlock, int lightSky) {
        buffer.vertex(RING_X[index], LAYER_Y[index], RING_Z[index])
                .uv(uBase + RING_U[index], vBase + RING_V[index])
                .color(1.0f, 1.0f, 1.0f, alpha)
                .uv2(lightBlock, lightSky)
                .endVertex();
    }

    /** Original circular-mesh horizon fade at {@code factor} of the full render radius. */
    private static float horizonAlpha(float factor) {
        if (factor <= HORIZON_FADE_START) {
            return 1.0f;
        }
        if (factor >= 1.0f) {
            return 0.0f;
        }
        return HORIZON_ALPHA_AT_START * (1.0f - factor) / (1.0f - HORIZON_FADE_START);
    }

    private static float frac(double value) {
        return (float) (value - Math.floor(value));
    }

    private static float hash01(int key, int salt) {
        int h = key * 374761393 + salt * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= (h >>> 16);
        return (float) ((h & 0xFFFFFF) / 16777216.0d);
    }

    private SnowCanopyRenderer() {
    }
}
