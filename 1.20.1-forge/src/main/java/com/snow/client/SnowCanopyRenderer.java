package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

/**
 * Client-only overhead snow cover for the Snow weather system, rendered exclusively with the
 * vanilla snow-sheet renderer (no weather particles). It follows the camera-centered layered
 * scrolling-sheet technique used for first-person rain/snow in games (Niniane Wang,
 * "Rendering Falling Rain and Snow", SIGGRAPH 2004 sketches; Natalya Tatarchuk,
 * "Artist-Directable Real-Time Rain Rendering in City Environments"): transparent scrolling
 * snow sheets around the viewpoint instead of particle billboards.
 *
 * <p>Vanilla {@code LevelRenderer.renderSnowAndRain} only draws vertical snow columns around
 * the camera, which all terminate above/below the eye, so looking up shows empty sky. Earlier
 * this renderer used polar caps with radial UV scrolling, which produced a visible circular
 * pattern and a hole/pinch over the player. This version instead lays three horizontal
 * **world-aligned planar snow sheets** above the eye (near 0.9, middle 3.2 and far 10 blocks)
 * with UVs mapped directly to world X/Z (U = worldX * uScale, V = worldZ * vScale), keeping
 * vanilla's roughly 4:1 sheet aspect and 3x3-pixel flake shapes square in world space. Because
 * the texture maps across the actual blocks overhead, the snow is visible directly in the
 * player's own column/block with no polar center distortion, and the sheets extend far beyond
 * the view to the horizon (outer radius 60x height, fading only over the last ~1-2 degrees above
 * the horizon) so there is no visible circular disc edge in the sky.</p>
 *
 * <p>Each layer drifts horizontally with the wind (wind speed increases with layer height so
 * near, middle and far flakes have sensible angular speeds); the layers use different wind
 * directions while flow coherence is 0 and converge on one wind direction as coherence reaches
 * 1 for blizzard. Nearer layers are drawn last. The canopy is skipped when the player cannot
 * see the sky (inside buildings/caves), so it never snows through a roof. Alpha comes from the
 * active sheet pass plus per-layer opacity, so the weather density cross-fades and smooth
 * transitions interpolate the canopy with the snow columns.</p>
 */
public final class SnowCanopyRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int SEGMENTS = 32;
    private static final double TWO_PI = Math.PI * 2.0;
    /** Base wind direction in world X/Z, radians. */
    private static final double BASE_WIND_ANGLE = 0.62d;

    /**
     * Far layer first, near layer last (painter's order for transparency). Heights are blocks
     * above the camera eye. UV scales keep the 64x256 vanilla snow sheet's pixels square
     * (uScale = 4 * vScale); ring factors/times height run from directly overhead to the
     * horizon. Wind speed is in world blocks per virtual tick; angle offset fans the layers
     * at coherence 0 and converges them to the base wind direction at coherence 1.
     */
    private static final Layer[] LAYERS = {
            new Layer(10.0f,
                    new float[] {0.0f, 1.5f, 5.0f, 14.0f, 28.0f, 45.0f, 60.0f},
                    new float[] {1.0f, 1.0f, 1.0f, 1.0f, 0.90f, 0.35f, 0.0f},
                    0.85f, 0.2125f, 0.34f, 0.0120f, 0.16f, 0.37f, 0.19f),
            new Layer(3.2f,
                    new float[] {0.0f, 1.5f, 5.0f, 14.0f, 28.0f, 45.0f, 60.0f},
                    new float[] {1.0f, 1.0f, 1.0f, 1.0f, 0.90f, 0.35f, 0.0f},
                    1.50f, 0.3750f, 0.40f, 0.0095f, -0.10f, 0.73f, 0.61f),
            new Layer(0.90f,
                    new float[] {0.0f, 1.5f, 5.0f, 14.0f, 28.0f, 45.0f, 60.0f},
                    new float[] {1.0f, 1.0f, 1.0f, 1.0f, 0.90f, 0.35f, 0.0f},
                    3.00f, 0.7500f, 0.36f, 0.0075f, -0.18f, 0.11f, 0.83f)
    };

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
     * Draws the overhead snow sheets for one weather sheet pass.
     *
     * @param lightTexture     vanilla lightmap wrapper (re-enabled around the canopy draw)
     * @param texture          active snow sheet (vanilla, dense or blizzard)
     * @param passAlpha        opacity of the current cross-fade pass (1.0 when settled)
     * @param virtualTimeTicks integrated virtual weather clock (includes interpolated speed)
     * @param coherence        interpolated flow coherence (0 = fanned wind, 1 = common wind)
     * @param camX             camera world X
     * @param camY             camera world Y (eye position)
     * @param camZ             camera world Z
     */
    public static void render(LightTexture lightTexture, ResourceLocation texture, float passAlpha,
                              double virtualTimeTicks, float coherence,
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
                return; // indoors/overhead cover: never draw a snow ceiling inside a roof
            }
            int packedLight = LevelRenderer.getLightColor(level, eyePos);
            int blockLight = packedLight & 0xFFFF;
            int skyLight = (packedLight >>> 16) & 0xFFFF;
            // Same brightness shaping vanilla snow columns use for their vertices.
            int lightBlock = (blockLight * 3 + 240) / 4;
            int lightSky = (skyLight * 3 + 240) / 4;
            float clampedCoherence = Math.max(0.0f, Math.min(1.0f, coherence));

            if (!activationLogged) {
                activationLogged = true;
                LOGGER.info("[snow] overhead snow-sheet canopy active: layers={} segments={} sheet={} "
                                + "planarWorldUV=true canSeeSkyGate=true",
                        LAYERS.length, SEGMENTS, texture);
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
                // The shadowed vanilla weather pass turned the lightmap off before returning; the
                // particle shader still samples Sampler2, so turn it back on for the canopy and
                // restore the off state afterwards.
                lightTexture.turnOnLightLayer();

                BufferBuilder buffer = Tesselator.getInstance().getBuilder();
                buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
                for (Layer layer : LAYERS) {
                    emitLayer(buffer, layer, virtualTimeTicks, clampedCoherence, lightBlock, lightSky,
                            camX, camZ);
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
                LOGGER.error("[snow] overhead snow-sheet canopy failed - vanilla snow remains", failure);
            }
        }
    }

    private static void emitLayer(BufferBuilder buffer, Layer layer, double virtualTimeTicks,
                                  float coherence, int lightBlock, int lightSky,
                                  double camX, double camZ) {
        // World-aligned planar mapping: the pattern is anchored to world X/Z blocks so the
        // texture directly overhead is the sheet in the player's own column, with square
        // (3x3 pixel) vanilla flakes and no polar singularity. Only the phase modulo one
        // texture tile is kept in the base so large world coordinates stay precise.
        double windAngle = BASE_WIND_ANGLE
                + (double) layer.windAngleOffset * (1.0d - (double) coherence);
        double windX = Math.cos(windAngle);
        double windZ = Math.sin(windAngle);
        double driftBlocks = virtualTimeTicks * (double) layer.windBlocksPerTick;
        float uBase = frac(camX * (double) layer.uScale + (double) layer.uOffset
                + driftBlocks * windX * (double) layer.uScale);
        float vBase = frac(camZ * (double) layer.vScale + (double) layer.vOffset
                + driftBlocks * windZ * (double) layer.vScale);

        float[] ringFactors = layer.ringFactors;
        float[] profile = layer.alphaProfile;
        for (int ring = 0; ring + 1 < ringFactors.length; ring++) {
            float innerRadius = layer.height * ringFactors[ring];
            float outerRadius = layer.height * ringFactors[ring + 1];
            float innerAlpha = profile[ring] * layer.opacity;
            float outerAlpha = profile[ring + 1] * layer.opacity;

            for (int segment = 0; segment < SEGMENTS; segment++) {
                // Local camera-relative world X/Z on the horizontal sheet; the current modelview
                // already has the camera rotation, exactly like vanilla renderSnowAndRain.
                float innerX0 = COS[segment] * innerRadius;
                float innerZ0 = SIN[segment] * innerRadius;
                float innerX1 = COS[segment + 1] * innerRadius;
                float innerZ1 = SIN[segment + 1] * innerRadius;
                float outerX0 = COS[segment] * outerRadius;
                float outerZ0 = SIN[segment] * outerRadius;
                float outerX1 = COS[segment + 1] * outerRadius;
                float outerZ1 = SIN[segment + 1] * outerRadius;

                float innerU0 = uBase + innerX0 * layer.uScale;
                float innerU1 = uBase + innerX1 * layer.uScale;
                float outerU0 = uBase + outerX0 * layer.uScale;
                float outerU1 = uBase + outerX1 * layer.uScale;
                float innerV0 = vBase + innerZ0 * layer.vScale;
                float innerV1 = vBase + innerZ1 * layer.vScale;
                float outerV0 = vBase + outerZ0 * layer.vScale;
                float outerV1 = vBase + outerZ1 * layer.vScale;

                // Polar tessellation with planar world X/Z UVs: at the center all vertices share
                // the same position and UV, so there is no pole pinch or circular center fade;
                // the two triangles of each inner quad collapse harmlessly to the wedge triangle.
                buffer.vertex(innerX0, layer.height, innerZ0).uv(innerU0, innerV0)
                        .color(1.0f, 1.0f, 1.0f, innerAlpha).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(innerX1, layer.height, innerZ1).uv(innerU1, innerV1)
                        .color(1.0f, 1.0f, 1.0f, innerAlpha).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(outerX1, layer.height, outerZ1).uv(outerU1, outerV1)
                        .color(1.0f, 1.0f, 1.0f, outerAlpha).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(outerX0, layer.height, outerZ0).uv(outerU0, outerV0)
                        .color(1.0f, 1.0f, 1.0f, outerAlpha).uv2(lightBlock, lightSky).endVertex();
            }
        }
    }

    private static float frac(double value) {
        return (float) (value - Math.floor(value));
    }

    private static final class Layer {
        final float height;
        final float[] ringFactors;
        final float[] alphaProfile;
        final float uScale;
        final float vScale;
        final float opacity;
        final float windBlocksPerTick;
        final float windAngleOffset;
        final float uOffset;
        final float vOffset;

        Layer(float height, float[] ringFactors, float[] alphaProfile, float uScale, float vScale,
              float opacity, float windBlocksPerTick, float windAngleOffset,
              float uOffset, float vOffset) {
            this.height = height;
            this.ringFactors = ringFactors;
            this.alphaProfile = alphaProfile;
            this.uScale = uScale;
            this.vScale = vScale;
            this.opacity = opacity;
            this.windBlocksPerTick = windBlocksPerTick;
            this.windAngleOffset = windAngleOffset;
            this.uOffset = uOffset;
            this.vOffset = vOffset;
        }
    }

    private SnowCanopyRenderer() {
    }
}
