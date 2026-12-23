package com.snow.mixin;

import com.snow.client.MenuWorldController;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts the start of the world-creation flow (the "Create New World"
 * button ends up here) BEFORE anything is torn down or loaded: the menu world
 * is closed first, then vanilla continues in the plain title state. Targeting
 * the flow itself (not a screen) keeps the Create World screen opening
 * normally.
 */
@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsMixin {

    @Inject(method = "createFreshLevel", at = @At("HEAD"))
    private void snow$beforeCreateFreshLevel(String levelName,
                                             net.minecraft.world.level.LevelSettings settings,
                                             net.minecraft.world.level.storage.WorldOptions options,
                                             java.util.function.Function<net.minecraft.core.RegistryAccess,
                                                     net.minecraft.world.level.dimension.WorldDimensions> dimensions,
                                             CallbackInfo callback) {
        MenuWorldController.prepareForWorldLoad("createFreshLevel(" + levelName + ")");
    }
}
