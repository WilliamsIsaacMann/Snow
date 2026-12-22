package com.snow.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Snow's own title-screen button: a transparent black box with white text,
 * no vanilla button texture.
 */
public final class SnowButton extends Button {
    private static final int BOX_ALPHA = 0x80;
    private static final int BOX_ALPHA_HOVERED = 0xB0;
    private static final int TEXT_COLOR = 0xFFFFFF;

    public SnowButton(int x, int y, int width, int height, Component message, OnPress onPress) {
        super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int alpha = this.isHoveredOrFocused() ? BOX_ALPHA_HOVERED : BOX_ALPHA;
        graphics.fill(this.getX(), this.getY(), this.getX() + this.width,
                this.getY() + this.height, alpha << 24);
        graphics.drawCenteredString(Minecraft.getInstance().font, this.getMessage(),
                this.getX() + this.width / 2, this.getY() + (this.height - 8) / 2, TEXT_COLOR);
    }
}
