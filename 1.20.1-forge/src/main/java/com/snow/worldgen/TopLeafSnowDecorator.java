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
 * exactly which leaf blocks belong to this tree ({@link Context#leaves()}). A leaf is a "top
 * leaf" when it is the highest leaf in its horizontal column - there is no other leaf above it
 * at any height in that column, and it has open air above it. Every such top leaf (all across
 * the canopy tiers, not just the very apex of the tree) gets EXACTLY one
 * {@code minecraft:snow_block} and one snow layer ({@code minecraft:snow}, {@code layers=1})
 * above it. A leaf that has another leaf somewhere above it is never snowed. Tree snow is
 * capped at 1 snow block + 1 layer, unlike the 5-block-tall ground snow layer.</p>
 *
 * <p>{@link SnowCoverFeature} at step 10 then only covers the ground/terrain; it deliberately
 * ignores tree blocks so it cannot add snow to leaves.</p>
 */
public class TopLeafSnowDecorator extends TreeDecorator {
    public static final TopLeafSnowDecorator INSTANCE = new TopLeafSnowDecorator();
    public static final Codec<TopLeafSnowDecorator> CODEC = Codec.unit(() -> INSTANCE);

    /** Tree snow on a top leaf is capped at 1 snow block + 1 snow layer (user requirement). */
    public static final int LEAF_SNOW_BLOCK_HEIGHT = 1;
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
            // Highest leaf in each horizontal column of this tree. Any leaf below another leaf
            // in the same column is NOT a top leaf and gets no snow.
            Map<Long, BlockPos> topLeafByColumn = new HashMap<>();
            for (BlockPos leaf : context.leaves()) {
                BlockPos pos = leaf.immutable();
                topLeafByColumn.merge(columnKey(pos), pos,
                        (existing, candidate) -> candidate.getY() > existing.getY() ? candidate : existing);
            }
            // Snow every top leaf (1 snow block + 1 snow layer), provided it has open air above.
            int capped = 0;
            for (BlockPos topLeaf : topLeafByColumn.values()) {
                if (placeLeafSnow(context, topLeaf)) {
                    capped++;
                }
            }
            if (capped > 0) {
                int trees = SNOWED_TREES.incrementAndGet();
                if (trees == 1 || trees % 1000 == 0) {
                    LOGGER.info("[snow] top-leaf snow: capped {} top leaves with {} snow block + 1 layer "
                            + "({} trees decorated)", capped, LEAF_SNOW_BLOCK_HEIGHT, trees);
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] top-leaf snow decorator failed", failure);
        }
    }

    /**
     * Places exactly one snow block directly above the top leaf and one snow layer above that
     * block, but only when the space above the leaf is open air (a leaf below a leaf/log or
     * under a blocked column is skipped).
     */
    private static boolean placeLeafSnow(Context context, BlockPos topLeaf) {
        BlockPos snowPos = topLeaf.above();
        if (!context.isAir(snowPos)) {
            return false;
        }
        context.setBlock(snowPos, Blocks.SNOW_BLOCK.defaultBlockState());
        BlockPos layerPos = snowPos.above();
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
