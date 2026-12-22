package com.snow.mixin;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the Singleplayer world-list background with a dimmed view of the
 * world already rendered behind the screen (solid black when no world is in),
 * so the menu world is visible there too.
 */
@Mixin(Screen.class)
public abstract class ScreenBackgroundMixin {

    @Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
    private void snow$selectWorldBackground(GuiGraphics graphics, CallbackInfo callback) {
        if (!((Object) this instanceof SelectWorldScreen screen)) {
            return;
        }
        graphics.fill(0, 0, screen.width, screen.height, 0x33000000);
        callback.cancel();
    }

    @Inject(method = "renderDirtBackground", at = @At("HEAD"), cancellable = true)
    private void snow$selectWorldDirtBackground(GuiGraphics graphics, CallbackInfo callback) {
        if (!((Object) this instanceof SelectWorldScreen screen)) {
            return;
        }
        graphics.fill(0, 0, screen.width, screen.height, 0x33000000);
        callback.cancel();
    }
}
