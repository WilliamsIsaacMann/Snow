package com.snow.mixin;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Diagnostic: logs one line per unique (screen, texture) pair blitted, with the
 * calling class, so logs/latest.log shows exactly what every screen draws.
 * Holds no state that matters and changes nothing - remove once the backdrop
 * source is understood.
 */
@Mixin(GuiGraphics.class)
public abstract class GuiGraphicsTraceMixin {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> SNOW$SEEN =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

    @Inject(method = "blit(Lnet/minecraft/resources/ResourceLocation;IIFFIIII)V",
            at = @At("HEAD"))
    private void snow$traceBlit9(ResourceLocation texture, int x, int y, float u, float v,
                                 int width, int height, int textureWidth, int textureHeight,
                                 CallbackInfo callback) {
        snow$log(texture);
    }

    @Inject(method = "blit(Lnet/minecraft/resources/ResourceLocation;IIIFFIIII)V",
            at = @At("HEAD"))
    private void snow$traceBlit10(ResourceLocation texture, int x, int y, int blitOffset,
                                  float u, float v, int width, int height,
                                  int textureWidth, int textureHeight, CallbackInfo callback) {
        snow$log(texture);
    }

    @Inject(method = "blit(Lnet/minecraft/resources/ResourceLocation;IIIIII)V",
            at = @At("HEAD"))
    private void snow$traceBlit7(ResourceLocation texture, int x, int y, int u, int v,
                                 int width, int height, CallbackInfo callback) {
        snow$log(texture);
    }

    private static void snow$log(ResourceLocation texture) {
        String path = texture.toString();
        if (path.contains("/font/")) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        String screen = minecraft.screen == null
                ? "none" : minecraft.screen.getClass().getSimpleName();
        if (!SNOW$SEEN.add(screen + "|" + path)) {
            return;
        }
        String caller = "?";
        for (StackTraceElement element : new Throwable().getStackTrace()) {
            if (!element.getClassName().startsWith("net.minecraft.client.gui.GuiGraphics")) {
                caller = element.getClassName() + "." + element.getMethodName();
                break;
            }
        }
        LOGGER.info("[snow] blit screen={} texture={} caller={}", screen, path, caller);
    }
}
