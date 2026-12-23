package com.snow.world;

import com.snow.Constants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Digging gets harder the deeper you go: below the surface, mining speed is
 * divided by (1 + depth * 0.03), floored at 5% - so every block down is slower
 * than the one above and players are discouraged from digging straight down.
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class DiggingRules {
    private static final float DEPTH_PENALTY = 0.03f;
    private static final float MIN_FACTOR = 0.05f;

    @SubscribeEvent
    public static void onBreakSpeed(PlayerEvent.BreakSpeed event) {
        if (!SnowWorldRules.isSnowy()) {
            return;
        }
        BlockPos pos = event.getPosition().orElse(null);
        if (pos == null || !(event.getEntity().level() instanceof ServerLevel level)) {
            return;
        }
        int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ());
        int depth = surface - pos.getY() - 1;
        if (depth <= 0) {
            return;
        }
        float factor = Math.max(MIN_FACTOR, 1.0f / (1.0f + depth * DEPTH_PENALTY));
        event.setNewSpeed(event.getNewSpeed() * factor);
    }

    private DiggingRules() {
    }
}
