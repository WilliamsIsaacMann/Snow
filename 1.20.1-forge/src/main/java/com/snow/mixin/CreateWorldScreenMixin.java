package com.snow.mixin;

import com.mojang.logging.LogUtils;
import com.snow.worldgen.SnowWorldGen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Makes the Snow custom world generation the default for FRESH worlds opened from the Create
 * World screen - without replacing the vanilla {@code minecraft:normal} preset (so the menu
 * world, existing saves and manual world types stay vanilla):
 *
 * <ul>
 *   <li>{@code openFresh} passes {@code Optional.of(WorldPresets.NORMAL)} to the screen -
 *       redirected to our {@code snow:snowy_wilderness} preset key.</li>
 *   <li>The background loader builds the initial {@code WorldCreationContext} dimensions with
 *       {@code WorldPresets.createNormalWorldDimensions} inside {@code lambda$openFresh$1} -
 *       redirected to our preset's dimensions (with a vanilla fallback if the preset is
 *       missing).</li>
 * </ul>
 * Both redirects fail loudly at startup if the vanilla targets change ({@code require = 1}),
 * and the remapped targets are verified in the built jar's refmap.
 */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {
    private static final Logger LOGGER = LogUtils.getLogger();

    @Redirect(method = "openFresh",
            at = @At(value = "FIELD",
                    target = "Lnet/minecraft/world/level/levelgen/presets/WorldPresets;NORMAL:Lnet/minecraft/resources/ResourceKey;"),
            require = 1)
    private static ResourceKey<WorldPreset> snow$defaultPreset() {
        return SnowWorldGen.WORLD_PRESET;
    }

    @Redirect(method = "lambda$openFresh$1",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/levelgen/presets/WorldPresets;createNormalWorldDimensions(Lnet/minecraft/core/RegistryAccess;)Lnet/minecraft/world/level/levelgen/WorldDimensions;"),
            require = 1)
    private static WorldDimensions snow$defaultPresetDimensions(RegistryAccess registries) {
        try {
            Holder<WorldPreset> preset = registries.registryOrThrow(Registries.WORLD_PRESET)
                    .getHolder(SnowWorldGen.WORLD_PRESET).orElse(null);
            if (preset != null) {
                LOGGER.info("[snow] fresh worlds default to world preset {}",
                        SnowWorldGen.WORLD_PRESET.location());
                return preset.value().createWorldDimensions();
            }
            LOGGER.warn("[snow] world preset {} is missing - using vanilla normal dimensions",
                    SnowWorldGen.WORLD_PRESET.location());
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to build Snow world dimensions - using vanilla normal", failure);
        }
        return WorldPresets.createNormalWorldDimensions(registries);
    }
}
