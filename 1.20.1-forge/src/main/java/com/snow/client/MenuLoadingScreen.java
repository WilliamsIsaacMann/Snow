package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snow.Constants;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Full-black loading screen shown while the menu world loads in the background.
 *
 * <p>A pulsing "Snow" title with animated dots indicates the client is still
 * working. Once the world is ready the black cover fades out over the already
 * rendered world, then {@link MenuWorldController} switches to the title screen.
 * Deliberately not a pause screen: pausing would stop the integrated server
 * from finishing the load. No widgets, no escape handling.</p>
 */
public final class MenuLoadingScreen extends Screen {
    private static final ResourceLocation SNOWFLAKE =
            new ResourceLocation(Constants.MODID, "textures/gui/snowflake.png");
    private static final float FADE_SECONDS = 1.6f;
    private static final int TITLE_COLOR = 0xE8EEF2;

    private boolean worldReady;
    private float fadeSeconds;

    public MenuLoadingScreen() {
        super(Component.translatable("menu.snow.loading"));
    }

    public void worldReady() {
        this.worldReady = true;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        long now = Util.getMillis();
        if (!this.worldReady) {
            graphics.fill(0, 0, this.width, this.height, 0xFF000000);
            drawTitle(graphics, now, 1.0f);
            return;
        }
        this.fadeSeconds += partialTick / 20.0f;
        float t = Math.min(1.0f, this.fadeSeconds / FADE_SECONDS);
        int coverAlpha = (int) ((1.0f - t) * 255.0f);
        graphics.fill(0, 0, this.width, this.height, coverAlpha << 24);
        drawTitle(graphics, now, 1.0f - t);
        if (t >= 1.0f) {
            MenuWorldController.onFadeComplete();
        }
    }

    private void drawTitle(GuiGraphics graphics, long now, float alpha) {
        float pulse = 0.65f + 0.35f * (float) Math.sin(now / 500.0);
        int dots = (int) ((now / 380L) % 4L);
        String text = "Snow" + ".".repeat(Math.max(0, dots));
        int textAlpha = (int) (Math.max(0.0f, Math.min(1.0f, pulse * alpha)) * 255.0f);
        int color = (textAlpha << 24) | TITLE_COLOR;

        graphics.pose().pushPose();
        graphics.pose().scale(3.0f, 3.0f, 1.0f);
        graphics.drawString(this.font, text,
                (this.width / 3 - this.font.width(text) / 2),
                this.height / 3 - 10, color, false);
        graphics.pose().popPose();

        float flakeAlpha = Math.max(0.0f, Math.min(1.0f, alpha));
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, flakeAlpha);
        for (int i = 0; i < 36; i++) {
            float speed = 10.0f + (i % 6) * 5.0f;
            float x = ((i * 47) % 101) / 101.0f * this.width;
            float y = (now / 1000.0f * speed + i * 61.0f) % this.height;
            int size = 3 + i % 3;
            graphics.blit(SNOWFLAKE, (int) x, (int) y, 0, 0, size, size, 16, 16);
        }
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }
}
