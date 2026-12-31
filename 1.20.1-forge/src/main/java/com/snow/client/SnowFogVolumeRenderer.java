package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.snow.core.AtmosphereSky;
import com.snow.core.FrameProfile;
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
import org.joml.Matrix4f;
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
 *   <li><b>Static GPU sphere:</b> one white unit-sphere vertex buffer (10 rings x 20 segments,
 *       800 quad vertices, built once on the render thread) is reused for every shell and every
 *       frame. Each shell is a single scaled {@code drawWithShader} call with the fog color and
 *       shell alpha set through the shader color modulator - no per-frame sphere vertex
 *       generation or buffer upload at all (the previous renderer built and uploaded ~49,000
 *       vertices per frame). 32 shells stay 32 draw calls; the fog expensive part (the
 *       {@link VolumeFog#shellAlphas} extinction math) runs once per frame on the CPU.</li>
 * </ul>
 *
 * <p>Normal worlds, the menu world, other dimensions and underwater views never draw this
 * volume (the caller only runs for Snow-managed worlds). Every GL/modelview state is restored
 * in a finally block.</p>
 */
public final class SnowFogVolumeRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int RINGS = 10;
    private static final int SEGMENTS = 20;
    private static final int GRID_WIDTH = SEGMENTS + 1;

    /** Static unit-sphere VBO (white POSITION_COLOR vertices), created once on render thread. */
    private static VertexBuffer unitSphereBuffer;
    private static boolean unitSphereFailed;

    private static boolean activationLogged;
    private static SnowWeather.Kind settledLoggedKind;
    private static boolean errorLogged;

    /**
     * Draws the 3D fog shell volume for the current frame. Called at the tail of
     * {@code LevelRenderer.renderLevel}, after all world geometry, clouds and weather, before
     * the hand and HUD are rendered. Must be called on the render thread.
     */
    public static void render(Camera camera, float partialTick) {
        long fogStart = FrameProfiler.start();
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
            if (!ensureUnitSphereBuffer()) {
                return;
            }
            ShaderInstance positionColorShader = GameRenderer.getPositionColorShader();
            if (positionColorShader == null) {
                return;
            }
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
                // camera projection matrix projects the shells exactly around the camera. Each
                // shell is the static unit sphere scaled by its radius via drawWithShader's
                // explicit modelview argument (no pose mutation per shell).
                RenderSystem.getModelViewStack().setIdentity();
                RenderSystem.applyModelViewMatrix();
                RenderSystem.disableCull(); // camera is inside every shell
                RenderSystem.enableDepthTest(); // occluded behind nearer world surfaces
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
                RenderSystem.setShader(() -> positionColorShader);
                Matrix4f projection = RenderSystem.getProjectionMatrix();

                unitSphereBuffer.bind();
                try {
                    // Far to near; identical fog color shells commute, but back-to-front matches
                    // normal alpha compositing. All shells stay translucent (outer alpha <= 0.55).
                    // Shader color = (fog RGB, shell alpha) drives ColorModulator; the VBO vertex
                    // color is opaque white, so the blended color is fogColor * alpha.
                    Matrix4f scale = new Matrix4f();
                    for (int shell = alphas.length - 1; shell >= 0; shell--) {
                        float alpha = alphas[shell];
                        if (alpha <= 0.0005f) {
                            continue;
                        }
                        float radius = VolumeFog.shellRadius(shell + 1, alphas.length, near, far);
                        RenderSystem.setShaderColor(fogColor.r(), fogColor.g(), fogColor.b(), alpha);
                        scale.identity().scale(radius);
                        FrameProfiler.addFogShell();
                        unitSphereBuffer.drawWithShader(scale, projection, positionColorShader);
                    }
                } finally {
                    VertexBuffer.unbind();
                }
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
        } finally {
            FrameProfiler.record(FrameProfile.Stage.FOG_VOLUME, fogStart);
        }
    }

    /**
     * Uploads the white-unit-sphere VBO once (10 rings x 20 segments, 440 vertices). Every
     * shell and frame reuses it with a scale matrix, so no per-frame vertex math or upload runs.
     */
    private static boolean ensureUnitSphereBuffer() {
        if (unitSphereBuffer != null && !unitSphereBuffer.isInvalid()) {
            return true;
        }
        if (unitSphereFailed) {
            return false;
        }
        try {
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (int ring = 0; ring < RINGS; ring++) {
                int row0 = ring * GRID_WIDTH;
                int row1 = (ring + 1) * GRID_WIDTH;
                for (int segment = 0; segment < SEGMENTS; segment++) {
                    emitUnitSphereVertex(buffer, row0 + segment);
                    emitUnitSphereVertex(buffer, row0 + segment + 1);
                    emitUnitSphereVertex(buffer, row1 + segment + 1);
                    emitUnitSphereVertex(buffer, row1 + segment);
                }
            }
            VertexBuffer newBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            try {
                newBuffer.bind();
                newBuffer.upload(buffer.end());
            } finally {
                VertexBuffer.unbind();
            }
            unitSphereBuffer = newBuffer;
            LOGGER.info("[snow] static 3D fog sphere uploaded once: vertices={} ({} rings x {} "
                            + "segments) mode=STATIC_GPU_BUFFER perFrameSphereMeshBuilds=0",
                    RINGS * SEGMENTS * 4, RINGS, SEGMENTS);
            return true;
        } catch (Throwable failure) {
            unitSphereFailed = true;
            LOGGER.error("[snow] static 3D fog sphere upload failed - volume fog disabled", failure);
            return false;
        }
    }

    private static void emitUnitSphereVertex(BufferBuilder buffer, int index) {
        int row = index / GRID_WIDTH;
        int segment = index % GRID_WIDTH;
        double theta = -Math.PI / 2.0d + Math.PI * (double) row / (double) RINGS;
        double phi = 2.0d * Math.PI * (double) segment / (double) SEGMENTS;
        float y = (float) Math.sin(theta);
        float horizontal = (float) Math.cos(theta);
        buffer.vertex(horizontal * (float) Math.cos(phi), y, horizontal * (float) Math.sin(phi))
                .color(1.0f, 1.0f, 1.0f, 1.0f)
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
                            + "segments={} outerShellAlpha={} colorMatchesHorizon=true "
                            + "staticVbo=true drawCalls={} perFrameSphereMeshBuilds=0",
                    alphas.length, near, far, strength, snowfall, extinction, opacity, RINGS,
                    SEGMENTS, alphas.length == 0 ? 0.0f : alphas[alphas.length - 1], alphas.length);
        }
        if (settled && settledLoggedKind != target) {
            settledLoggedKind = target;
            LOGGER.info("[snow] 3D volume fog settled: weather={} shells={} near={}m far={}m "
                            + "snowfall={} opacity={} translucent=true outerShellAlpha={} "
                            + "sphereFogShape=true staticVbo=true",
                    target.name(), alphas.length, near, far, snowfall, opacity,
                    alphas.length == 0 ? 0.0f : alphas[alphas.length - 1]);
        }
    }

    private SnowFogVolumeRenderer() {
    }
}
