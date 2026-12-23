package com.snow.mixin;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Removes the vanilla dirt backdrop that {@code AbstractSelectionList.render}
 * draws behind every list (the world list included). Found with the blit
 * trace: caller was AbstractSelectionList.m_88315_ blitting
 * minecraft:textures/gui/options_background.png.
 */
@Mixin(AbstractSelectionList.class)
public abstract class SelectionListBackgroundMixin {

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;blit(Lnet/minecraft/resources/ResourceLocation;IIFFIIII)V"))
    private void snow$skipDirt(GuiGraphics graphics, ResourceLocation texture, int x, int y,
                               float u, float v, int width, int height,
                               int textureWidth, int textureHeight) {
        if (texture.getPath().contains("options_background")) {
            return;
        }
        graphics.blit(texture, x, y, u, v, width, height, textureWidth, textureHeight);
    }
}
