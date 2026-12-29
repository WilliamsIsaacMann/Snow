package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snow.core.AtmosphereSky;
import com.snow.menu.MenuWorldController;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Client-side palette selection shared by the sky dome, cloud deck, 3D fog volume and the
 * Forge fog-color hook.
 *
 * <p>Two regimes exist:</p>
 *
 * <ul>
 *   <li><b>Snow-managed worlds</b> ({@link ClientSnowWeather#isManaged()}): the complete
 *       physical atmosphere palette from {@link AtmosphereSky#compute(float, float, long,
 *       float)}. Harshness comes from the server weather tier (plain snow .. blizzard),
 *       snowfall from the client's actual precipitation level and the sky/fog/cloud colors from
 *       {@link AtmosphereSky}. Terrain fog, 3D fog shells, cloud horizon and sky horizon all
 *       share the same horizon color.</li>
 *   <li><b>Other overworlds</b> (normal worlds, and the menu world is excluded by callers):
 *       the base sky and fog colors stay vanilla ({@code getSkyColor} overhead, current shader
 *       fog color at the horizon so terrain fog and our sky horizon match) while clouds and
 *       stars are still driven by real precipitation and the real celestial motion
 *       ({@link AtmosphereSky#computeCustom}). A clear day is cloudless; snowfall/rainfall
 *       brings the cloud deck; clear nights show the Milky Way. Fog distances are never
 *       modified in these worlds.</li>
 * </ul>
 */
public final class SnowPalette {
    /**
     * Snowfall amount 0..1 for the current frame: the client's interpolated precipitation
     * level. 0 means clear weather (no snow / no rain) -> cloudless sky; 1 means snowing
     * (Snow worlds force precipitation, so this is 1 there during normal weather).
     */
    public static float snowfall(ClientLevel level, float partialTick) {
        if (ClientSnowWeather.isManaged()) {
            // Snow-managed worlds use the interpolated weather profile so the clear weather
            // state and every clear<->snow transition fade clouds, sky, fog and snow together
            // over the full transition duration (not vanilla's binary rain lock).
            return ClientSnowWeather.snowfall(partialTick);
        }
        if (level == null) {
            return 0.0f;
        }
        float rain = level.getRainLevel(partialTick);
        return Float.isFinite(rain) ? Math.max(0.0f, Math.min(1.0f, rain)) : 0.0f;
    }

    /**
     * Weather harshness 0..1 used for cloud tiers and star attenuation: the interpolated
     * Snow weather fog harshness in a managed Snow world, or the thunder level in a normal
     * overworld (thunderstorms get heavier, darker cloud decks).
     */
    public static float harshness(ClientLevel level, float partialTick) {
        if (ClientSnowWeather.isManaged()) {
            return ClientSnowWeather.view().fogHarshness();
        }
        if (level == null) {
            return 0.0f;
        }
        float thunder = level.getThunderLevel(partialTick);
        return Float.isFinite(thunder) ? Math.max(0.0f, Math.min(1.0f, thunder)) : 0.0f;
    }

    /** Complete palette for the current frame in a gameplay overworld (menu world excluded). */
    public static AtmosphereSky.SkyColors palette(ClientLevel level, Camera camera,
                                                  float partialTick) {
        float snowfall = snowfall(level, partialTick);
        float harshness = harshness(level, partialTick);
        long dayTime = level == null ? 0L : level.getDayTime();
        if (ClientSnowWeather.isManaged() && !MenuWorldController.menuWorldBackground()) {
            return AtmosphereSky.compute(harshness, snowfall, dayTime, partialTick);
        }
        if (level == null) {
            return AtmosphereSky.computeCustom(new AtmosphereSky.RGB(0.0f, 0.0f, 0.0f),
                    new AtmosphereSky.RGB(0.0f, 0.0f, 0.0f),
                    new AtmosphereSky.RGB(1.0f, 1.0f, 1.0f), harshness, snowfall, dayTime,
                    partialTick);
        }
        Vec3 sky = level.getSkyColor(camera == null ? Vec3.ZERO : camera.getPosition(),
                partialTick);
        AtmosphereSky.RGB zenith = toRgb(sky);
        float[] fog = RenderSystem.getShaderFogColor();
        AtmosphereSky.RGB horizon = fog != null && fog.length >= 3
                ? new AtmosphereSky.RGB(fog[0], fog[1], fog[2]) : zenith;
        Vec3 cloud = level.getCloudColor(partialTick);
        AtmosphereSky.RGB cloudTint = toRgb(cloud);
        return AtmosphereSky.computeCustom(zenith, horizon, cloudTint, harshness, snowfall,
                dayTime, partialTick);
    }

    private static AtmosphereSky.RGB toRgb(Vec3 color) {
        if (color == null) {
            return new AtmosphereSky.RGB(1.0f, 1.0f, 1.0f);
        }
        return new AtmosphereSky.RGB((float) color.x, (float) color.y, (float) color.z);
    }

    private SnowPalette() {
    }
}
