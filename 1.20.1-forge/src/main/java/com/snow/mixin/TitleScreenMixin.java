package com.snow.mixin;

import com.snow.client.MenuWorldController;
import com.snow.client.SnowMenuBackground;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.PanoramaRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Replaces only the panorama draw call inside {@code TitleScreen.render}, leaving the
 * logo, splash text, warning label, buttons and accessibility behavior untouched.
 *
 * <p>The target is the single {@code PanoramaRenderer.render(FF)V} invocation
 * (verified against the 1.20.1 client bytecode).</p>
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {

    @Redirect(
            method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/PanoramaRenderer;render(FF)V"))
    private void snow$replacePanorama(PanoramaRenderer panorama, float partialTick, float fade) {
        if (MenuWorldController.menuWorldActive()) {
            return; // the real world is already rendered behind the menu
        }
        SnowMenuBackground.render();
    }
}
