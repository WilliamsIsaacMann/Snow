package com.snow.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

import java.util.stream.Stream;

/**
 * Our own biome placement for the Snow world: three biomes distributed by the world's
 * humidity (vegetation) noise, nudged by the weirdness (ridge) noise so forest edges wander
 * organically instead of following a smooth contour.
 *
 * <p>Forest scale/density (2026-12-25): the vegetation noise xz_scale is 0.35 (was 0.9),
 * making every forest/field patch roughly 2.5x larger in area, and the thresholds give the
 * forest belt and its central old-growth core a much bigger share of the world:</p>
 * <ul>
 *   <li>{@code forestness = humidity + 0.14 * weirdness}</li>
 *   <li>below -0.20: {@code snow:snow_fields} (open fields)</li>
 *   <li>-0.20 .. 0.10: {@code snow:spruce_forest} (spruce/pine forest belt)</li>
 *   <li>above 0.10: {@code snow:dense_spruce_forest} (large old-growth core in the middle of
 *       each forest patch: extra 1..3 logs + mega spruces)</li>
 * </ul>
 *
 * <p>A custom BiomeSource (instead of vanilla {@code multi_noise} with an explicit biome list)
 * also keeps the world {@code Lifecycle.stable()}: vanilla marks an explicit multi-noise list
 * as experimental, which pops the "Experimental Features" screen when creating the world.
 * This class is registered as the biome source codec {@code snow:forest_patch} by
 * {@link SnowWorldGen#BIOME_SOURCES}.</p>
 */
public class SnowForestBiomeSource extends BiomeSource {
    public static final Codec<SnowForestBiomeSource> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Biome.CODEC.fieldOf("fields_biome").forGetter(source -> source.fieldsBiome),
            Biome.CODEC.fieldOf("forest_biome").forGetter(source -> source.forestBiome),
            Biome.CODEC.fieldOf("dense_forest_biome").forGetter(source -> source.denseForestBiome)
    ).apply(instance, SnowForestBiomeSource::new));

    /** Below this forestness value a column is an open snow field. */
    private static final float FIELDS_THRESHOLD = -0.20F;
    /** At or above this forestness value a column is inside the dense old-growth spruce core. */
    private static final float DENSE_FOREST_THRESHOLD = 0.10F;
    /** Weight of the weirdness (ridge) noise in the forestness value: ragged, natural edges. */
    private static final float EDGE_ROUGHNESS = 0.14F;

    private final Holder<Biome> fieldsBiome;
    private final Holder<Biome> forestBiome;
    private final Holder<Biome> denseForestBiome;

    public SnowForestBiomeSource(Holder<Biome> fieldsBiome, Holder<Biome> forestBiome,
                                 Holder<Biome> denseForestBiome) {
        this.fieldsBiome = fieldsBiome;
        this.forestBiome = forestBiome;
        this.denseForestBiome = denseForestBiome;
    }

    @Override
    protected Codec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return Stream.of(this.fieldsBiome, this.forestBiome, this.denseForestBiome);
    }

    @Override
    public Holder<Biome> getNoiseBiome(int quartX, int quartY, int quartZ, Climate.Sampler sampler) {
        Climate.TargetPoint target = sampler.sample(quartX, quartY, quartZ);
        float humidity = Climate.unquantizeCoord(target.humidity());
        float weirdness = Climate.unquantizeCoord(target.weirdness());
        float forestness = humidity + EDGE_ROUGHNESS * weirdness;
        if (forestness < FIELDS_THRESHOLD) {
            return this.fieldsBiome;
        }
        if (forestness < DENSE_FOREST_THRESHOLD) {
            return this.forestBiome;
        }
        return this.denseForestBiome;
    }
}
