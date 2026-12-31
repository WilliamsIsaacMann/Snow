package com.snow.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the GPU cloud shader against drifting from the pure Java cloud volume constants.
 *
 * <p>Minecraft compiles {@code assets/snow/shaders/core/clouds.fsh} only at runtime and CI has
 * no GL context, so this test reads the shipped shader/JSON resources directly and asserts the
 * GLSL literals, structure and uniforms still match {@link CloudVolume} and the renderer.
 * Round 26 replaced the fixed-height slice slabs with one continuous raymarched volume: thin
 * light cloud becomes thick heavy cloud with real height variation, horizon haze is merged
 * into the same pass and every 3D volume is a single draw. 2D mode stays the accepted flat
 * sheet path behind {@code Volume3D < 0.5}.</p>
 */
public class CloudShaderSyncTest {
    private static String resource(String path) {
        try (InputStream in = CloudShaderSyncTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "missing shader resource on test classpath: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new AssertionError("failed reading " + path, failure);
        }
    }

    @Test
    void fragmentShaderVolumeConstantsMatchCloudVolume() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        assertEquals(18, CloudVolume.VOLUME_STEPS);
        assertEquals(0.12f, CloudVolume.SHAPE_ALPHA_LOW, 1e-6f);
        assertEquals(0.88f, CloudVolume.SHAPE_ALPHA_HIGH, 1e-6f);
        assertEquals(0.42f, CloudVolume.RELIEF_LOW, 1e-6f);
        assertEquals(0.95f, CloudVolume.RELIEF_HIGH, 1e-6f);
        assertEquals(0.55f, CloudVolume.SHAPE_RELIEF_FLOOR, 1e-6f);
        assertEquals(0.45f, CloudVolume.SHAPE_RELIEF_GAIN, 1e-6f);
        assertEquals(0.29f, CloudVolume.BASE_FRACTION_HIGH, 1e-6f);
        assertEquals(0.27f, CloudVolume.BASE_SHAPE_DROP_FRACTION, 1e-6f);
        assertEquals(0.17f, CloudVolume.THICKNESS_MIN_FRACTION, 1e-6f);
        assertEquals(0.80f, CloudVolume.THICKNESS_SHAPE_FRACTION, 1e-6f);
        assertEquals(0.14f, CloudVolume.PROFILE_BOTTOM_RISE, 1e-6f);
        assertEquals(0.58f, CloudVolume.PROFILE_TOP_FALL_START, 1e-6f);
        assertEquals(0.06f, CloudVolume.EXTINCTION_PER_BLOCK, 1e-6f);
        assertEquals(0.62f, CloudVolume.SHADE_BOTTOM, 1e-6f);
        assertEquals(1.00f, CloudVolume.SHADE_TOP, 1e-6f);
        assertEquals(1.15f, CloudVolume.SHADE_RAMP, 1e-6f);

        assertTrue(fsh.contains("const int VOLUME_STEPS = 18;"),
                "GLSL step count must match CloudVolume.VOLUME_STEPS");
        assertTrue(fsh.contains("SHAPE_ALPHA_LOW = 0.12;"));
        assertTrue(fsh.contains("SHAPE_ALPHA_HIGH = 0.88;"));
        assertTrue(fsh.contains("RELIEF_LOW = 0.42;"));
        assertTrue(fsh.contains("RELIEF_HIGH = 0.95;"));
        assertTrue(fsh.contains("SHAPE_RELIEF_FLOOR = 0.55;"));
        assertTrue(fsh.contains("SHAPE_RELIEF_GAIN = 0.45;"));
        assertTrue(fsh.contains("BASE_FRACTION_HIGH = 0.29;"));
        assertTrue(fsh.contains("BASE_SHAPE_DROP_FRACTION = 0.27;"));
        assertTrue(fsh.contains("THICKNESS_MIN_FRACTION = 0.17;"));
        assertTrue(fsh.contains("THICKNESS_SHAPE_FRACTION = 0.80;"));
        assertTrue(fsh.contains("PROFILE_BOTTOM_RISE = 0.14;"));
        assertTrue(fsh.contains("PROFILE_TOP_FALL_START = 0.58;"));
        assertTrue(fsh.contains("EXTINCTION_PER_BLOCK = 0.06;"));
        assertTrue(fsh.contains("SHADE_BOTTOM = 0.62;"));
        assertTrue(fsh.contains("SHADE_TOP = 1.00;"));
        assertTrue(fsh.contains("SHADE_RAMP = 1.15;"));
        assertTrue(fsh.contains("UNDERSIDE_TINT = vec3(0.80, 0.86, 0.97);"));
    }

    @Test
    void fragmentShaderImplementsContinuousSkyWideVolumeAndMergedHaze() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        // 3D mode is a real raymarch over the sky-wide altitude range, not stacked fixed slabs.
        assertTrue(fsh.contains("float yMin = VolumeMinAltitude;"));
        assertTrue(fsh.contains("float yMax = VolumeMaxAltitude;"));
        assertTrue(fsh.contains("for (int i = 0; i < VOLUME_STEPS; i++)"));
        assertTrue(fsh.contains("float range = max(yMax - yMin, 1.0);"));
        assertTrue(fsh.contains("float stepLength = (t1 - t0) / float(VOLUME_STEPS);"));
        // Thin-to-thick mapping: density/luminance shape controls local base and thickness.
        assertTrue(fsh.contains("smoothstep(SHAPE_ALPHA_LOW, SHAPE_ALPHA_HIGH, clamp(tex.a, 0.0, 1.0))"),
                "GLSL shape must use the same alpha ramp as CloudVolume.shape");
        assertTrue(fsh.contains("SHAPE_RELIEF_GAIN * smoothstep(RELIEF_LOW, RELIEF_HIGH,"),
                "GLSL shape must use the same luminance relief ramp");
        assertTrue(fsh.contains("float base = yMin + (BASE_FRACTION_HIGH - BASE_SHAPE_DROP_FRACTION * shape) * range;"),
                "base altitude must drop as cloud grows thick");
        assertTrue(fsh.contains("float thickness = (THICKNESS_MIN_FRACTION"),
                "thickness must grow with cloud shape");
        assertTrue(fsh.contains("+ THICKNESS_SHAPE_FRACTION * shape) * range;"));
        assertTrue(fsh.contains("if (worldY < base || worldY > top)"),
                "only samples inside the local thick cloud body contribute");
        assertTrue(fsh.contains("smoothstep(0.0, PROFILE_BOTTOM_RISE, hfrac)"),
                "vertical density profile must match CloudVolume.verticalProfile");
        assertTrue(fsh.contains("(1.0 - smoothstep(PROFILE_TOP_FALL_START, 1.0, hfrac))"));
        assertTrue(fsh.contains("float alpha = 1.0 - exp(-opticalDepth);"),
                "Beer-Lambert step opacity must match CloudVolume.stepAlpha");
        assertTrue(fsh.contains("SHADE_BOTTOM"),
                "vertical shading must run from the cool shaded base to bright top");
        assertTrue(fsh.contains("mix(UNDERSIDE_TINT, vec3(1.0), hfrac)"));
        // Height shear/warp evolves volume structure at every altitude.
        assertTrue(fsh.contains("float shear = (heightNorm - 0.5) * VolumeShearBlocks;"));
        assertTrue(fsh.contains("float warp = (heightNorm - 0.5) * VolumeWarpBlocks;"));
        assertTrue(fsh.contains("float haze = 0.0;"));
        // One single pass handles horizon haze: no separate mask pass in the 3D branch.
        assertTrue(fsh.contains("cloudRGB = mix(cloudRGB, HorizonColor, haze);"),
                "3D horizon haze must be merged into the same fragment pass");
        assertTrue(fsh.contains("if (accumA >= 0.995) {"),
                "raymarch must early-out once opaque (performance)");
        // 2D mode stays the exact flat path behind the explicit Volume3D gate.
        assertTrue(fsh.contains("if (Volume3D < 0.5) {"),
                "2D flat sheets must stay explicitly gated off the 3D volume path");
        assertTrue(fsh.contains("float rayDistance = (LayerAltitude - CamPos.y) / dir.y;"),
                "2D flat sheet plane intersection must remain unchanged");
        assertTrue(fsh.contains("vec3 color = haze > 0.5 ? HorizonColor : tex.rgb * CloudColor;"),
                "2D normal/haze passes must remain the accepted flat colors");
        // No leftover round-25 fixed-slab uniforms/logic in the shader.
        assertFalse(fsh.contains("SliceCount"));
        assertFalse(fsh.contains("SliceSpacing"));
        assertFalse(fsh.contains("SliceShearBlocks"));
        assertFalse(fsh.contains("SliceWarpBlocks"));
        assertFalse(fsh.contains("WeightNorm"));
        assertFalse(fsh.contains("EDGE_THRESHOLD_CENTER"));
    }

    @Test
    void shaderJsonDeclaresEveryUniformUsedByFragmentShader() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        String vsh = resource("/assets/snow/shaders/core/clouds.vsh");
        String json = resource("/assets/snow/shaders/core/clouds.json");
        String[] fragmentUniforms = {
                "CamPos", "VolumeMinAltitude", "VolumeMaxAltitude", "LayerAltitude",
                "TileBlocks", "RotCos", "RotSin", "UvOffsetU", "UvOffsetV", "CloudColor",
                "HorizonColor", "LayerAlpha", "HazePass", "Volume3D", "WindDirX", "WindDirZ",
                "VolumeShearBlocks", "VolumeWarpBlocks"
        };
        for (String uniform : fragmentUniforms) {
            String type = uniform.equals("CamPos") || uniform.equals("CloudColor")
                    || uniform.equals("HorizonColor") ? "vec3" : "float";
            assertTrue(fsh.contains("uniform " + type + " " + uniform + ";"),
                    "fragment shader must declare uniform " + uniform);
            assertTrue(json.contains("\"name\": \"" + uniform + "\""),
                    "clouds.json must declare uniform " + uniform);
        }
        assertTrue(vsh.contains("uniform float DomeRadius;"),
                "vertex shader must scale the dome by DomeRadius");
        assertTrue(json.contains("\"name\": \"DomeRadius\""),
                "clouds.json must declare DomeRadius for the vertex shader");
        // JSON defaults must carry the continuous volume range, not a fixed slab altitude.
        assertTrue(json.contains("\"name\": \"VolumeMinAltitude\""));
        assertTrue(json.contains("\"values\": [ 158.0 ]"));
        assertTrue(json.contains("\"values\": [ 298.0 ]"));
        // Custom shaders must keep the explicit normal alpha blend (round 22/23 gotcha:
        // ShaderInstance.apply() enforces the JSON blend state on every draw).
        assertTrue(json.contains("\"srcrgb\": \"srcalpha\""), "clouds.json normal blend srcrgb");
        assertTrue(json.contains("\"dstrgb\": \"1-srcalpha\""),
                "clouds.json normal blend dstrgb");
        // Obsolete round-25 slice uniforms must be gone from the JSON too.
        assertFalse(json.contains("SliceCount"));
        assertFalse(json.contains("SliceSpacing"));
        assertFalse(json.contains("SliceShearBlocks"));
        assertFalse(json.contains("SliceWarpBlocks"));
        assertFalse(json.contains("WeightNorm"));
    }
}
