package com.snow.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.snow.client.ClientSnowWeather;
import com.snow.worldgen.SnowWeather;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Client-side weather visual variations for the four Snow weather types, all built on the
 * original vanilla snow particle render system ({@code LevelRenderer.renderSnowAndRain}):
 *
 * <ul>
 *   <li>{@link SnowWeather.Kind#SNOW}: untouched - no ticks or texture changes at all.</li>
 *   <li>{@link SnowWeather.Kind#MEDIUM_SNOW}: the vanilla method runs with a virtual, faster
 *       animation clock ({@code (ticks + partialTicks) * speedMultiplier}); the vanilla snow
 *       texture and method stay exactly the same otherwise.</li>
 *   <li>{@link SnowWeather.Kind#HEAVY_SNOW}: same faster clock as medium snow, and after vanilla
 *       binds its snow sheet the dense modified sheet
 *       ({@code snow:textures/environment/snow_dense.png}) is bound instead.</li>
 *   <li>{@link SnowWeather.Kind#BLIZZARD}: identical to heavy snow plus a faster clock.</li>
 * </ul>
 *
 * <p>The animation speed works by temporarily scaling the renderer's {@code ticks} field and the
 * fractional {@code partialTicks} so {@code ticks + partialTicks} equals the scaled virtual time
 * during the vanilla call; both are restored at RETURN. The per-column hash and UV scroll in
 * vanilla therefore run faster with the original code untouched. The weather kind comes from the
 * server sync packet ({@link ClientSnowWeather}); plain snow/default leaves ticking untouched so
 * normal worlds and the menu world stay vanilla.</p>
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererWeatherMixin {
    private static final Logger SNOW_LOGGER = LogUtils.getLogger();
    private static final String RENDER_WEATHER =
            "renderSnowAndRain(Lnet/minecraft/client/renderer/LightTexture;FDDD)V";

    @Shadow
    private int ticks;

    @Unique
    private int snow$originalTicks;
    @Unique
    private boolean snow$ticksScaled;
    @Unique
    private static boolean snow$errorLogged;

    /**
     * Scales the animation clock for every non-plain weather type. The only float parameter of
     * {@code renderSnowAndRain} is {@code partialTicks}; its return value becomes the fractional
     * part of the virtual tick time while {@link #ticks} carries the whole part.
     */
    @ModifyVariable(method = RENDER_WEATHER, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float snow$scaleWeatherClock(float partialTicks) {
        this.snow$ticksScaled = false;
        try {
            SnowWeather.Kind kind = ClientSnowWeather.kind();
            float speed = kind.speedMultiplier();
            if (kind == SnowWeather.Kind.SNOW || speed <= 1.0f) {
                return partialTicks;
            }
            double virtualTicks = ((double) this.ticks + (double) partialTicks) * (double) speed;
            long whole = (long) Math.floor(virtualTicks);
            this.snow$originalTicks = this.ticks;
            this.ticks = (int) whole;
            this.snow$ticksScaled = true;
            return (float) (virtualTicks - (double) whole);
        } catch (Throwable failure) {
            snow$logError("[snow] weather speed hook failed - keeping vanilla snow speed", failure);
            return partialTicks;
        }
    }

    @Inject(method = RENDER_WEATHER, at = @At("RETURN"))
    private void snow$restoreWeatherClock(LightTexture lightTexture, float partialTicks,
                                          double camX, double camY, double camZ, CallbackInfo callback) {
        if (this.snow$ticksScaled) {
            this.ticks = this.snow$originalTicks;
            this.snow$ticksScaled = false;
        }
    }

    /**
     * Vanilla binds the rain sheet first and the snow sheet second; after the snow bind, heavy
     * snow and blizzard swap in the modified dense snow sheet. Plain snow and medium snow keep
     * the original vanilla snow texture untouched.
     */
    @Inject(method = RENDER_WEATHER,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShaderTexture("
                            + "ILnet/minecraft/resources/ResourceLocation;)V",
                    ordinal = 1,
                    shift = At.Shift.AFTER))
    private void snow$useDenseWeatherTexture(LightTexture lightTexture, float partialTicks,
                                             double camX, double camY, double camZ, CallbackInfo callback) {
        try {
            if (ClientSnowWeather.kind().usesDenseTexture()) {
                RenderSystem.setShaderTexture(0, ClientSnowWeather.DENSE_SNOW_TEXTURE);
            }
        } catch (Throwable failure) {
            snow$logError("[snow] weather texture hook failed - keeping vanilla snow texture", failure);
        }
    }

    @Unique
    private static void snow$logError(String message, Throwable failure) {
        if (!snow$errorLogged) {
            snow$errorLogged = true;
            SNOW_LOGGER.error(message, failure);
        }
    }
}
