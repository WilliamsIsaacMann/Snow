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
 * <p>Registers three minimal core shaders under {@code assets/snow/shaders/core/}:</p>
 * <ul>
 *   <li>{@code snow:starfield} ({@code starfield.json/.vsh/.fsh}): evaluates the star
 *       horizon extinction on the GPU ({@code smoothstep(0.02, 0.30, dot(normalize(Position),
 *       UpDir))}, matching {@code AtmosphereSky.starHorizonExtinction}) and fades the whole
 *       field by the {@code StarVisibility} uniform. Together with the static star-sphere
 *       {@code VertexBuffer} this renders the saved 2048x1024 NASA Deep Star Maps 2020
 *       texture with one draw call and zero per-frame vertex generation. Its JSON declares
 *       additive blending ({@code SRC_ALPHA, ONE}), which {@link ShaderInstance#apply()}
 *       enforces on every draw - without an explicit blend block a shader's default state is
 *       blending disabled and the opaque star-map background would overwrite the sky.</li>
 *   <li>{@code snow:celestial} ({@code celestial.json/.vsh/.fsh}): vanilla
 *       {@code position_tex} behaviour (textured quad times {@code ColorModulator}) with
 *       explicit additive blending declared in the JSON. Used for the sun and moon billboards
 *       so the black background of the vanilla RGB {@code moon_phases.png}/{@code sun.png}
 *       textures adds exactly zero and the moon appears on its own inside the starry galaxy
 *       sky - vanilla's {@code position_tex} JSON blend state is normal alpha and
 *       {@code ShaderInstance.apply()} would otherwise overwrite our additive GL blend with
 *       normal alpha, showing the moon texture's black square.</li>
 *   <li>{@code snow:clouds} ({@code clouds.json/.vsh/.fsh}): per-pixel volumetric cloud
 *       shader on a static unit-direction dome VBO. Default 3D mode (round 27) raymarches a
 *       continuous sky-wide cloud field driven by 3D Perlin-Worley shape and Alligator detail
 *       noise volumes, a 2D weather map and curl turbulence (Cloudscape / Nubis recipes): up
 *       to {@link com.snow.core.CloudVolume#VOLUME_STEPS} primary samples, up to
 *       {@link com.snow.core.CloudVolume#LIGHT_STEPS} light samples toward the sun,
 *       multi-scatter Beer, dual-lobe Henyey-Greenstein phase, powder and crease shading,
 *       with horizon haze merged into the same pass. The 2D branch ({@code Volume3D < 0.5})
 *       keeps the accepted flat multi-altitude sheets. JSON declares the two 2D samplers
 *       ({@code Sampler0} weather/sheet, {@code Sampler1} curl); the two {@code sampler3D}
 *       uniforms are bound manually by {@link CloudNoiseTextures} because
 *       {@code ShaderInstance.apply()} only binds {@code GL_TEXTURE_2D}. Its JSON declares
 *       the normal alpha blend state (SRC_ALPHA, ONE_MINUS_SRC_ALPHA) because
 *       {@code ShaderInstance.apply()} enforces a shader's JSON blend on every draw - a
 *       missing blend block would disable blending and paint the cloud dome as an opaque wall.</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SnowShaders {
    /** Shader names under {@code assets/snow/shaders/core/} (JSON + vsh/fsh). */
    public static final ResourceLocation STARFIELD_ID =
            new ResourceLocation(Constants.MODID, "starfield");
    public static final ResourceLocation CELESTIAL_ID =
            new ResourceLocation(Constants.MODID, "celestial");
    public static final ResourceLocation CLOUDS_ID =
            new ResourceLocation(Constants.MODID, "clouds");

    private static volatile ShaderInstance starfield;
    private static volatile ShaderInstance celestial;
    private static volatile ShaderInstance clouds;

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(
                new ShaderInstance(event.getResourceProvider(), STARFIELD_ID,
                        DefaultVertexFormat.POSITION_TEX),
                shader -> starfield = shader);
        event.registerShader(
                new ShaderInstance(event.getResourceProvider(), CELESTIAL_ID,
                        DefaultVertexFormat.POSITION_TEX),
                shader -> celestial = shader);
        event.registerShader(
                new ShaderInstance(event.getResourceProvider(), CLOUDS_ID,
                        DefaultVertexFormat.POSITION),
                shader -> clouds = shader);
    }

    /** Current starfield shader instance, or null before the first resource reload finishes. */
    public static ShaderInstance starfield() {
        return starfield;
    }

    /** Current additive sun/moon shader, or null before the first resource reload finishes. */
    public static ShaderInstance celestial() {
        return celestial;
    }

    /** Current volumetric cloud shader, or null before the first resource reload finishes. */
    public static ShaderInstance clouds() {
        return clouds;
    }

    private SnowShaders() {
    }
}
