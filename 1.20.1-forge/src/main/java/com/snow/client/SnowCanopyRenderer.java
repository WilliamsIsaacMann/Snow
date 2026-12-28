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
 * <p>The first versions only placed three camera-centered planar sheets above the eye, which
 * read as a single flat cloud ceiling; later versions layered horizontal sheets at every block
 * layer, which still read as "horizontal snow". This version uses <b>slanted</b> snow sheets
 * that are parallel and world-anchored across the whole world: every layer is a plane tilted
 * by {@link CanopySlant#SLOPE} (24 degrees) along the fixed world diagonal, with the integer
 * layer index giving a plane every 1 vertical block in <b>every horizontal block column</b>
 * (formerly each tilted layer passed through the camera column with its own random slope, so
 * layers drifted out of other columns). All sheets therefore form the same evenly spaced
 * layered volume as the original horizontal sheets, now slanted uniformly around the player
 * and fixed in world space as the camera moves. Per-layer drift headings vary within +/-70
 * degrees of the downhill slant direction, so every layer's flakes fall diagonally down the
 * sheet in a different horizontal heading and never rise or slide flat. Layers at and below
 * the eye are included (only layers anchored within 0.6 blocks of the eye are skipped), so the
 * snow texture exists at the player's level and below, not only high above. UVs remain planar
 * world X/Z; the texture drift still runs at the vanilla 0.5 texture-pixel/tick speed, now
 * turned into a diagonal fall along the slope.</p>
 *
 * <p>Each layer spans the entire loaded/rendered area around the camera: horizontal radius is
 * derived from the client render distance ({@code renderDistanceChunks * 16 * 1.5}, clamped
 * 128..1024 blocks), with a circular mesh that only alpha-fades to zero in the outermost 20%
 * near the horizon so there is no visible circle/disc overhead. UVs map directly to world
 * block X/Z coordinates with the vanilla sheet aspect (U = worldX, V = worldZ * 0.25), so
 * every block layer carries the real square 3x3-pixel snow texture aligned to the world grid.
 * Every layer is drawn as opaque pure-white flakes (layer opacity 1.0, only the far horizon
 * bands alpha-fade to hide the outer circle), matching the opaque white snow texture of
 * vanilla's snow renderer instead of a dim translucent gray sheet. Per-layer hashed phase
 * offsets and full-circle random drift directions vary independently, like vanilla's per-column
 * snowfall drift variation, so the whole overhead volume never slides as one sheet in a single
 * direction (even in blizzard, where the ground snow columns keep their requested common flow).
 * Every layer moves at the exact speed of vanilla's vertical snow scroll: 1/512 texture-V UV per
 * tick on the vanilla sheet, which maps to {@link CanopyDrift#BLOCKS_PER_TICK} (1/128 blocks/tick)
 * on the canopy's planar world UVs, giving 0.5 texture pixels/tick on both horizontal axes - no
 * slow layers (the previous 0.6..1.4x speed variation around 0.0065 blocks/tick was too slow).
 * Every layer receives the same integrated virtual clock, active snow sheet,
 * overlay opacity and lightmap as the vanilla columns, and is skipped when
 * {@code level.canSeeSky(eye)} is false so it never snows through a roof or cave ceiling.</p>
 *
 * <p>Fog covers the snowflakes: every vertex alpha is multiplied by
 * {@link WeatherFog#snowflakeVisibility(float, float)} for its camera distance and the current
 * weather fog harshness, and the mesh radius is capped to the fog fade end. Flakes render with
 * a full-bright lightmap (240,240) so every flake is strong pure white at any time of day; they
 * stay fully opaque white until 25% into the fog span and then fade along the fog shader's
 * smoothstep curve to zero at 80% of the span (blizzard 6.0 blocks opaque, fading out by
 * 19.2 blocks), so the white fog swallows distant snow instead of leaving crisp flakes in front
 * of it while near/mid flakes stay strong. Plain snow (visibility 1024) still spans the whole
 * render-distance radius because its fade end is beyond the normal view.</p>
 */
public final class SnowCanopyRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int SEGMENTS = 32;
    private static final double TWO_PI = Math.PI * 2.0;

    /** World-block layers relative to the player's current block Y (inclusive). */
    private static final int MIN_BLOCK_OFFSET = -8;
    private static final int MAX_BLOCK_OFFSET = 14;
    /** Layers within this vertical distance from the eye are omitted (near-plane comfort). */
    private static final float MIN_EYE_CLEARANCE = 0.60f;

    /** Vanilla sheet world mapping: 64x256 texture with square 3x3-pixel flakes. */
    private static final float U_SCALE = CanopyDrift.U_SCALE;
    private static final float V_SCALE = CanopyDrift.V_SCALE;
    /**
     * Opaque white flakes (full layer alpha) near the camera: the snow sheet has binary
     * white/transparent pixels, so alpha 1 makes every near flake pure opaque white like the
     * vanilla snow renderer rather than a gray semi-transparent haze. Distance fog fades the
     * vertex alpha to 0 (see {@link WeatherFog#snowflakeVisibility}) and the original horizon
     * fade still applies when not superseded by fog.
     */
    private static final float LAYER_OPACITY = 1.0f;

    // Radial mesh from the camera's X/Z center out to the effective snow radius. The outer 20%
    // of the original render-distance radius (0.80R -> R) fades out so the circular coverage
    // boundary is invisible in the sky/air when it is visible past the fog fade.
    private static final float[] RING_FACTORS = {0.0f, 0.05f, 0.15f, 0.35f, 0.60f, 0.80f, 1.0f};
    private static final float HORIZON_FADE_START = 0.80f;
    private static final float HORIZON_ALPHA_AT_START = 0.60f;

    private static final float[] COS = new float[SEGMENTS + 1];
    private static final float[] SIN = new float[SEGMENTS + 1];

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
     * @param fogHarshness      interpolated weather fog harshness 0..1 used for the snowflake fog fade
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
            // swallowed it (80% of the fog span; blizzard 19.6 blocks). Plain snow's fade end is
            // beyond the normal view, so its canopy still spans the full render radius.
            float snowRadius = Math.min(radius, WeatherFog.snowflakeFadeEndBlocks(fogHarshness));
            // World-fixed parallel slanted layers: plane worldY = layerIndex + 0.5 +
            // SLOPE * (worldX*SLANT_COS + worldZ*SLANT_SIN). Pick the integer layer indices
            // whose planes sit in the usual [-8..+14] vertical band at the camera column; every
            // horizontal block column gets the same evenly spaced stack because all layers
            // share one slant.
            double slantShift = (double) CanopySlant.SLOPE
                    * (camX * (double) CanopySlant.SLANT_COS + camZ * (double) CanopySlant.SLANT_SIN);
            int baseLayerIndex = (int) Math.floor(camY - slantShift - 0.5d);

            if (!activationLogged) {
                activationLogged = true;
                LOGGER.info("[snow] layered world snow-sheet volume active: blockLayers={} offsets=[{}..{}] "
                                + "eyeClearance={} radius={} snowflakeRadius={} (renderDistanceChunks={}) "
                                + "segments={} sheet={} planarWorldUV=true opaqueWhiteFlakes=true "
                                + "perLayerRandomDrift=true slanted=true allBlockColumns=true "
                                + "parallelLayers=true worldAnchored=true slantDegrees={} slantSlope={} "
                                + "slantAzimuthDegrees={} windSpreadDegrees={} "
                                + "vanillaSnowSpeed=true windBlocksPerTick={} "
                                + "canSeeSkyGate=true fogCover=vertex-alpha fadeFraction={} fadeEnd={}m "
                                + "at harshness={}",
                        MAX_BLOCK_OFFSET - MIN_BLOCK_OFFSET + 1, MIN_BLOCK_OFFSET, MAX_BLOCK_OFFSET,
                        MIN_EYE_CLEARANCE, radius, snowRadius, renderDistanceChunks, SEGMENTS,
                        texture, CanopySlant.SLANT_ANGLE_DEGREES, CanopySlant.SLOPE,
                        (float) Math.toDegrees((double) CanopySlant.SLANT_AZIMUTH_RADIANS),
                        CanopySlant.MAX_WIND_OFFSET_DEGREES,
                        CanopyDrift.BLOCKS_PER_TICK, WeatherFog.SNOWFLAKE_FADE_END_FRACTION,
                        WeatherFog.snowflakeFadeEndBlocks(fogHarshness), fogHarshness);
            }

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
                            camX, camZ, radius, snowRadius, fogHarshness, virtualTimeTicks,
                            lightBlock, lightSky, true);
                }
                // Below-eye layers: lowest (farthest when looking down) first up to nearest.
                for (int offset = MIN_BLOCK_OFFSET; offset <= MAX_BLOCK_OFFSET; offset++) {
                    emitWorldLayerIfVisible(buffer, baseLayerIndex + offset, slantShift, camY,
                            camX, camZ, radius, snowRadius, fogHarshness, virtualTimeTicks,
                            lightBlock, lightSky, false);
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

    private static void emitWorldLayerIfVisible(BufferBuilder buffer, int layerIndex,
                                                double slantShift, double camY,
                                                double camX, double camZ,
                                                float radius, float snowRadius, float fogHarshness,
                                                double virtualTimeTicks,
                                                int lightBlock, int lightSky,
                                                boolean above) {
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
        emitLayer(buffer, layerIndex, relativeY, camX, camZ, radius, snowRadius, fogHarshness,
                virtualTimeTicks, lightBlock, lightSky);
    }

    private static void emitLayer(BufferBuilder buffer, int layerIndex, float relativeY,
                                  double camX, double camZ, float radius, float snowRadius,
                                  float fogHarshness, double virtualTimeTicks,
                                  int lightBlock, int lightSky) {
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
        for (int ring = 0; ring + 1 < RING_FACTORS.length; ring++) {
            float innerRadius = snowRadius * RING_FACTORS[ring];
            float outerRadius = snowRadius * RING_FACTORS[ring + 1];
            float innerHorizon = horizonAlpha(innerRadius / radius) * LAYER_OPACITY;
            float outerHorizon = horizonAlpha(outerRadius / radius) * LAYER_OPACITY;
            if (innerHorizon <= 0.0001f && outerHorizon <= 0.0001f) {
                continue;
            }

            for (int segment = 0; segment < SEGMENTS; segment++) {
                // Local camera-relative world X/Z on this slanted sheet; the current modelview
                // already has the camera rotation, as in vanilla renderSnowAndRain.
                float innerX0 = COS[segment] * innerRadius;
                float innerZ0 = SIN[segment] * innerRadius;
                float innerX1 = COS[segment + 1] * innerRadius;
                float innerZ1 = SIN[segment + 1] * innerRadius;
                float outerX0 = COS[segment] * outerRadius;
                float outerZ0 = SIN[segment] * outerRadius;
                float outerX1 = COS[segment + 1] * outerRadius;
                float outerZ1 = SIN[segment + 1] * outerRadius;

                // Slanted world-fixed sheet: height follows the shared 45-degree slant plane so
                // all parallel layers stay 1 vertical block apart in every block column. Each
                // vertex uses its own true 3D camera distance for the snowflake fog fade.
                float innerY0 = CanopySlant.planeY(relativeY, innerX0, innerZ0);
                float innerY1 = CanopySlant.planeY(relativeY, innerX1, innerZ1);
                float outerY0 = CanopySlant.planeY(relativeY, outerX0, outerZ0);
                float outerY1 = CanopySlant.planeY(relativeY, outerX1, outerZ1);
                float innerAlpha0 = innerHorizon * WeatherFog.snowflakeVisibility(
                        distance3D(innerX0, innerY0, innerZ0), fogHarshness);
                float innerAlpha1 = innerHorizon * WeatherFog.snowflakeVisibility(
                        distance3D(innerX1, innerY1, innerZ1), fogHarshness);
                float outerAlpha0 = outerHorizon * WeatherFog.snowflakeVisibility(
                        distance3D(outerX0, outerY0, outerZ0), fogHarshness);
                float outerAlpha1 = outerHorizon * WeatherFog.snowflakeVisibility(
                        distance3D(outerX1, outerY1, outerZ1), fogHarshness);
                if (innerAlpha0 <= 0.0001f && innerAlpha1 <= 0.0001f
                        && outerAlpha0 <= 0.0001f && outerAlpha1 <= 0.0001f) {
                    continue;
                }

                float innerU0 = uBase + innerX0 * U_SCALE;
                float innerU1 = uBase + innerX1 * U_SCALE;
                float outerU0 = uBase + outerX0 * U_SCALE;
                float outerU1 = uBase + outerX1 * U_SCALE;
                float innerV0 = vBase + innerZ0 * V_SCALE;
                float innerV1 = vBase + innerZ1 * V_SCALE;
                float outerV0 = vBase + outerZ0 * V_SCALE;
                float outerV1 = vBase + outerZ1 * V_SCALE;

                // Polar tessellation with planar world X/Z UVs: at the center all vertices
                // share the same position and UV (no pole pinch/center hole/circular pattern);
                // the two triangles of each inner quad collapse to the wedge triangle.
                buffer.vertex(innerX0, innerY0, innerZ0).uv(innerU0, innerV0)
                        .color(1.0f, 1.0f, 1.0f, innerAlpha0).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(innerX1, innerY1, innerZ1).uv(innerU1, innerV1)
                        .color(1.0f, 1.0f, 1.0f, innerAlpha1).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(outerX1, outerY1, outerZ1).uv(outerU1, outerV1)
                        .color(1.0f, 1.0f, 1.0f, outerAlpha1).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(outerX0, outerY0, outerZ0).uv(outerU0, outerV0)
                        .color(1.0f, 1.0f, 1.0f, outerAlpha0).uv2(lightBlock, lightSky).endVertex();
            }
        }
    }

    /** Euclidean camera distance of a canopy vertex, used for the snowflake fog fade. */
    private static float distance3D(float x, float y, float z) {
        return (float) Math.sqrt((double) x * (double) x + (double) y * (double) y
                + (double) z * (double) z);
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
