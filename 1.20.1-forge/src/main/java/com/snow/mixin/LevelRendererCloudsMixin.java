package com.snow.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.snow.client.SnowCloudRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla clouds in gameplay overworlds with the realistic snow-weather cloud decks
 * ({@link SnowCloudRenderer}): vanilla {@code LevelRenderer.renderClouds} is cancelled whenever
 * the custom renderer owns the frame. Clear weather draws no clouds at all; snowing weather
 * draws the real-world cloud type for the current weather tier (stratus, thicker stratus,
 * nimbostratus, blizzard deck + scud) with the shared atmosphere palette. The title-screen menu
 * world and other dimensions keep vanilla clouds untouched.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererCloudsMixin {
    @Inject(
            method = "renderClouds(Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;FDDD)V",
            at = @At("HEAD"),
            cancellable = true)
    private void snow$replaceClouds(PoseStack poseStack, Matrix4f matrix, float partialTick,
                                    double camX, double camY, double camZ, CallbackInfo callback) {
        try {
            if (SnowCloudRenderer.render(poseStack, matrix, partialTick, camX, camY, camZ)) {
                callback.cancel();
            }
        } catch (Throwable failure) {
            SnowCloudRenderer.logErrorOnce("[snow] cloud hook failed - vanilla clouds stay cancelled",
                    failure);
        }
    }
}
