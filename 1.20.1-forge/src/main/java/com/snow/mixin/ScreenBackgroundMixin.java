package com.snow.mixin;

import com.mojang.logging.LogUtils;
import com.snow.client.MenuWorldController;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Replaces the vanilla dirt / gradient screen background with a dimmed view of
 * the world rendered behind the screen, whenever the menu world is active - so
 * every screen (world list, create world, options, ...) shows the world instead
 * of the Minecraft backdrop texture. The world list always gets the treatment:
 * black while the menu world is still loading, the dimmed world once it is in.
 * Logs one line per screen class so logs/latest.log shows what was hit.
 */
@Mixin(Screen.class)
public abstract class ScreenBackgroundMixin {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> SNOW$SEEN =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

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

    /**
     * 1.20.1 pauses the integrated server when the open screen says it is a
     * pause screen (Screen.isPauseScreen defaults to true) - that froze the
     * menu world on the world list. Keep the world running everywhere except
     * the actual pause menu.
     */
    @Inject(method = "isPauseScreen", at = @At("HEAD"), cancellable = true)
    private void snow$keepMenuWorldTicking(CallbackInfoReturnable<Boolean> callback) {
        if (MenuWorldController.menuWorldActive() && !((Object) this instanceof PauseScreen)) {
            callback.setReturnValue(false);
        }
    }

    private boolean replace() {
        boolean always = (Object) this instanceof SelectWorldScreen
                || (Object) this instanceof JoinMultiplayerScreen;
        boolean replace = MenuWorldController.menuWorldActive() || always;
        String key = ((Object) this).getClass().getSimpleName() + " active="
                + MenuWorldController.menuWorldActive() + " replace=" + replace;
        if (SNOW$SEEN.add(key)) {
            LOGGER.info("[snow] background call on {}", key);
        }
        return replace;
    }

    private void draw(GuiGraphics graphics) {
        Screen screen = (Screen) (Object) this;
        int color = MenuWorldController.menuWorldActive() ? 0x50000000 : 0xFF000000;
        graphics.fill(0, 0, screen.width, screen.height, color);
    }
}
