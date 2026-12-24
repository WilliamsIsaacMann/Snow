package com.snow.mixin;

import com.snow.menu.MenuWorldController;
import net.minecraft.client.Minecraft;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks the single entry point of every singleplayer world load (create a new
 * world or load an existing save) so the menu world is explicitly disabled
 * BEFORE vanilla tears the old level down. Without this the menu world's
 * integrated server was never disconnected and vanilla's clearLevel waited
 * forever ("client stuck" on the loading screen). See
 * {@link MenuWorldController#beforeWorldLoad} for the full explanation.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftWorldLoadMixin {
    @Inject(method = "doWorldLoad", at = @At("HEAD"))
    private void snow$disableMenuWorldBeforeWorldLoad(String levelId,
                                                      LevelStorageSource.LevelStorageAccess access,
                                                      PackRepository packs,
                                                      WorldStem worldStem,
                                                      boolean freshWorld,
                                                      CallbackInfo callback) {
        MenuWorldController.beforeWorldLoad((Minecraft) (Object) this, levelId, freshWorld);
    }
}
