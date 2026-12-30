package com.snow.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.snow.Constants;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;

/**
 * Client-only core shader registration for Snow.
 *
 * <p>Registers {@code snow:starfield} ({@code assets/snow/shaders/core/starfield.json} plus
 * its {@code .vsh}/{@code .fsh} pair): a minimal textured shader that evaluates the star
 * horizon extinction on the GPU ({@code smoothstep(0.02, 0.30, dot(normalize(Position),
 * UpDir))}, matching {@code AtmosphereSky.starHorizonExtinction}) and fades the whole field
 * by the {@code StarVisibility} uniform. Together with the static star-sphere
 * {@code VertexBuffer} this renders the saved 2048x1024 NASA Deep Star Maps 2020
 * texture with one draw call and zero per-frame vertex generation.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SnowShaders {
    /** Shader name under {@code assets/snow/shaders/core/} (JSON + vsh/fsh). */
    public static final ResourceLocation STARFIELD_ID =
            new ResourceLocation(Constants.MODID, "starfield");

    private static volatile ShaderInstance starfield;

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(
                new ShaderInstance(event.getResourceProvider(), STARFIELD_ID,
                        DefaultVertexFormat.POSITION_TEX),
                shader -> starfield = shader);
    }

    /** Current starfield shader instance, or null before the first resource reload finishes. */
    public static ShaderInstance starfield() {
        return starfield;
    }

    private SnowShaders() {
    }
}
