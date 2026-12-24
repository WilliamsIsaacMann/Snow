package com.snow.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.snow.worldgen.SnowWorldRules;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No clouds in Snow-generated worlds: cancels {@code LevelRenderer.renderClouds} at its head
 * while {@link SnowWorldRules#isActive()} (the sky should be plain blue with snowfall only).
 * The menu world and normal worlds keep vanilla clouds.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererCloudsMixin {
    @Inject(
            method = "renderClouds(Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;FDDD)V",
            at = @At("HEAD"),
            cancellable = true)
    private void snow$noClouds(PoseStack poseStack, Matrix4f matrix, float partialTick,
                               double camX, double camY, double camZ, CallbackInfo callback) {
        if (SnowWorldRules.isActive()) {
            callback.cancel();
        }
    }
}
