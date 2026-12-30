package com.snow.client;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.core.AtmosphereSky;
import com.snow.core.WeatherFog;
import com.snow.worldgen.SnowWeather;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Client-side weather state, updated by the server's weather sync packet. It smoothly
 * interpolates between weather types over the transition duration carried by the packet
 * (speed, flake density/texture selection and flow coherence), so weather transforms naturally
 * instead of snapping to a new speed and texture.
 *
 * <p>Visual profiles: snow (speed 1.0, density 1, random flow), medium snow (speed 1.05, density
 * 1, random flow), heavy snow (speed 1.1, density 3 dense sheet, random flow) and blizzard
 * (speed 1.2, density 6 densest sheet, coherence 1 = all ground snow columns flow in the same
 * direction via a phase-continuous coherence integral so transitioning into/out of blizzard
 * never causes a super-fast slide; overhead canopy layers keep independent random drift).
 * Normal worlds are never "managed": their fog, weather visuals and 3D volume effects stay
 * untouched vanilla (only the realistic sky/cloud/star replacement applies in gameplay
 * overworlds); a Snow world stays managed for every weather type (including plain snow) so
 * the overhead sky canopy and Snow weather fog are drawn everywhere in the Snow world.</p>
 *
 * <p>Transitions ramp linearly over their tick duration like vanilla rain/snow strength
 * (constant change per tick, no eased acceleration in the middle). The weather visual clock is
 * integrated here incrementally: each render frame advances a double virtual tick accumulator
 * by the real game-tick delta times the current interpolated speed. It must NOT be computed
 * as {@code (realTicks + partial) * currentSpeed}, because a changing speed would multiply
 * the whole world-age tick count and make transitions race wildly. A config transition now
 * changes only the slope of the clock, never its phase.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientSnowWeather {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Vanilla snow sheet, reused by the overhead canopy when no dense texture is active. */
    public static final ResourceLocation VANILLA_SNOW_TEXTURE =
            new ResourceLocation("minecraft", "textures/environment/snow.png");
    /** Modified dense snow sheet (3x the flakes of vanilla snow.png) used by heavy snow. */
    public static final ResourceLocation DENSE_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_dense.png");
    /** Densest snow sheet (6x the flakes, superset of the dense sheet) used by blizzard. */
    public static final ResourceLocation BLIZZARD_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_blizzard.png");
    /** Flakes added by heavy snow beyond vanilla (faded in over the opaque vanilla base). */
    public static final ResourceLocation DENSE_EXTRA_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_dense_extra.png");
    /** Flakes added by blizzard beyond heavy (faded in over the opaque dense base). */
    public static final ResourceLocation BLIZZARD_EXTRA_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_blizzard_extra.png");

    private static final long NANOS_PER_TICK = 50_000_000L;

    /** Immutable visual parameters of the currently rendered weather. */
    public static final class View {
        private static final View PLAIN = new View(1.0f, 1.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        private final float speed;
        private final float density;
        private final float coherence;
        private final float fogHarshness;
        private final float snowfall;
        private final float fairWeather;

        private View(float speed, float density, float coherence, float fogHarshness,
                     float snowfall, float fairWeather) {
            this.speed = speed;
            this.density = density;
            this.coherence = coherence;
            this.fogHarshness = fogHarshness;
            this.snowfall = snowfall;
            this.fairWeather = fairWeather;
        }

        public static View of(SnowWeather.Kind kind) {
            if (kind == null) {
                return PLAIN;
            }
            return new View(kind.speedMultiplier(), kind.density(), kind.flowCoherence(),
                    kind.fogHarshness(), kind.snowfall(), kind.fairWeather());
        }

        public float speed() {
            return this.speed;
        }

        public float density() {
            return this.density;
        }

        public float coherence() {
            return this.coherence;
        }

        public float fogHarshness() {
            return this.fogHarshness;
        }

        /**
         * Interpolated precipitation amount 0..1 of this weather profile: 0 for the clear
         * weather state (cloudless blue day / full Milky Way night), 1 while snowing. This is
         * the single driver for cloud coverage, snow-sheet fade, slanted snow canopy, terrain
         * fog visibility, the 3D fog volume and the sky overcast blend, so clear<->snow
         * transitions fade everything together over the whole weather transition duration.
         */
        public float snowfall() {
            return this.snowfall;
        }

        /**
         * Fair-weather cloud factor 0..1: 1 in the clear weather state (sparse fair-weather
         * clouds still drift across the blue sky / star field), 0 while snowing (full stratus,
         * altostratus, nimbostratus or blizzard deck). Interpolated across transitions.
         */
        public float fairWeather() {
            return this.fairWeather;
        }

        public boolean isVanilla() {
            return this.speed <= 1.0001f && this.density <= 1.0001f && this.coherence <= 0.0001f;
        }

        private static View lerp(View from, View to, double t) {
            float f = (float) t;
            return new View(
                    from.speed + (to.speed - from.speed) * f,
                    from.density + (to.density - from.density) * f,
                    from.coherence + (to.coherence - from.coherence) * f,
                    from.fogHarshness + (to.fogHarshness - from.fogHarshness) * f,
                    from.snowfall + (to.snowfall - from.snowfall) * f,
                    from.fairWeather + (to.fairWeather - from.fairWeather) * f);
        }
    }

    private static volatile View from = View.PLAIN;
    private static volatile View to = View.PLAIN;
    private static volatile long transitionStartNanos;
    private static volatile long transitionDurationNanos;
    private static volatile SnowWeather.Kind targetKind = SnowWeather.Kind.SNOW;
    /**
     * True after a Snow-world server weather sync arrived and until logout. Normal worlds never
     * receive a sync, so they stay completely vanilla. Snow worlds remain managed even for plain
     * snow so the overhead snow-sheet canopy still covers the sky while looking up.
     */
    private static volatile boolean managed;

    // Incrementally integrated virtual weather clock. It is advanced from the render thread
    // (ClientSnowWeather.advanceVirtualClock) using the real LevelRenderer tick counter and
    // the currently interpolated speed; reset only on logout/discontinuity.
    private static double virtualTicks;
    private static double lastRenderRealTicks = Double.NaN;
    /**
     * Integral of interpolated flow coherence over virtual ticks: {@code Q += dVirtualTicks *
     * coherence}. The snow-column redirects use {@code Q / virtualTicks} so blending to the
     * common blizzard drift never multiplies a changing coefficient by the absolute tick count
     * (which caused the super-fast mid-transition slide). See {@code com.snow.core.CoherencePhase}.
     */
    private static double coherenceIntegralTicks;
    private static boolean virtualClockLogged;
    private static boolean fogErrorLogged;
    private static SnowWeather.Kind fogLoggedKind;
    private static SnowWeather.Kind fogColorLoggedKind;
    /**
     * Effective terrain fog planes applied this frame by the RenderFog hook (after min with the
     * vanilla/render-distance planes). The 3D volume fog shells use the same range so the
     * depth-tested white shells line up with the fog shader. NaN until the first fog hook.
     */
    private static volatile float appliedFogNear = Float.NaN;
    private static volatile float appliedFogFar = Float.NaN;

    public static SnowWeather.Kind targetKind() {
        return targetKind;
    }

    /** True while client weather belongs to a Snow world (any of the four types). */
    public static boolean isManaged() {
        return managed;
    }

    /**
     * Snowfall amount 0..1 for the current frame in a Snow-managed world: the weather
     * profile's interpolated precipitation level ({@link View#snowfall()}). The four snow
     * weather types are 1.0; the {@code /snowweather clear} state is 0.0, and a clear<->snow
     * transition ramps linearly over the full weather transition duration (vanilla's own
     * rainLevel only changes over 100 ticks and the server weather lock is binary, which would
     * pop the clouds/snow/fog on or off; the profile value fades everything together). 0 means
     * clear weather (cloudless sky, full stars, no snow sheets, no fog volume, 20 km clear-air
     * visibility); 1 means snowing. Normal worlds never reach this method's managed path.
     */
    public static float snowfall(float partialTick) {
        if (!managed) {
            return 0.0f;
        }
        float snow = view().snowfall();
        return Float.isFinite(snow) ? Math.max(0.0f, Math.min(1.0f, snow)) : 0.0f;
    }

    /**
     * Fair-weather cloud factor 0..1 for the current frame in a Snow-managed world: 1 in the
     * clear weather state (sparse fair-weather clouds remain, so the blue day / starry night
     * is never an empty sky and clouds keep drifting past), 0 while snowing; interpolated
     * linearly over weather transitions.
     */
    public static float fairWeather() {
        if (!managed) {
            return 0.0f;
        }
        float fair = view().fairWeather();
        return Float.isFinite(fair) ? Math.max(0.0f, Math.min(1.0f, fair)) : 0.0f;
    }

    /** Current interpolated visual parameters for this frame. */
    public static View view() {
        return viewAt(System.nanoTime());
    }

    /**
     * Advances and returns the client virtual weather clock in ticks. Called once per weather
     * render frame with the real {@code LevelRenderer.ticks + partialTicks}. The increment is
     * the real elapsed game-tick delta multiplied by the current interpolated speed, so speed
     * transitions ramp the scroll speed smoothly without re-scaling the accumulated phase (the
     * old {@code absoluteTicks * changingSpeed} formula made transitions run absurdly fast and
     * jump backwards when slowing down). Large gaps are clamped; paused frames (delta 0) do
     * not advance the clock.
     */
    public static double advanceVirtualClock(double realTicks, View view) {
        double speed = view == null ? 1.0d : (double) view.speed();
        if (Double.isNaN(lastRenderRealTicks)) {
            virtualTicks = realTicks;
            coherenceIntegralTicks = 0.0d;
            lastRenderRealTicks = realTicks;
            if (!virtualClockLogged) {
                virtualClockLogged = true;
                LOGGER.info("[snow] client virtual weather clock seeded at realTicks={} (incremental speed integration)",
                        realTicks);
            }
            return virtualTicks;
        }
        double delta = realTicks - lastRenderRealTicks;
        if (delta < 0.0d) {
            // LevelRenderer ticks restarted/new world: reseed instead of jumping backwards.
            virtualTicks = realTicks;
            coherenceIntegralTicks = 0.0d;
            lastRenderRealTicks = realTicks;
            return virtualTicks;
        }
        if (delta > 0.0d) {
            // Clamp absurd gaps (loading hitch / debug time jumps) to at most one second of
            // ticks so a hitch cannot fling the snow sheet across the phase.
            double clampedDelta = Math.min(delta, 20.0d);
            double virtualDelta = clampedDelta * speed;
            virtualTicks += virtualDelta;
            double coherence = view == null ? 0.0d : (double) view.coherence();
            coherenceIntegralTicks += virtualDelta * Math.max(0.0d, Math.min(1.0d, coherence));
            lastRenderRealTicks = realTicks;
        }
        return virtualTicks;
    }

    /**
     * Integral of interpolated flow coherence over virtual ticks since the client weather
     * clock was seeded/reset. Used by the snow-column drift redirects to stay phase-continuous
     * while blending toward the uniform blizzard flow.
     */
    public static double coherenceIntegralTicks() {
        return coherenceIntegralTicks;
    }

    private static View viewAt(long nowNanos) {
        View start = from;
        View end = to;
        long duration = transitionDurationNanos;
        if (duration <= 0L) {
            return end;
        }
        long elapsed = nowNanos - transitionStartNanos;
        if (elapsed <= 0L) {
            return start;
        }
        if (elapsed >= duration) {
            return end;
        }
        // Linear, constant-rate ramp like vanilla's rainLevel/rainLevelTarget step; no
        // smoothstep acceleration peak in the middle of a weather change.
        double p = (double) elapsed / (double) duration;
        return View.lerp(start, end, p);
    }

    /**
     * Called on the client main thread from {@code WeatherStatePacket}. A positive
     * {@code transitionTicks} eases from the current visual state (even if a previous transition
     * is still running) to the new weather profile over that many ticks; 0 applies the profile
     * immediately (used for a player joining an already-settled world).
     */
    public static void apply(SnowWeather.Kind kind, int transitionTicks) {
        SnowWeather.Kind next = kind == null ? SnowWeather.Kind.SNOW : kind;
        long now = System.nanoTime();
        View current = viewAt(now);
        View destination = View.of(next);
        targetKind = next;
        if (!managed) {
            // First sync after joining a Snow world: let the next render frame seed the virtual
            // clock from the current real ticks. Later weather changes keep the phase running.
            lastRenderRealTicks = Double.NaN;
        }
        managed = true;
        if (transitionTicks <= 0) {
            from = destination;
            to = destination;
            transitionStartNanos = now;
            transitionDurationNanos = 0L;
            LOGGER.info("[snow] client weather synced immediately: {} ({}), speed={}x, density={}, "
                            + "flowCoherence={}, fogHarshness={}, snowfall={}, fairWeather={}, "
                            + "overheadCanopy=false verticalSnowOnly=true",
                    next.displayName(), next.name(), destination.speed(), destination.density(),
                    destination.coherence(), destination.fogHarshness(), destination.snowfall(),
                    destination.fairWeather());
        } else {
            from = current;
            to = destination;
            transitionStartNanos = now;
            transitionDurationNanos = (long) transitionTicks * NANOS_PER_TICK;
            LOGGER.info("[snow] client weather transitioning -> {} ({}), ticks={}, from(speed={}x, "
                            + "density={}, flowCoherence={}, fogHarshness={}, snowfall={}, fairWeather={}) "
                            + "to(speed={}x, density={}, flowCoherence={}, fogHarshness={}, snowfall={}, "
                            + "fairWeather={}), overheadCanopy=false verticalSnowOnly=true",
                    next.displayName(), next.name(), transitionTicks, current.speed(), current.density(),
                    current.coherence(), current.fogHarshness(), current.snowfall(), current.fairWeather(),
                    destination.speed(), destination.density(), destination.coherence(),
                    destination.fogHarshness(), destination.snowfall(), destination.fairWeather());
        }
    }

    public static void reset(String reason) {
        View before = viewAt(System.nanoTime());
        SnowWeather.Kind previousTarget = targetKind;
        boolean wasManaged = managed;
        boolean wasChanged = wasManaged || !before.isVanilla() || previousTarget != SnowWeather.Kind.SNOW;
        from = View.PLAIN;
        to = View.PLAIN;
        transitionStartNanos = 0L;
        transitionDurationNanos = 0L;
        targetKind = SnowWeather.Kind.SNOW;
        managed = false;
        virtualTicks = 0.0d;
        coherenceIntegralTicks = 0.0d;
        lastRenderRealTicks = Double.NaN;
        virtualClockLogged = false;
        fogErrorLogged = false;
        fogLoggedKind = null;
        fogColorLoggedKind = null;
        appliedFogNear = Float.NaN;
        appliedFogFar = Float.NaN;
        if (wasChanged) {
            LOGGER.info("[snow] client weather reset to snow (previous target={}, wasManaged={}) reason={}",
                    previousTarget.name(), wasManaged, reason);
        }
    }

    /**
     * Real-world weather fog distances for Snow-managed overworlds, following Koschmieder /
     * Beer-Lambert extinction ({@link WeatherFog}): visibility is 1024 m (plain snow light
     * snow), 220 m (medium), 88 m (heavy) and 24 m (blizzard), interpolated through weather
     * transitions and scaled by the actual snowfall amount (clear air opens to 20 km).
     *
     * <p>The vanilla terrain fog shader uses a linear smoothstep curve, so the planes are set to
     * {@code near = 0} (fog builds from the camera instead of starting as a detached far band)
     * and {@code far = 0.72 * visibility}, keeping any tighter vanilla/other-mod fog. The
     * same extinction drives the 3D volumetric shells ({@code SnowFogVolumeRenderer}) and the
     * snowflake fade ({@link WeatherFog#snowflakeVisibility}), and the fog color is the sky
     * horizon color from {@link AtmosphereSky} so terrain, shells, clouds and sky converge with
     * no visible horizon band. Only the overworld of a Snow-managed world is touched; normal
     * worlds, the menu world, other dimensions and non-air fog types keep untouched vanilla
     * fog distances.</p>
     */
    @SubscribeEvent
    public static void onRenderFog(ViewportEvent.RenderFog event) {
        try {
            if (!managed || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN
                    || event.getType() != FogType.NONE) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null || !Level.OVERWORLD.equals(minecraft.level.dimension())) {
                return;
            }
            float partialTick = (float) event.getPartialTick();
            float harshness = view().fogHarshness();
            float snowfall = snowfall(partialTick);
            WeatherFog.Range range = WeatherFog.terrainRange(harshness, snowfall);
            // Preserve any tighter vanilla/other-mod fog (blindness, darkness, etc.); weather
            // fog only ever pulls the planes closer. near = 0 makes haze start at the camera.
            float originalNear = event.getNearPlaneDistance();
            float originalFar = event.getFarPlaneDistance();
            float near = Math.min(originalNear, range.nearBlocks());
            float far = Math.min(originalFar, range.farBlocks());
            if (far <= near) {
                far = near + 1.0f;
            }
            event.setNearPlaneDistance(Math.max(0.0f, near));
            event.setFarPlaneDistance(far);
            // Spherical (true 3D radial) fog distances instead of vanilla's cylinder shape, so
            // terrain/entities fade equally in every direction and match the 3D fog shell volume.
            event.setFogShape(FogShape.SPHERE);
            appliedFogNear = Math.max(0.0f, near);
            appliedFogFar = far;
            // CRITICAL Forge 1.20.1 quirk: ViewportEvent.RenderFog is @Cancelable and
            // ForgeHooksClient.onFogRender only copies the modified event distances into
            // RenderSystem.setShaderFogStart/End when post(event) returns true - i.e. when the
            // event IS CANCELED. Without setCanceled(true) the terrain keeps vanilla fog at the
            // render-distance border forever (which is exactly what happened before).
            event.setCanceled(true);
            if (Math.abs(harshness - targetKind.fogHarshness()) <= 0.0005f && fogLoggedKind != targetKind) {
                fogLoggedKind = targetKind;
                LOGGER.info("[snow] weather fog applied (RenderFog canceled for Forge): weather={} harshness={} "
                                + "snowfall={} visibility={}m near={} blocks far={} blocks shape=SPHERE "
                                + "terrainFarFraction={} snowflakeFadeEnd={}m "
                                + "(vanillaNear={} vanillaFar={}, renderDistanceChunks={})",
                        targetKind.name(), harshness, snowfall,
                        WeatherFog.effectiveVisibility(harshness, snowfall), near, far,
                        WeatherFog.TERRAIN_FAR_FRACTION,
                        WeatherFog.snowflakeFadeEndBlocks(harshness),
                        originalNear, originalFar,
                        Math.max(1, minecraft.options.getEffectiveRenderDistance()));
            }
        } catch (Throwable failure) {
            if (!fogErrorLogged) {
                fogErrorLogged = true;
                LOGGER.error("[snow] weather fog hook failed - keeping vanilla fog", failure);
            }
        }
    }

    /**
     * Weather fog color in Snow-managed overworlds: the sky horizon color from the shared
     * atmosphere palette ({@link AtmosphereSky}) - neutral near-white by day, neutral dim gray
     * at night, never a glowing white wall in the dark - so terrain fog, the 3D fog shells,
     * the clouds and the sky dome all converge to the exact same horizon color and no detached
     * white horizon band can appear. Normal worlds keep their vanilla fog color (the sky
     * renderer uses that same color as its horizon), and underwater / other-dimension fog
     * stays untouched.
     */
    @SubscribeEvent
    public static void onComputeFogColor(ViewportEvent.ComputeFogColor event) {
        try {
            if (!managed) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null || !Level.OVERWORLD.equals(minecraft.level.dimension())) {
                return;
            }
            if (event.getCamera() != null && event.getCamera().getFluidInCamera() != FogType.NONE) {
                return;
            }
            float partialTick = (float) event.getPartialTick();
            float harshness = view().fogHarshness();
            float snowfall = snowfall(partialTick);
            AtmosphereSky.SkyColors colors = AtmosphereSky.compute(harshness, snowfall,
                    minecraft.level.getDayTime(), partialTick);
            AtmosphereSky.RGB fog = colors.horizon();
            float inputRed = event.getRed();
            float inputGreen = event.getGreen();
            float inputBlue = event.getBlue();
            event.setRed(fog.r());
            event.setGreen(fog.g());
            event.setBlue(fog.b());
            if (Math.abs(harshness - targetKind.fogHarshness()) <= 0.0005f
                    && fogColorLoggedKind != targetKind) {
                fogColorLoggedKind = targetKind;
                LOGGER.info("[snow] weather fog color active: weather={} harshness={} snowfall={} "
                                + "daylight={} rgb=({}, {}, {}) horizonMatchesSky=true "
                                + "(input was {}, {}, {})",
                        targetKind.name(), harshness, snowfall, colors.daylight(),
                        fog.r(), fog.g(), fog.b(), inputRed, inputGreen, inputBlue);
            }
        } catch (Throwable failure) {
            if (!fogErrorLogged) {
                fogErrorLogged = true;
                LOGGER.error("[snow] weather fog color hook failed - keeping vanilla fog color", failure);
            }
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset("logged out");
    }

    private ClientSnowWeather() {
    }
}
