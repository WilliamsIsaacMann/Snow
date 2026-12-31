package com.snow.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.snow.client.FrameProfiler;
import com.snow.client.SnowFogVolumeRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Renders the custom 3D volumetric white fog shells around the camera at the very end of
 * {@code LevelRenderer.renderLevel} - after terrain, entities, translucent geometry, particles,
 * clouds and weather, but before the first-person hand and HUD. Scene depth is still intact, so
 * the depth-tested shells cover everything around the player (ground, horizon and sky) while
 * remaining completely inactive in normal worlds, other dimensions and underwater.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererFogVolumeMixin {
    private static final String RENDER_LEVEL =
            "renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZ"
                    + "Lnet/minecraft/client/Camera;"
                    + "Lnet/minecraft/client/renderer/GameRenderer;"
                    + "Lnet/minecraft/client/renderer/LightTexture;"
                    + "Lorg/joml/Matrix4f;)V";

    @Inject(method = RENDER_LEVEL, at = @At("HEAD"))
    private void snow$beginFrameLagProfile(PoseStack poseStack, float partialTick,
                                           long finishNanoTime, boolean renderBlockOutline,
                                           Camera camera, GameRenderer gameRenderer,
                                           LightTexture lightTexture, Matrix4f projectionMatrix,
                                           CallbackInfo callback) {
        FrameProfiler.beginFrame();
    }

    @Inject(method = RENDER_LEVEL, at = @At("TAIL"))
    private void snow$renderVolumeFog(PoseStack poseStack, float partialTick, long finishNanoTime,
                                      boolean renderBlockOutline, Camera camera,
                                      GameRenderer gameRenderer, LightTexture lightTexture,
                                      Matrix4f projectionMatrix, CallbackInfo callback) {
        try {
            SnowFogVolumeRenderer.render(camera, partialTick);
        } finally {
            FrameProfiler.endFrame();
        }
    }
}
