package com.snow.mixin;

import com.snow.client.MenuWorldController;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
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
 * <p>Render is cancelled at the head and redrawn: black while the menu world
 * loads (or nothing once it is behind the menu) plus the widget list - no logo,
 * splash, version block, Forge notice, copyright line or icon buttons. Every
 * vanilla/Forge button keeps its original place, size and action, but is drawn
 * as a transparent black box with white text instead of the vanilla texture.</p>
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {

    protected TitleScreenMixin() {
        super(Component.empty());
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void snow$customizeWidgets(CallbackInfo callback) {
        // Keep every vanilla/Forge button in its original place; only the icon
        // buttons (accessibility, language) are dropped.
        List<GuiEventListener> icons = new ArrayList<>();
        for (GuiEventListener child : this.children()) {
            if (child instanceof ImageButton) {
                icons.add(child);
            }
        }
        for (GuiEventListener icon : icons) {
            this.removeWidget(icon);
        }
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void snow$renderCustom(GuiGraphics graphics, int mouseX, int mouseY,
                                   float partialTick, CallbackInfo callback) {
        if (!MenuWorldController.menuWorldActive()) {
            graphics.fill(0, 0, this.width, this.height, 0xFF000000);
        }
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button button) {
                int alpha = button.isHoveredOrFocused() ? 0xB0 : 0x80;
                graphics.fill(button.getX(), button.getY(),
                        button.getX() + button.getWidth(), button.getY() + button.getHeight(),
                        alpha << 24);
                graphics.drawCenteredString(this.font, button.getMessage(),
                        button.getX() + button.getWidth() / 2,
                        button.getY() + (button.getHeight() - 8) / 2, 0xFFFFFF);
            } else if (child instanceof AbstractWidget widget) {
                widget.render(graphics, mouseX, mouseY, partialTick);
            } else if (child instanceof Renderable renderable) {
                renderable.render(graphics, mouseX, mouseY, partialTick);
            }
        }
        callback.cancel();
    }
}
