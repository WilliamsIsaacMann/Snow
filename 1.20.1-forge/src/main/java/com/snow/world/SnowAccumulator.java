package com.snow.world;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Snow keeps piling up while it snows in a snowy world: partial layers fill up,
 * turn into full snow blocks and stack - up to 20 blocks above the ground. A
 * bounded number of columns around each player is processed every interval, so
 * the cost stays constant however long the world runs.
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SnowAccumulator {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int MAX_HEIGHT = 20;
    private static final int INTERVAL_TICKS = 10;
    private static final int COLUMNS_PER_PLAYER = 16;
    private static final int RADIUS = 16;
    private static int ticks;

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) {
            return;
        }
        if (!SnowWorldRules.isSnowy() || !level.isRaining()) {
            return;
        }
        if (++ticks % INTERVAL_TICKS != 0) {
            return;
        }
        for (Player player : level.players()) {
            for (int i = 0; i < COLUMNS_PER_PLAYER; i++) {
                int x = player.getBlockX() + level.random.nextInt(RADIUS * 2 + 1) - RADIUS;
                int z = player.getBlockZ() + level.random.nextInt(RADIUS * 2 + 1) - RADIUS;
                if (level.hasChunkAt(new BlockPos(x, player.getBlockY(), z))) {
                    place(level, x, z);
                }
            }
        }
    }

    private static void place(ServerLevel level, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x,
                level.getMaxBuildHeight() - 2, z);
        while (pos.getY() > level.getMinBuildHeight()
                && level.getBlockState(pos).isAir()) {
            pos.move(0, -1, 0);
        }
        BlockState ground = level.getBlockState(pos);
        if (ground.isAir() || !ground.isSolidRender(level, pos)) {
            return;
        }
        int stack = snowStack(level, pos);
        if (stack >= MAX_HEIGHT) {
            return;
        }
        BlockPos above = pos.above();
        BlockState state = level.getBlockState(above);
        if (state.is(Blocks.SNOW)) {
            int layers = state.getValue(SnowLayerBlock.LAYERS);
            if (layers < 8) {
                level.setBlockAndUpdate(above, state.setValue(SnowLayerBlock.LAYERS, layers + 1));
            } else {
                level.setBlockAndUpdate(above, Blocks.SNOW_BLOCK.defaultBlockState());
            }
        } else if (state.isAir()) {
            level.setBlockAndUpdate(above, Blocks.SNOW.defaultBlockState()
                    .setValue(SnowLayerBlock.LAYERS, 1 + level.random.nextInt(3)));
        } else if (state.is(Blocks.SNOW_BLOCK)) {
            placeAboveSnow(level, above);
        }
    }

    private static void placeAboveSnow(ServerLevel level, BlockPos snowTop) {
        BlockPos target = snowTop.above();
        if (!level.getBlockState(target).isAir()) {
            return;
        }
        level.setBlockAndUpdate(target, Blocks.SNOW.defaultBlockState()
                .setValue(SnowLayerBlock.LAYERS, 1 + level.random.nextInt(3)));
    }

    /** Height of the existing snow stack (snow blocks plus a partial layer). */
    private static int snowStack(ServerLevel level, BlockPos ground) {
        int height = 0;
        BlockPos.MutableBlockPos pos = ground.above().mutable();
        while (height <= MAX_HEIGHT) {
            BlockState state = level.getBlockState(pos);
            if (state.is(Blocks.SNOW_BLOCK)) {
                height++;
                pos.move(0, 1, 0);
            } else if (state.is(Blocks.SNOW)) {
                height++;
                break;
            } else {
                break;
            }
        }
        return height;
    }

    private SnowAccumulator() {
    }
}
