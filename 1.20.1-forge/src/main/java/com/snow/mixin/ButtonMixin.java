package com.snow.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws every vanilla button on the Snow screens as a transparent black box
 * with white text - brighter on hover and brightest while focused (clicked) -
 * instead of the vanilla button texture. Other screens keep vanilla buttons.
 * Targets {@link AbstractButton} because 1.20.1 declares
 * {@code renderWidget(GuiGraphics, int, int, float)} there, not in Button.
 */
@Mixin(AbstractButton.class)
public abstract class ButtonMixin extends AbstractWidget {

    protected ButtonMixin(int x, int y, int width, int height, Component message) {
        super(x, y, width, height, message);
    }

    @Inject(method = "renderWidget", at = @At("HEAD"), cancellable = true)
    private void snow$renderCustom(GuiGraphics graphics, int mouseX, int mouseY,
                                  float partialTick, CallbackInfo callback) {
        Screen screen = Minecraft.getInstance().screen;
        if (!(screen instanceof TitleScreen) && !(screen instanceof SelectWorldScreen)) {
            return;
        }
        int alpha = 0x80;
        if (this.isHovered()) {
            alpha = 0xC0;
        }
        if (this.isFocused()) {
            alpha = 0xE8;
        }
        graphics.fill(this.getX(), this.getY(), this.getX() + this.width,
                this.getY() + this.height, alpha << 24);
        if (this.isHoveredOrFocused()) {
            int frame = 0x60FFFFFF;
            graphics.fill(this.getX(), this.getY(),
                    this.getX() + this.width, this.getY() + 1, frame);
            graphics.fill(this.getX(), this.getY() + this.height - 1,
                    this.getX() + this.width, this.getY() + this.height, frame);
            graphics.fill(this.getX(), this.getY(),
                    this.getX() + 1, this.getY() + this.height, frame);
            graphics.fill(this.getX() + this.width - 1, this.getY(),
                    this.getX() + this.width, this.getY() + this.height, frame);
        }
        graphics.drawCenteredString(Minecraft.getInstance().font, this.getMessage(),
                this.getX() + this.width / 2, this.getY() + (this.height - 8) / 2, 0xFFFFFF);
        callback.cancel();
    }
}
