package com.snow.mixin;

import net.minecraft.client.sounds.MusicManager;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.Musics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mutes the vanilla menu soundtrack.
 *
 * <p>1.20.1 drives music from {@code MusicManager.tick()}, which asks
 * {@code Minecraft.getSituationalMusic()} what should play - on the title screen
 * that is {@code Musics.MENU} - and then calls {@code startPlaying}. Cancelling
 * only that one track keeps the manager's bookkeeping intact (a track from a
 * world is still stopped when the menu takes over) while leaving in-game music
 * untouched.</p>
 */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {

    @Inject(method = "startPlaying", at = @At("HEAD"), cancellable = true)
    private void snow$muteVanillaMenuMusic(Music music, CallbackInfo callback) {
        if (music == Musics.MENU) {
            callback.cancel();
        }
    }
}
