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
 * vanilla snow-sheet renderer (no weather particles). It is the classic camera-centered
 * layered "snow volume" technique used for first-person rain/snow in games (Niniane Wang,
 * "Rendering Falling Rain and Snow", SIGGRAPH 2004 sketches; Natalya Tatarchuk,
 * "Artist-Directable Real-Time Rain Rendering in City Environments"): transparent scrolling
 * snow sheets arranged around the viewpoint instead of particle billboards.
 *
 * <p>Vanilla {@code LevelRenderer.renderSnowAndRain} stacks vertical snow columns around the
 * player, which all end above and below the camera - looking straight up therefore shows
 * empty sky. This renderer adds two horizontal probe/cap layers above the camera (a near cap
 * at 4.5 blocks and a far cap at 9.5 blocks) built from the same active snow sheet texture the
 * weather pass is using. Each cap is a polar grid centered on the camera zenith whose UVs are
 * scrolled radially outwards and slowly rotated; looking up therefore shows continuous snow
 * flakes streaming overhead from every direction, with a second farther layer giving depth
 * parallax. The center and outer edge alpha-fade to zero so there is no visible polar pinch
 * or hard circle edge.</p>
 *
 * <p>The canopy is drawn once per active weather sheet pass, with that pass's texture and
 * opacity. Because it receives the same virtual weather clock and flow coherence as
 * {@code LevelRendererWeatherMixin}, speed changes, density cross-fades and blizzard flow
 * alignment interpolate smoothly across the canopy together with the vanilla snow columns.</p>
 */
public final class SnowCanopyRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int SEGMENTS = 32;
    private static final double TWO_PI = Math.PI * 2.0;

    /** Far layer first, near layer second (painter's order for transparency). */
    private static final Layer[] LAYERS = {
            new Layer(
                    9.5f,
                    new float[] {0.0f, 0.15f, 0.45f, 1.1f, 3.5f, 8.0f, 15.0f, 22.0f, 30.0f},
                    new float[] {0.0f, 0.22f, 0.65f, 0.90f, 1.0f, 1.0f, 0.90f, 0.55f, 0.0f},
                    24.0f, 0.16f, 0.0085f, 0.00035f, 0.0018f, 0.48f, 0.77f, 0.13f),
            new Layer(
                    4.5f,
                    new float[] {0.0f, 0.10f, 0.28f, 0.65f, 1.5f, 3.2f, 6.5f, 10.5f, 15.0f},
                    new float[] {0.0f, 0.30f, 0.70f, 0.92f, 1.0f, 1.0f, 0.95f, 0.60f, 0.0f},
                    16.0f, 0.20f, 0.0120f, 0.00050f, 0.0024f, 0.65f, 0.31f, 0.57f)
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
     * Draws the overhead snow canopy for one weather sheet pass.
     *
     * @param lightTexture     vanilla lightmap wrapper (re-enabled around the canopy draw)
     * @param texture          active snow sheet (vanilla, dense or blizzard)
     * @param passAlpha        opacity of the current cross-fade pass (1.0 when settled)
     * @param virtualTimeTicks weather virtual clock including the interpolated speed
     * @param coherence        interpolated flow coherence (0 = random snow, 1 = blizzard)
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
            int packedLight = LevelRenderer.getLightColor(level, BlockPos.containing(camX, camY, camZ));
            int blockLight = packedLight & 0xFFFF;
            int skyLight = (packedLight >>> 16) & 0xFFFF;
            // Same brightness shaping vanilla snow columns use for their vertices.
            int lightBlock = (blockLight * 3 + 240) / 4;
            int lightSky = (skyLight * 3 + 240) / 4;
            float clampedCoherence = Math.max(0.0f, Math.min(1.0f, coherence));

            if (!activationLogged) {
                activationLogged = true;
                LOGGER.info("[snow] overhead snow-sheet canopy active: layers={} segments={} sheet={}",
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
                    emitLayer(buffer, layer, virtualTimeTicks, clampedCoherence, lightBlock, lightSky);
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
                                  float coherence, int lightBlock, int lightSky) {
        double fallTime = virtualTimeTicks * layer.fallUvPerTick;
        float fallPhase = (float) (fallTime - Math.floor(fallTime));
        double swirlTime = virtualTimeTicks * (layer.swirlBase + layer.swirlCoherence * coherence);
        float swirlPhase = (float) (swirlTime - Math.floor(swirlTime));

        float[] radii = layer.radii;
        float[] profile = layer.alphaProfile;
        for (int ring = 0; ring + 1 < radii.length; ring++) {
            float innerRadius = radii[ring];
            float outerRadius = radii[ring + 1];
            float innerAlpha = profile[ring] * layer.opacity;
            float outerAlpha = profile[ring + 1] * layer.opacity;
            float innerV = innerRadius * layer.vScale - fallPhase + layer.vOffset;
            float outerV = outerRadius * layer.vScale - fallPhase + layer.vOffset;

            for (int segment = 0; segment < SEGMENTS; segment++) {
                float u0 = (float) segment / (float) SEGMENTS * layer.uRepeat
                        + layer.uOffset + swirlPhase;
                float u1 = (float) (segment + 1) / (float) SEGMENTS * layer.uRepeat
                        + layer.uOffset + swirlPhase;

                float innerX0 = COS[segment] * innerRadius;
                float innerZ0 = SIN[segment] * innerRadius;
                float innerX1 = COS[segment + 1] * innerRadius;
                float innerZ1 = SIN[segment + 1] * innerRadius;
                float outerX0 = COS[segment] * outerRadius;
                float outerZ0 = SIN[segment] * outerRadius;
                float outerX1 = COS[segment + 1] * outerRadius;
                float outerZ1 = SIN[segment + 1] * outerRadius;

                // Two triangles per wedge (quads with the degenerate center ring are harmless:
                // its inner vertices are coincident and fully transparent there).
                buffer.vertex(innerX0, layer.height, innerZ0).uv(u0, innerV)
                        .color(1.0f, 1.0f, 1.0f, innerAlpha).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(innerX1, layer.height, innerZ1).uv(u1, innerV)
                        .color(1.0f, 1.0f, 1.0f, innerAlpha).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(outerX1, layer.height, outerZ1).uv(u1, outerV)
                        .color(1.0f, 1.0f, 1.0f, outerAlpha).uv2(lightBlock, lightSky).endVertex();
                buffer.vertex(outerX0, layer.height, outerZ0).uv(u0, outerV)
                        .color(1.0f, 1.0f, 1.0f, outerAlpha).uv2(lightBlock, lightSky).endVertex();
            }
        }
    }

    private static final class Layer {
        final float height;
        final float[] radii;
        final float[] alphaProfile;
        final float uRepeat;
        final float vScale;
        final float fallUvPerTick;
        final float swirlBase;
        final float swirlCoherence;
        final float opacity;
        final float uOffset;
        final float vOffset;

        Layer(float height, float[] radii, float[] alphaProfile, float uRepeat, float vScale,
              float fallUvPerTick, float swirlBase, float swirlCoherence, float opacity,
              float uOffset, float vOffset) {
            this.height = height;
            this.radii = radii;
            this.alphaProfile = alphaProfile;
            this.uRepeat = uRepeat;
            this.vScale = vScale;
            this.fallUvPerTick = fallUvPerTick;
            this.swirlBase = swirlBase;
            this.swirlCoherence = swirlCoherence;
            this.opacity = opacity;
            this.uOffset = uOffset;
            this.vOffset = vOffset;
        }
    }

    private SnowCanopyRenderer() {
    }
}
