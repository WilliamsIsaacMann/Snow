package com.snow.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.snow.client.SnowSkyRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla sky rendering with the realistic atmospheric sky, Milky Way star field and
 * sun/moon ({@link SnowSkyRenderer}) in gameplay overworlds. The vanilla {@code renderSky} method
 * is cancelled after our renderer drew the frame; its {@code setupFog} runnable is invoked first
 * exactly like vanilla does. The title-screen menu world, other dimensions and underwater views
 * return early and keep vanilla sky rendering untouched.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererSkyMixin {
    @Inject(
            method = "renderSky(Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;F"
                    + "Lnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void snow$replaceSky(PoseStack poseStack, Matrix4f matrix, float partialTick,
                                 Camera camera, boolean isFoggy, Runnable setupFog,
                                 CallbackInfo callback) {
        try {
            if (!SnowSkyRenderer.shouldReplace(camera, isFoggy)) {
                return;
            }
            setupFog.run();
            SnowSkyRenderer.render(poseStack, matrix, partialTick, camera);
            callback.cancel();
        } catch (Throwable failure) {
            SnowSkyRenderer.logErrorOnce("[snow] sky renderer hook failed - keeping vanilla sky",
                    failure);
        }
    }
}
