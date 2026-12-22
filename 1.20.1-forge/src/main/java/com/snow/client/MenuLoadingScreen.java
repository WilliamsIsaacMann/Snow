package com.snow.client;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * White loading screen shown while the menu world loads in the background.
 *
 * <p>One second after it appears, an icy "loading ." / "loading .." /
 * "loading ..." line starts cycling to show the client is still working.
 * Once the world is ready the white cover fades out over the already rendered
 * world, then {@link MenuWorldController} switches to the title screen.
 * Deliberately not a pause screen: pausing would stop the integrated server
 * from finishing the load. No widgets, no escape handling.</p>
 */
public final class MenuLoadingScreen extends Screen {
    private static final float FADE_SECONDS = 1.6f;
    private static final long TEXT_DELAY_MILLIS = 1000L;
    private static final long DOT_INTERVAL_MILLIS = 400L;
    private static final int TEXT_COLOR = 0xBFEFFF;

    private final long createdAt = Util.getMillis();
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
        float alpha = 1.0f;
        if (this.worldReady) {
            this.fadeSeconds += partialTick / 20.0f;
            float t = Math.min(1.0f, this.fadeSeconds / FADE_SECONDS);
            alpha = 1.0f - t;
            if (t >= 1.0f) {
                MenuWorldController.onFadeComplete();
            }
        }

        int backgroundAlpha = (int) (Math.max(0.0f, alpha) * 255.0f);
        graphics.fill(0, 0, this.width, this.height, (backgroundAlpha << 24) | 0xFFFFFF);

        if (now - this.createdAt >= TEXT_DELAY_MILLIS) {
            int dots = (int) ((now / DOT_INTERVAL_MILLIS) % 3L) + 1;
            String text = "loading " + ".".repeat(dots);
            float pulse = 0.75f + 0.25f * (float) Math.sin(now / 600.0);
            int textAlpha = (int) (Math.max(0.0f, alpha * pulse) * 255.0f);
            graphics.pose().pushPose();
            graphics.pose().scale(2.0f, 2.0f, 1.0f);
            graphics.drawString(this.font, text,
                    this.width / 4 - this.font.width(text) / 2,
                    this.height / 4 - 4,
                    (textAlpha << 24) | TEXT_COLOR, true);
            graphics.pose().popPose();
        }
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
