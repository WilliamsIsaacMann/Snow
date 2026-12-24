package com.snow;

import com.snow.worldgen.SnowWorldGen;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * Entry point for Snow, a client-side mood mod.
 *
 * <p>Visual changes live behind {@code snow.mixins.json}'s client section, so a dedicated
 * server never touches the rendering classes. The only registry entry is the custom
 * {@code snow:forest_patch} biome source codec used by the custom Snow world generation
 * ({@link SnowWorldGen#BIOME_SOURCES}).</p>
 */
@Mod(Constants.MODID)
public final class SnowMod {
    public SnowMod() {
        SnowWorldGen.BIOME_SOURCES.register(FMLJavaModLoadingContext.get().getModEventBus());
    }
}
