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
        BlockState top = level.getBlockState(pos);
        if (top.isAir()) {
            return;
        }
        if (top.is(Blocks.SNOW)) {
            // A partial layer is the top: fill it up, then it becomes a block.
            int layers = top.getValue(SnowLayerBlock.LAYERS);
            if (layers < 8) {
                level.setBlockAndUpdate(pos, top.setValue(SnowLayerBlock.LAYERS, layers + 1));
            } else {
                level.setBlockAndUpdate(pos, Blocks.SNOW_BLOCK.defaultBlockState());
            }
            return;
        }
        int stack = 0;
        if (top.is(Blocks.SNOW_BLOCK)) {
            // Count the existing snow tower; it may grow up to MAX_HEIGHT.
            BlockPos.MutableBlockPos below = pos.mutable();
            while (stack < MAX_HEIGHT && level.getBlockState(below).is(Blocks.SNOW_BLOCK)) {
                stack++;
                below.move(0, -1, 0);
            }
        } else if (!top.isSolidRender(level, pos)) {
            return;
        }
        if (stack >= MAX_HEIGHT) {
            return;
        }
        BlockPos above = pos.above();
        if (level.getBlockState(above).isAir()) {
            level.setBlockAndUpdate(above, Blocks.SNOW.defaultBlockState()
                    .setValue(SnowLayerBlock.LAYERS, 1 + level.random.nextInt(3)));
        }
    }

    private SnowAccumulator() {
    }
}
