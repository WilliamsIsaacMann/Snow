package com.snow.world;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Per-world marker: worlds created with Snow carry {@code snowy=true} in
 * {@code data/snow_world.dat} of the overworld, which switches on the snowy
 * world rules (no mob spawns, permanent snowfall, snow biomes only, ...).
 */
public final class SnowWorldData extends SavedData {
    public static final String NAME = "snow_world";

    private boolean snowy;

    public boolean isSnowy() {
        return this.snowy;
    }

    public void setSnowy(boolean value) {
        this.snowy = value;
        this.setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putBoolean("snowy", this.snowy);
        return tag;
    }

    public static SnowWorldData load(CompoundTag tag) {
        SnowWorldData data = new SnowWorldData();
        data.snowy = tag.getBoolean("snowy");
        return data;
    }

    public static SnowWorldData of(ServerLevel level) {
        // 1.20.1 DataStorage API: (loader, constructor, name) - Factory is 1.20.5+.
        return level.getDataStorage()
                .computeIfAbsent(SnowWorldData::load, SnowWorldData::new, NAME);
    }
}
