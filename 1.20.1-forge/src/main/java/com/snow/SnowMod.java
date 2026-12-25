package com.snow;

import com.snow.network.SnowWeatherNet;
import com.snow.worldgen.SnowWorldGen;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * Entry point for Snow, a client-side mood mod.
 *
 * <p>Visual changes live behind {@code snow.mixins.json}'s client section, so a dedicated
 * server never touches the rendering classes. The registry entries are the custom
 * {@code snow:forest_patch} biome source codec ({@link SnowWorldGen#BIOME_SOURCES}) and the
 * {@code snow:snow_cover} worldgen feature ({@link SnowWorldGen#FEATURES}) plus the custom
 * {@code snow:top_leaf_snow} tree decorator ({@link SnowWorldGen#TREE_DECORATORS}) used by the
 * custom Snow world generation.</p>
 */
@Mod(Constants.MODID)
public final class SnowMod {
    public SnowMod() {
        SnowWorldGen.BIOME_SOURCES.register(FMLJavaModLoadingContext.get().getModEventBus());
        SnowWorldGen.FEATURES.register(FMLJavaModLoadingContext.get().getModEventBus());
        SnowWorldGen.TREE_DECORATORS.register(FMLJavaModLoadingContext.get().getModEventBus());
        SnowWeatherNet.register();
    }
}
