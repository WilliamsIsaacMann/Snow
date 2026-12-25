package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecorator;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecoratorType;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tree decorator {@code snow:top_leaf_snow} attached to every generated Snow spruce/pine/mega
 * spruce tree (our {@code snow:tall_*} configured tree features).
 *
 * <p>Runs inside the tree feature itself, after the trunk and leaves were placed, so it knows
 * exactly which leaf blocks belong to this tree ({@link Context#leaves()}). For each horizontal
 * column of the tree it finds the highest leaf, then places the 5-block-tall snow block stack
 * ({@link SnowCoverFeature#SNOW_BLOCK_HEIGHT}) plus one snow layer ONLY on the top leaves - the
 * tree's highest leaf layer (within {@link #TOP_LEAF_MARGIN} blocks of the highest leaf). Lower
 * leaf layers and all trunk logs stay bare, so snow never spawns on every leaf layer.</p>
 *
 * <p>{@link SnowCoverFeature} at step 10 then only covers the ground/terrain; it deliberately
 * ignores tree blocks so it cannot add snow to lower leaf layers.</p>
 */
public class TopLeafSnowDecorator extends TreeDecorator {
    public static final TopLeafSnowDecorator INSTANCE = new TopLeafSnowDecorator();
    public static final Codec<TopLeafSnowDecorator> CODEC = Codec.unit(() -> INSTANCE);

    /**
     * A column's topmost leaf counts as "top leaves" when it is at most this many blocks below
     * the highest leaf of the tree. Spruce/mega-pine tiers below the crown start 3+ blocks
     * lower, so this selects only the top leaf layer.
     */
    public static final int TOP_LEAF_MARGIN = 2;

    private static final int TOP_SNOW_LAYER_COUNT = 1;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicInteger SNOWED_TREES = new AtomicInteger();

    @Override
    protected TreeDecoratorType<?> type() {
        return SnowWorldGen.TOP_LEAF_SNOW_TYPE.get();
    }

    @Override
    public void place(Context context) {
        try {
            if (context.leaves().isEmpty()) {
                return;
            }
            // Find the highest leaf block in each horizontal column of this tree.
            Map<Long, BlockPos> topLeafByColumn = new HashMap<>();
            int maxLeafY = Integer.MIN_VALUE;
            for (BlockPos leaf : context.leaves()) {
                BlockPos pos = leaf.immutable();
                if (pos.getY() > maxLeafY) {
                    maxLeafY = pos.getY();
                }
                topLeafByColumn.merge(columnKey(pos), pos,
                        (existing, candidate) -> candidate.getY() > existing.getY() ? candidate : existing);
            }
            // Only the crown: columns whose top leaf is within TOP_LEAF_MARGIN of the highest
            // leaf of this tree. Every lower leaf layer is skipped untouched.
            int stacked = 0;
            for (BlockPos topLeaf : topLeafByColumn.values()) {
                if (topLeaf.getY() < maxLeafY - TOP_LEAF_MARGIN) {
                    continue;
                }
                if (placeSnowStack(context, topLeaf.above())) {
                    stacked++;
                }
            }
            if (stacked > 0) {
                int trees = SNOWED_TREES.incrementAndGet();
                if (trees == 1 || trees % 1000 == 0) {
                    LOGGER.info("[snow] top-leaf snow: tree top leaf y={} got {} snow stacks of {} blocks + 1 layer "
                            + "({} trees decorated)", maxLeafY, stacked, SnowCoverFeature.SNOW_BLOCK_HEIGHT, trees);
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] top-leaf snow decorator failed", failure);
        }
    }

    /** Places up to SNOW_BLOCK_HEIGHT snow blocks from {@code start}, then a snow layer if air is above. */
    private static boolean placeSnowStack(Context context, BlockPos start) {
        int blocks = 0;
        for (int i = 0; i < SnowCoverFeature.SNOW_BLOCK_HEIGHT; i++) {
            BlockPos pos = start.above(i);
            if (!context.isAir(pos)) {
                break;
            }
            context.setBlock(pos, Blocks.SNOW_BLOCK.defaultBlockState());
            blocks++;
        }
        if (blocks == 0) {
            return false;
        }
        BlockPos layerPos = start.above(blocks);
        if (context.isAir(layerPos)) {
            context.setBlock(layerPos, Blocks.SNOW.defaultBlockState()
                    .setValue(SnowLayerBlock.LAYERS, TOP_SNOW_LAYER_COUNT));
        }
        return true;
    }

    private static long columnKey(BlockPos pos) {
        return ((long) pos.getX() << 32) ^ (pos.getZ() & 0xffffffffL);
    }
}
