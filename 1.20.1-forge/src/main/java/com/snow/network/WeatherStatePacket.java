package com.snow.network;

import com.snow.worldgen.SnowWeather;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Server-to-client weather state sync: carries the current {@link SnowWeather.Kind} so the
 * client-side vanilla snow renderer knows which speed/density/texture variation to use. All
 * client-only work is dispatched through {@link DistExecutor} so a dedicated server never loads
 * a client class.
 */
public final class WeatherStatePacket {
    private final SnowWeather.Kind kind;

    public WeatherStatePacket(SnowWeather.Kind kind) {
        this.kind = kind == null ? SnowWeather.Kind.SNOW : kind;
    }

    public static WeatherStatePacket decode(FriendlyByteBuf buffer) {
        int ordinal = buffer.readVarInt();
        SnowWeather.Kind[] values = SnowWeather.Kind.values();
        SnowWeather.Kind kind = ordinal >= 0 && ordinal < values.length ? values[ordinal] : SnowWeather.Kind.SNOW;
        return new WeatherStatePacket(kind);
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.kind.ordinal());
    }

    public SnowWeather.Kind kind() {
        return this.kind;
    }

    public void handle(Supplier<NetworkEvent.Context> contextSupplier) {
        SnowWeather.Kind synced = this.kind;
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.snow.client.ClientSnowWeather.apply(synced));
    }
}
