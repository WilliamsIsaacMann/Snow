package com.snow.mixin;

import com.snow.client.MenuWorldController;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the vanilla dirt / gradient screen background with a dimmed view of
 * the world rendered behind the screen, whenever the menu world is active - so
 * every screen (world list, create world, options, ...) shows the world instead
 * of the Minecraft backdrop texture. The world list always gets the treatment:
 * black while the menu world is still loading, the dimmed world once it is in.
 */
@Mixin(Screen.class)
public abstract class ScreenBackgroundMixin {

    @Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
    private void snow$worldBackground(GuiGraphics graphics, CallbackInfo callback) {
        if (replace()) {
            draw(graphics);
            callback.cancel();
        }
    }

    @Inject(method = "renderDirtBackground", at = @At("HEAD"), cancellable = true)
    private void snow$worldDirtBackground(GuiGraphics graphics, CallbackInfo callback) {
        if (replace()) {
            draw(graphics);
            callback.cancel();
        }
    }

    private boolean replace() {
        return MenuWorldController.menuWorldActive()
                || (Object) this instanceof SelectWorldScreen;
    }

    private void draw(GuiGraphics graphics) {
        Screen screen = (Screen) (Object) this;
        int color = MenuWorldController.menuWorldActive() ? 0x50000000 : 0xFF000000;
        graphics.fill(0, 0, screen.width, screen.height, color);
    }
}
