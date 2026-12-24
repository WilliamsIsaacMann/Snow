package com.snow.worldgen;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Per-world marker for worlds generated with the custom Snow preset. Stored in
 * {@code data/snow_world.dat} of the overworld. The menu world and every existing
 * save do not have this marker, so none of the Snow world rules ever touch them.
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
        return level.getDataStorage().computeIfAbsent(SnowWorldData::load, SnowWorldData::new, NAME);
    }

    private SnowWorldData() {
    }
}
