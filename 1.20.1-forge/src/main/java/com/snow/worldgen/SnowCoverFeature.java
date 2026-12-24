package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Worldgen feature {@code snow:snow_cover} (placed feature runs once per chunk in all Snow
 * biomes at step 10 = TOP_LAYER_MODIFICATION, after trees were placed at step 9).
 *
 * <p>This is the static snow terrain look requested by the user: on top of every exposed solid
 * block - grass/ground, tree leaves, logs, whatever - place one full {@code minecraft:snow_block}
 * and directly above it one snow layer ({@code minecraft:snow} with {@code layers=1}). The scan
 * walks every column from the top down, so both the top of a tree canopy AND the ground below
 * a canopy (whose block above is air) get their snow block + layer. Leftover plants are removed.
 * Dynamic accumulation is disabled by default ({@code accumulationEnabled=false}).</p>
 */
public class SnowCoverFeature extends Feature<NoneFeatureConfiguration> {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicInteger COVERED_CHUNKS = new AtomicInteger();

    public SnowCoverFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        try {
            WorldGenLevel level = context.level();
            BlockPos origin = context.origin();
            int baseX = origin.getX();
            int baseZ = origin.getZ();
            int minY = level.getMinBuildHeight();
            int maxY = level.getMaxBuildHeight();
            int placed = 0;
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    int wx = baseX + x;
                    int wz = baseZ + z;
                    // Heightmap is already updated by the tree features placed at step 9
                    // (vanilla freeze_top_layer relies on the same heightmap at step 10).
                    int topY = Math.min(maxY - 1, level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) + 2);
                    for (int y = topY; y >= minY; y--) {
                        cursor.set(wx, y, wz);
                        BlockState state = level.getBlockState(cursor);
                        if (state.isAir() || state.is(Blocks.SNOW_BLOCK)) {
                            continue;
                        }
                        if (isPlant(state)) {
                            level.setBlock(cursor, Blocks.AIR.defaultBlockState(), 2);
                            continue;
                        }
                        if (state.is(Blocks.SNOW)) {
                            continue;
                        }
                        BlockPos above = cursor.above();
                        if (above.getY() >= maxY) {
                            continue;
                        }
                        if (!level.getBlockState(above).isAir()) {
                            continue;
                        }
                        level.setBlock(above, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
                        BlockPos layerPos = above.above();
                        if (layerPos.getY() < maxY && level.getBlockState(layerPos).isAir()) {
                            level.setBlock(layerPos, Blocks.SNOW.defaultBlockState()
                                    .setValue(SnowLayerBlock.LAYERS, 1), 2);
                        }
                        placed++;
                    }
                }
            }
            if (placed > 0) {
                int covered = COVERED_CHUNKS.incrementAndGet();
                if (covered == 1 || covered % 1000 == 0) {
                    LOGGER.info("[snow] worldgen snow cover: chunk ({}, {}) placed {} snow block+layer stacks "
                            + "({} chunks covered at worldgen)", baseX >> 4, baseZ >> 4, placed, covered);
                }
            }
            return placed > 0;
        } catch (Throwable failure) {
            LOGGER.error("[snow] worldgen snow cover feature failed", failure);
            return false;
        }
    }

    private static boolean isPlant(BlockState state) {
        return !state.isAir() && !state.is(Blocks.SNOW) && !state.is(Blocks.SNOW_BLOCK)
                && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)
                && state.canBeReplaced();
    }
}
