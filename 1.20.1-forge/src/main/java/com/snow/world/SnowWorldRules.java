package com.snow.world;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;

import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Snowy world rules for worlds created with Snow (marked by {@link SnowWorldData}):
 * <ul>
 *   <li>no mob spawns (natural, structures, spawners - everything but eggs/commands),</li>
 *   <li>it always snows (rain, sometimes a thunder storm),</li>
 *   <li>only snowy biomes: every loaded chunk's biome cells are replaced with
 *       {@code minecraft:snowy_plains}.</li>
 * </ul>
 * Every step logs, so logs/latest.log shows exactly what happened when something fails.
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SnowWorldRules {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static boolean snowy;
    private static int weatherCheck;

    public static boolean isSnowy() {
        return snowy;
    }

    @SubscribeEvent
    public static void onCreateSpawn(LevelEvent.CreateSpawnPosition event) {
        if (event.getLevel() instanceof ServerLevel level) {
            SnowWorldData data = SnowWorldData.of(level);
            LOGGER.info("[snow] new world spawn chosen - marking world as snowy (was {})",
                    data.isSnowy());
            data.setSnowy(true);
        }
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        snowy = SnowWorldData.of(event.getServer().overworld()).isSnowy();
        LOGGER.info("[snow] snowy world rules active={}", snowy);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        snowy = false;
    }

    @SubscribeEvent
    public static void onSpawnPlacement(MobSpawnEvent.SpawnPlacementCheck event) {
        if (snowy) {
            event.setResult(Event.Result.DENY);
        }
    }

    @SubscribeEvent
    public static void onFinalizeSpawn(MobSpawnEvent.FinalizeSpawn event) {
        if (!snowy) {
            return;
        }
        MobSpawnType type = event.getSpawnType();
        if (type == MobSpawnType.SPAWN_EGG || type == MobSpawnType.COMMAND
                || type == MobSpawnType.DISPENSER || type == MobSpawnType.BUCKET) {
            return;
        }
        LOGGER.info("[snow] cancelling mob spawn {} ({})", event.getEntity().getType(), type);
        event.setSpawnCancelled(true);
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (!snowy || event.phase != TickEvent.Phase.END
                || !(event.level instanceof ServerLevel level)) {
            return;
        }
        // Only the overworld has weather - the nether/end would spam the check forever.
        if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
            return;
        }
        if (++weatherCheck % 100 != 0) {
            return;
        }
        if (!level.isRaining()) {
            // Keep the current thunder state: re-rolling it on every restart made
            // the sky brightness flicker ("day turning on and off").
            boolean thunder = level.isThundering();
            LOGGER.info("[snow] restarting snowfall (thunder={})", thunder);
            level.setWeatherParameters(0, 24000, true, thunder);
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!snowy || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ChunkAccess chunk = event.getChunk();
        try {
            // Only touch finished chunks: rewriting the biome palette of a chunk
            // that worldgen threads are still filling can kill the generator and
            // leave the loading screen up forever.
            if (chunk.getStatus() != ChunkStatus.FULL) {
                return;
            }
            Holder<Biome> snowBiome = level.registryAccess()
                    .registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.SNOWY_PLAINS);
            boolean changed = false;
            for (LevelChunkSection section : chunk.getSections()) {
                if (section == null) {
                    continue;
                }
                // 1.20.1 types the field as PalettedContainerRO; the actual object
                // is a writable PalettedContainer, so a runtime pattern match works.
                PalettedContainerRO<Holder<Biome>> container = section.getBiomes();
                if (!(container instanceof PalettedContainer<Holder<Biome>> biomes)) {
                    continue;
                }
                for (int x = 0; x < 4; x++) {
                    for (int y = 0; y < 4; y++) {
                        for (int z = 0; z < 4; z++) {
                            Holder<Biome> current = biomes.get(x, y, z);
                            if (current.value().getBaseTemperature() > 0.15F) {
                                biomes.set(x, y, z, snowBiome);
                                changed = true;
                            }
                        }
                    }
                }
            }
            if (changed) {
                chunk.setUnsaved(true);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] biome replacement failed for chunk {}", chunk.getPos(), failure);
        }
    }

    private SnowWorldRules() {
    }
}
