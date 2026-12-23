package com.snow.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snow.client.MenuWorldController;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Replaces the vanilla title screen chrome with Snow's own look.
 *
 * <p>Render is cancelled at the head and redrawn: the world when it is behind
 * the menu, else black - plus the widget list, and a black cover that hides
 * everything (buttons included) until the menu world is actually rendered,
 * then fades out so world and buttons appear together. No logo, splash,
 * version block, Forge notice, copyright line or icon buttons. Buttons keep
 * their original place, size and action; their look comes from
 * {@link ButtonMixin}.</p>
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {
    private static final long FADE_MILLIS = 1500L;
    private static final long FAILED_GRACE_MILLIS = 5000L;
    private static long fadeStartedAt = -1L;
    private static long settledAt = -1L;

    protected TitleScreenMixin() {
        super(Component.empty());
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void snow$customizeWidgets(CallbackInfo callback) {
        // Keep every vanilla/Forge button in its original place; drop only the
        // icon buttons (accessibility, language) and the copyright button - the
        // copyright is a BUTTON widget added by init in 1.20.1, which is why
        // cancelling render alone did not remove it.
        List<GuiEventListener> doomed = new ArrayList<>();
        for (GuiEventListener child : this.children()) {
            if (child instanceof ImageButton) {
                doomed.add(child);
            } else if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget
                    && widget.getMessage().getString().startsWith("Copyright")) {
                doomed.add(child);
            }
        }
        for (GuiEventListener widget : doomed) {
            this.removeWidget(widget);
        }
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void snow$renderCustom(GuiGraphics graphics, int mouseX, int mouseY,
                                   float partialTick, CallbackInfo callback) {
        boolean worldActive = MenuWorldController.menuWorldActive();
        boolean settled = MenuWorldController.menuWorldSettled();
        long now = Util.getMillis();

        if (!settled) {
            settledAt = -1L;
            fadeStartedAt = -1L;
        } else if (settledAt < 0L) {
            settledAt = now;
        }
        // The fade only starts once the world is really rendered (or, if the
        // load failed, a few seconds after giving up) so the buttons fade in
        // together with the cover instead of appearing instantly.
        boolean canFade = worldActive
                || (settled && now - settledAt > FAILED_GRACE_MILLIS);
        if (!canFade) {
            fadeStartedAt = -1L;
        } else if (fadeStartedAt < 0L) {
            fadeStartedAt = now;
        }

        float reveal = 0.0f;
        if (fadeStartedAt >= 0L) {
            reveal = Math.min(1.0f, (now - fadeStartedAt) / (float) FADE_MILLIS);
        }

        if (!worldActive) {
            graphics.fill(0, 0, this.width, this.height, 0xFF000000);
        } else if (reveal < 1.0f) {
            // Cover the rendered world first; the widgets are faded in on top of
            // it through the shader alpha, so they can never appear instantly.
            graphics.fill(0, 0, this.width, this.height,
                    ((int) ((1.0f - reveal) * 255.0f)) << 24);
        }
        if (reveal > 0.0f) {
            RenderSystem.enableBlend();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, reveal);
            for (GuiEventListener child : this.children()) {
                if (child instanceof Renderable renderable) {
                    renderable.render(graphics, mouseX, mouseY, partialTick);
                }
            }
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
        callback.cancel();
    }
}
