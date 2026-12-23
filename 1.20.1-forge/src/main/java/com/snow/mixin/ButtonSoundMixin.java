package com.snow.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the default UI button click with a soft snow crunch - the vanilla
 * block.snow.step sound played quietly at a slightly raised pitch. Intercepts
 * the sound itself (minecraft:ui.button.click) so every button in the game
 * gets the new click without touching each widget class.
 */
@Mixin(SoundManager.class)
public abstract class ButtonSoundMixin {
    private static final ResourceLocation SNOW_CLICK =
            new ResourceLocation("minecraft", "block.snow.step");

    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)V",
            at = @At("HEAD"), cancellable = true)
    private void snow$snowClick(SoundInstance sound, CallbackInfo callback) {
        if (!"minecraft:ui.button.click".equals(sound.getLocation().toString())) {
            return;
        }
        SoundEvent snow = BuiltInRegistries.SOUND_EVENT.get(SNOW_CLICK);
        if (snow != null) {
            Minecraft.getInstance().getSoundManager().play(
                    SimpleSoundInstance.forUI(snow, 1.15f, 0.45f));
        }
        callback.cancel();
    }
}
