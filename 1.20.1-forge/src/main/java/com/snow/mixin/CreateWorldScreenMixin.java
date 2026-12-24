package com.snow.mixin;

import com.mojang.logging.LogUtils;
import com.snow.worldgen.SnowWorldGen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Makes the Snow custom world generation the default for FRESH worlds opened from the Create
 * World screen - without replacing the vanilla {@code minecraft:normal} preset (so the menu
 * world, existing saves and manual world types stay vanilla):
 *
 * <ul>
 *   <li>{@code openFresh} passes {@code Optional.of(WorldPresets.NORMAL)} to the screen -
 *       redirected to our {@code snow:snowy_wilderness} preset key. The UI state then starts
 *       with our preset selected (the preset is listed via the {@code normal} world preset
 *       tag).</li>
 *   <li>The initial {@code WorldCreationContext} still carries the vanilla normal dimensions
 *       from the background loader, so on {@code init} we re-apply the selected world type
 *       ({@link WorldCreationUiState#setWorldType}) when it is our preset - that runs the
 *       preset's {@code createWorldDimensions()} and updates the settings before the screen
 *       (and its world-type button, which reads the UI state) is built.</li>
 *   <li>If the preset lookup was not applied for any reason on a fresh screen (not a
 *       re-created world), resolve our preset from the worldgen registries and select it.</li>
 * </ul>
 * The redirect fails loudly if the vanilla target changes ({@code require = 1}), and the
 * remapped target is verified in the built jar's refmap.
 */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {
    private static final Logger LOGGER = LogUtils.getLogger();

    @Shadow
    @Final
    private WorldCreationUiState uiState;

    @Shadow
    private boolean recreated;

    @Redirect(method = "openFresh",
            at = @At(value = "FIELD",
                    target = "Lnet/minecraft/world/level/levelgen/presets/WorldPresets;NORMAL:Lnet/minecraft/resources/ResourceKey;"),
            require = 1)
    private static ResourceKey<WorldPreset> snow$defaultPreset() {
        return SnowWorldGen.WORLD_PRESET;
    }

    @Inject(method = "init", at = @At("HEAD"))
    private void snow$applyPresetDimensions(CallbackInfo callback) {
        try {
            WorldCreationUiState.WorldTypeEntry entry = this.uiState.getWorldType();
            boolean ours = isSnowPreset(entry);
            if (!ours && !this.recreated && entry.preset() == null) {
                Holder<WorldPreset> holder = this.uiState.getSettings().worldgenLoadContext()
                        .registryOrThrow(Registries.WORLD_PRESET)
                        .getHolder(SnowWorldGen.WORLD_PRESET).orElse(null);
                if (holder != null) {
                    entry = new WorldCreationUiState.WorldTypeEntry(holder);
                    ours = true;
                } else {
                    LOGGER.warn("[snow] world preset {} is not loaded - keeping vanilla world type",
                            SnowWorldGen.WORLD_PRESET.location());
                }
            }
            if (ours) {
                LOGGER.info("[snow] fresh world screen defaults to world preset {}",
                        SnowWorldGen.WORLD_PRESET.location());
                // setWorldType runs the preset's createWorldDimensions() and updates the
                // WorldCreationContext dimensions used when "Create New World" is pressed.
                this.uiState.setWorldType(entry);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to apply the Snow world preset dimensions", failure);
        }
    }

    private static boolean isSnowPreset(WorldCreationUiState.WorldTypeEntry entry) {
        return entry.preset() != null
                && entry.preset().unwrapKey().map(SnowWorldGen.WORLD_PRESET::equals).orElse(false);
    }
}
