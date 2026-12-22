package com.snow.mixin;

import com.snow.client.MenuWorldController;
import com.snow.client.SnowButton;
import com.snow.client.SnowMenuBackground;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Replaces the vanilla title screen chrome with Snow's own look.
 *
 * <p>Render is cancelled at the head and redrawn: the Snow background (or
 * nothing when a real world is behind the menu) plus our widgets only - no
 * logo, splash, version block, Forge notice or copyright line. Init throws the
 * vanilla buttons away after the fact and adds transparent black
 * {@link SnowButton}s for Singleplayer and Multiplayer; the accessibility and
 * language icon buttons are kept.</p>
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {

    @Shadow
    @org.spongepowered.asm.mixin.Final
    private java.util.List<NarratableEntry> narratables;

    protected TitleScreenMixin() {
        super(Component.empty());
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void snow$customizeWidgets(CallbackInfo callback) {
        List<ImageButton> icons = new ArrayList<>();
        for (var child : this.children()) {
            if (child instanceof ImageButton icon) {
                icons.add(icon);
            }
        }
        this.renderables.clear();
        this.narratables.clear();
        for (ImageButton icon : icons) {
            this.addRenderableWidget(icon);
        }
        int x = this.width / 2 - 100;
        int y = this.height / 4 + 48;
        this.addRenderableWidget(new SnowButton(x, y, 200, 20,
                Component.translatable("menu.singleplayer"),
                button -> this.minecraft.setScreen(new SelectWorldScreen(this))));
        this.addRenderableWidget(new SnowButton(x, y + 24, 200, 20,
                Component.translatable("menu.multiplayer"),
                button -> this.minecraft.setScreen(new JoinMultiplayerScreen(this))));
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void snow$renderCustom(GuiGraphics graphics, int mouseX, int mouseY,
                                   float partialTick, CallbackInfo callback) {
        if (!MenuWorldController.menuWorldActive()) {
            SnowMenuBackground.render();
        }
        for (Renderable renderable : this.renderables) {
            renderable.render(graphics, mouseX, mouseY, partialTick);
        }
        callback.cancel();
    }
}
