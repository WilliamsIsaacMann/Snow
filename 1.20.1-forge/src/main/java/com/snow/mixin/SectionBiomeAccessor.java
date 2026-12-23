package com.snow.mixin;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Writable view of a chunk section's biome container - 1.20.1 exposes it only
 * as {@code PalettedContainerRO}, so the snowy-biome replacement needs this.
 */
@Mixin(LevelChunkSection.class)
public interface SectionBiomeAccessor {
    @Accessor("biomes")
    PalettedContainer<Holder<Biome>> snow$getBiomes();
}
