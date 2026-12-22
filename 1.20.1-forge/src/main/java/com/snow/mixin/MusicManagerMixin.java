package com.snow.mixin;

import net.minecraft.client.sounds.MusicManager;
import net.minecraft.sounds.Music;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mutes the vanilla soundtrack completely.
 *
 * <p>1.20.1 drives music from {@code MusicManager.tick()}, which asks
 * {@code Minecraft.getSituationalMusic()} what should play and then calls
 * {@code startPlaying}. With a real world behind the title screen the
 * situation is no longer the menu track, so every track is cancelled - the
 * user wants no vanilla music at all and will add his own later.</p>
 */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {

    @Inject(method = "startPlaying", at = @At("HEAD"), cancellable = true)
    private void snow$muteVanillaMusic(Music music, CallbackInfo callback) {
        callback.cancel();
    }
}
