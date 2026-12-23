package com.snow.mixin;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Diagnostic: prints a stack trace the first time the vanilla dirt backdrop
 * texture is blitted, so the log names the real caller. Holds no state and
 * changes nothing - remove once the backdrop source is understood.
 */
@Mixin(GuiGraphics.class)
public abstract class GuiGraphicsTraceMixin {
    private static boolean snow$traced;

    @Inject(method = "blit(Lnet/minecraft/resources/ResourceLocation;IIFFIIII)V",
            at = @At("HEAD"))
    private void snow$traceBlit(ResourceLocation texture, int x, int y, float u, float v,
                                int width, int height, int textureWidth, int textureHeight,
                                CallbackInfo callback) {
        snow$check(texture);
    }

    @Inject(method = "blit(Lnet/minecraft/resources/ResourceLocation;IIIIII)V",
            at = @At("HEAD"))
    private void snow$traceBlitShort(ResourceLocation texture, int x, int y, int u, int v,
                                     int width, int height, CallbackInfo callback) {
        snow$check(texture);
    }

    private static void snow$check(ResourceLocation texture) {
        if (snow$traced || !texture.getPath().contains("options_background")) {
            return;
        }
        snow$traced = true;
        new Exception("[snow] dirt backdrop texture blitted here").printStackTrace();
    }
}
