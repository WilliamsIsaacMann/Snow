package com.snow.mixin;

import com.snow.client.MenuWorldController;
import com.snow.client.SnowButton;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.OptionsScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.gui.ModListScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the vanilla title screen chrome with Snow's own look.
 *
 * <p>Render is cancelled at the head and redrawn: black while the menu world
 * loads (or nothing once it is behind the menu) plus our widgets only - no
 * logo, splash, version block, Forge notice, copyright line or icon buttons.
 * Init throws the vanilla buttons away after the fact ({@code clearWidgets()})
 * and adds transparent black {@link SnowButton}s: Singleplayer and Multiplayer
 * bottom middle, Options and Mods stacked to their right.</p>
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {

    protected TitleScreenMixin() {
        super(Component.empty());
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void snow$customizeWidgets(CallbackInfo callback) {
        this.clearWidgets();
        int buttonWidth = 160;
        int buttonHeight = 20;
        int gap = 8;
        int left = (this.width - (buttonWidth * 2 + gap)) / 2;
        int right = left + buttonWidth + gap;
        int bottomRow = this.height - 40;
        int topRow = bottomRow - buttonHeight - gap;
        this.addRenderableWidget(new SnowButton(left, topRow, buttonWidth, buttonHeight,
                Component.translatable("menu.singleplayer"),
                button -> this.minecraft.setScreen(new SelectWorldScreen(this))));
        this.addRenderableWidget(new SnowButton(left, bottomRow, buttonWidth, buttonHeight,
                Component.translatable("menu.multiplayer"),
                button -> this.minecraft.setScreen(new JoinMultiplayerScreen(this))));
        this.addRenderableWidget(new SnowButton(right, topRow, buttonWidth, buttonHeight,
                Component.translatable("menu.options"),
                button -> this.minecraft.setScreen(new OptionsScreen(this, this.minecraft.options))));
        this.addRenderableWidget(new SnowButton(right, bottomRow, buttonWidth, buttonHeight,
                Component.literal("Mods"),
                button -> this.minecraft.setScreen(new ModListScreen(this))));
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void snow$renderCustom(GuiGraphics graphics, int mouseX, int mouseY,
                                   float partialTick, CallbackInfo callback) {
        if (!MenuWorldController.menuWorldActive()) {
            graphics.fill(0, 0, this.width, this.height, 0xFF000000);
        }
        for (GuiEventListener child : this.children()) {
            if (child instanceof Renderable renderable) {
                renderable.render(graphics, mouseX, mouseY, partialTick);
            }
        }
        callback.cancel();
    }
}
