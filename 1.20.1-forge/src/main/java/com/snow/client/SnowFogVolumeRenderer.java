package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.snow.core.AtmosphereSky;
import com.snow.core.VolumeFog;
import com.snow.core.WeatherFog;
import com.snow.worldgen.SnowWeather;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import org.slf4j.Logger;

/**
 * Custom camera-centered <b>3D volumetric weather fog</b> for Snow worlds.
 *
 * <p>Vanilla fog planes only blend terrain/particle fragments toward fog color by distance and
 * never fill the air or sky around the player. This renderer draws a stack of concentric
 * translucent spheres around the camera after the whole world (terrain, entities, clouds,
 * weather, particles) has been rendered, with depth testing enabled against the scene depth
 * buffer and depth writes off:</p>
 *
 * <ul>
 *   <li>For each pixel, shells whose radius is closer than the visible scene surface pass the
 *       depth test and blend fog-colored haze over it; shells behind the visible surface are
 *       occluded. The accumulated opacity follows the real exponential extinction from
 *       {@link WeatherFog} (Koschmieder / Beer-Lambert, {@link VolumeFog#shellAlphas}), growing
 *       from the camera out to the meteorological visibility (plain snow 1024 m, medium 220 m,
 *       heavy 88 m, blizzard 24 m), scaled by the snowfall amount.</li>
 *   <li>The volume is always translucent: its opacity cap grows linearly from a subtle 10%
 *       light-snow veil (plain snow) through 25% medium and 40% heavy to the accepted 55%
 *       blizzard cap, so the outermost shell is a soft veil rather than an opaque wall and the
 *       sky keeps its depth.</li>
 *   <li>Every shell uses the atmospheric fog color (the sky horizon color from
 *       {@link AtmosphereSky}: neutral near-white by day, neutral dim gray at night), so the
 *       fog shells, terrain fog, cloud horizon and sky dome converge to one color instead of a
 *       detached white band.</li>
 *   <li>All shells are emitted into one position_color buffer in a single draw call (32 shells
 *       x 12 rings x 32 segments), and every GL/modelview state is restored in a finally
 *       block.</li>
 * </ul>
 *
 * <p>Normal worlds, the menu world, other dimensions and underwater views never draw this
 * volume (the caller only runs for Snow-managed worlds).</p>
 */
public final class SnowFogVolumeRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int RINGS = 12;
    private static final int SEGMENTS = 32;
    private static final int GRID_WIDTH = SEGMENTS + 1;
    private static final float[] UNIT_X;
    private static final float[] UNIT_Y;
    private static final float[] UNIT_Z;

    static {
        int gridSize = (RINGS + 1) * GRID_WIDTH;
        UNIT_X = new float[gridSize];
        UNIT_Y = new float[gridSize];
        UNIT_Z = new float[gridSize];
        for (int ring = 0; ring <= RINGS; ring++) {
            double theta = -Math.PI / 2.0d + Math.PI * (double) ring / (double) RINGS;
            float y = (float) Math.sin(theta);
            float horizontal = (float) Math.cos(theta);
            for (int segment = 0; segment <= SEGMENTS; segment++) {
                double phi = 2.0d * Math.PI * (double) segment / (double) SEGMENTS;
                int index = ring * GRID_WIDTH + segment;
                UNIT_X[index] = horizontal * (float) Math.cos(phi);
                UNIT_Y[index] = y;
                UNIT_Z[index] = horizontal * (float) Math.sin(phi);
            }
        }
    }

    private static boolean activationLogged;
    private static SnowWeather.Kind settledLoggedKind;
    private static boolean errorLogged;

    /**
     * Draws the 3D fog shell volume for the current frame. Called at the tail of
     * {@code LevelRenderer.renderLevel}, after all world geometry, clouds and weather, before
     * the hand and HUD are rendered. Must be called on the render thread.
     */
    public static void render(Camera camera, float partialTick) {
        try {
            if (camera == null || !ClientSnowWeather.isManaged()) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null || minecraft.level == null) {
                return;
            }
            ClientLevel level = minecraft.level;
            if (!Level.OVERWORLD.equals(level.dimension())
                    || camera.getFluidInCamera() != FogType.NONE) {
                return; // other dimensions and underwater fog stay untouched
            }
            float harshness = ClientSnowWeather.view().fogHarshness();
            float snowfall = ClientSnowWeather.snowfall(partialTick);
            float strength = VolumeFog.strength(harshness);
            float opacity = VolumeFog.opacity(harshness, snowfall);
            if (opacity <= 0.001f) {
                return; // clear weather has no volume fog
            }
            WeatherFog.Range range = WeatherFog.range(harshness, snowfall);
            float near = Math.max(0.0f, range.nearBlocks());
            float far = range.farBlocks();
            if (!Float.isFinite(near) || !Float.isFinite(far) || far <= near + 0.25f) {
                return;
            }
            float extinction = WeatherFog.extinction(harshness, snowfall);
            float[] alphas = VolumeFog.shellAlphas(near, far, extinction, opacity);
            AtmosphereSky.SkyColors colors = AtmosphereSky.compute(harshness, snowfall,
                    level.getDayTime(), partialTick);
            AtmosphereSky.RGB fogColor = colors.horizon();
            logIfNeeded(harshness, snowfall, strength, opacity, near, far, extinction, alphas);

            float[] previousColor = RenderSystem.getShaderColor();
            float previousRed = previousColor[0];
            float previousGreen = previousColor[1];
            float previousBlue = previousColor[2];
            float previousAlpha = previousColor[3];
            ShaderInstance previousShader = RenderSystem.getShader();
            RenderSystem.getModelViewStack().pushPose();
            try {
                // Camera-centered sphere geometry in eye space: identity modelview + the active
                // camera projection matrix projects the shells exactly around the camera.
                RenderSystem.getModelViewStack().setIdentity();
                RenderSystem.applyModelViewMatrix();
                RenderSystem.disableCull(); // camera is inside every shell
                RenderSystem.enableDepthTest(); // occluded behind nearer world surfaces
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

                BufferBuilder buffer = Tesselator.getInstance().getBuilder();
                buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                // Far to near; identical fog color shells commute, but back-to-front matches
                // normal alpha compositing. All shells stay translucent (outer alpha <= 0.55).
                for (int shell = alphas.length - 1; shell >= 0; shell--) {
                    float alpha = alphas[shell];
                    if (alpha <= 0.0005f) {
                        continue;
                    }
                    float radius = VolumeFog.shellRadius(shell + 1, alphas.length, near, far);
                    emitSphere(buffer, radius, alpha, fogColor);
                }
                BufferUploader.drawWithShader(buffer.end());
            } finally {
                RenderSystem.getModelViewStack().popPose();
                RenderSystem.applyModelViewMatrix();
                RenderSystem.setShaderColor(previousRed, previousGreen, previousBlue, previousAlpha);
                RenderSystem.enableCull();
                RenderSystem.disableBlend();
                RenderSystem.depthMask(true);
                RenderSystem.enableDepthTest();
                if (previousShader != null) {
                    RenderSystem.setShader(() -> previousShader);
                }
            }
        } catch (Throwable failure) {
            if (!errorLogged) {
                errorLogged = true;
                LOGGER.error("[snow] 3D volume fog shells failed - keeping terrain/particle fog only", failure);
            }
        }
    }

    private static void emitSphere(BufferBuilder buffer, float radius, float alpha,
                                   AtmosphereSky.RGB color) {
        for (int ring = 0; ring < RINGS; ring++) {
            int row0 = ring * GRID_WIDTH;
            int row1 = (ring + 1) * GRID_WIDTH;
            for (int segment = 0; segment < SEGMENTS; segment++) {
                int a = row0 + segment;
                int b = row0 + segment + 1;
                int c = row1 + segment + 1;
                int d = row1 + segment;
                vertex(buffer, a, radius, alpha, color);
                vertex(buffer, b, radius, alpha, color);
                vertex(buffer, c, radius, alpha, color);
                vertex(buffer, d, radius, alpha, color);
            }
        }
    }

    private static void vertex(BufferBuilder buffer, int gridIndex, float radius, float alpha,
                               AtmosphereSky.RGB color) {
        buffer.vertex(UNIT_X[gridIndex] * radius, UNIT_Y[gridIndex] * radius,
                        UNIT_Z[gridIndex] * radius)
                .color(color.r(), color.g(), color.b(), alpha)
                .endVertex();
    }

    private static void logIfNeeded(float harshness, float snowfall, float strength, float opacity,
                                    float near, float far, float extinction, float[] alphas) {
        SnowWeather.Kind target = ClientSnowWeather.targetKind();
        boolean settled = Math.abs(harshness - target.fogHarshness()) <= 0.0005f;
        if (!activationLogged) {
            activationLogged = true;
            LOGGER.info("[snow] 3D volume fog shells active: shells={} near={}m far={}m strength={} "
                            + "snowfall={} extinction={}/m opacity={} translucent=true shape=SPHERE "
                            + "depthTested=true covers=ground+horizon+sky+weather+entities rings={} "
                            + "segments={} outerShellAlpha={} colorMatchesHorizon=true",
                    alphas.length, near, far, strength, snowfall, extinction, opacity, RINGS,
                    SEGMENTS, alphas.length == 0 ? 0.0f : alphas[alphas.length - 1]);
        }
        if (settled && settledLoggedKind != target) {
            settledLoggedKind = target;
            LOGGER.info("[snow] 3D volume fog settled: weather={} shells={} near={}m far={}m "
                            + "snowfall={} opacity={} translucent=true outerShellAlpha={} "
                            + "sphereFogShape=true",
                    target.name(), alphas.length, near, far, snowfall, opacity,
                    alphas.length == 0 ? 0.0f : alphas[alphas.length - 1]);
        }
    }

    private SnowFogVolumeRenderer() {
    }
}
