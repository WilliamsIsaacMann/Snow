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
 * Guards the round-27 GPU volumetric cloud shader against drifting from the pure Java cloud
 * model in {@link CloudVolume} and from the renderer/JSON interface.
 *
 * <p>Minecraft compiles {@code assets/snow/shaders/core/clouds.fsh} only at runtime and CI has
 * no GL context, so this test reads the shipped shader/JSON resources directly and asserts the
 * GLSL constants, structure, uniforms and samplers still match. Round 27 replaced the round-26
 * single-sheet shape hack with real 3D Perlin-Worley shape + Alligator detail erosion, curl
 * turbulence, a light march, multi-scatter Beer / dual-lobe HG phase / powder / Nubis crease
 * shading (Cloudscape / Nubis recipes). The accepted 2D flat-sheet branch stays behind
 * {@code Volume3D < 0.5}.</p>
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
    void fragmentShaderConstantsMatchCloudVolume() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        assertEquals(32, CloudVolume.VOLUME_STEPS);
        assertEquals(4, CloudVolume.LIGHT_STEPS);
        assertTrue(fsh.contains("const int VOLUME_STEPS = 32;"),
                "GLSL primary step count must match CloudVolume.VOLUME_STEPS");
        assertTrue(fsh.contains("const int LIGHT_STEPS = 4;"));
        assertEquals(0.5f, CloudVolume.ADAPTIVE_STEP_MIN_FRACTION, 1e-6f);
        assertTrue(fsh.contains("const float ADAPTIVE_STEP_MIN_FRACTION = 0.5;"));
        assertEquals(2400.0f, CloudVolume.ADAPTIVE_STEP_FULL_SEGMENT_BLOCKS, 1e-6f);
        assertTrue(fsh.contains("const float ADAPTIVE_STEP_FULL_SEGMENT_BLOCKS = 2400.0;"));
        assertEquals(9.0f, CloudVolume.LIGHT_STEP_START_BLOCKS, 1e-6f);
        assertTrue(fsh.contains("const float LIGHT_STEP_START = 9.0;"));
        assertEquals(1.9f, CloudVolume.LIGHT_STEP_GROWTH, 1e-6f);
        assertTrue(fsh.contains("const float LIGHT_STEP_GROWTH = 1.9;"));
        assertEquals(6000.0f, CloudVolume.MAX_RAY_DISTANCE, 1e-6f);
        assertTrue(fsh.contains("const float MAX_RAY_DISTANCE = 6000.0;"));
        assertEquals(0.01f, CloudVolume.EARLY_OUT_TRANSMITTANCE, 1e-6f);
        assertTrue(fsh.contains("const float EARLY_OUT_TRANSMITTANCE = 0.01;"));
        assertEquals(128.0f, CloudVolume.SHAPE_TEXTURE_RESOLUTION, 1e-6f);
        assertTrue(fsh.contains("const float SHAPE_RES = 128.0;"));
        assertEquals(64.0f, CloudVolume.DETAIL_TEXTURE_RESOLUTION, 1e-6f);
        assertTrue(fsh.contains("const float DETAIL_RES = 64.0;"));

        assertEquals(0.6f, CloudVolume.WEATHER_DRIFT_FACTOR, 1e-6f);
        assertTrue(fsh.contains("const float WEATHER_DRIFT_FACTOR = 0.6;"));
        assertEquals(1.4f, CloudVolume.DETAIL_DRIFT_FACTOR, 1e-6f);
        assertTrue(fsh.contains("const float DETAIL_DRIFT_FACTOR = 1.4;"));
        assertTrue(fsh.contains("const vec2 WEATHER_PAN = vec2(0.37, 0.19);"));
        assertTrue(fsh.contains("const float CURL_UV_OFFSET = 0.5;"));
        assertTrue(fsh.contains("const vec3 SHAPE_UV_OFFSET = vec3(0.13, 0.27, 0.41);"));
        assertTrue(fsh.contains("const vec3 DETAIL_UV_OFFSET = vec3(0.53, 0.31, 0.17);"));
        assertTrue(fsh.contains("const vec3 DETAIL_DECORRELATE = vec3(137.0, 29.0, -83.0);"));

        assertEquals(1.3f, CloudVolume.WEATHER_COVERAGE_THRESHOLD_SCALE, 1e-6f);
        assertTrue(fsh.contains("const float WEATHER_COVERAGE_THRESHOLD_SCALE = 1.3;"));
        assertEquals(0.45f, CloudVolume.WEATHER_COVERAGE_SOFTNESS, 1e-6f);
        assertTrue(fsh.contains("const float WEATHER_COVERAGE_SOFTNESS = 0.45;"));
        assertEquals(0.7f, CloudVolume.WEATHER_TYPE_JITTER, 1e-6f);
        assertTrue(fsh.contains("const float WEATHER_TYPE_JITTER = 0.7;"));
        assertEquals(0.001f, CloudVolume.WEATHER_MIN_COVERAGE, 1e-6f);
        assertTrue(fsh.contains("const float WEATHER_MIN_COVERAGE = 0.001;"));

        assertEquals(0.625f, CloudVolume.SHAPE_FBM_WEIGHT_G, 1e-6f);
        assertEquals(0.25f, CloudVolume.SHAPE_FBM_WEIGHT_B, 1e-6f);
        assertEquals(0.125f, CloudVolume.SHAPE_FBM_WEIGHT_A, 1e-6f);
        assertTrue(fsh.contains("const float SHAPE_FBM_WEIGHT_G = 0.625;"));
        assertTrue(fsh.contains("const float SHAPE_FBM_WEIGHT_B = 0.25;"));
        assertTrue(fsh.contains("const float SHAPE_FBM_WEIGHT_A = 0.125;"));
        assertEquals(1.0f / 3.0f, CloudVolume.DETAIL_OCTAVE_WEIGHT, 1e-6f);
        assertTrue(fsh.contains("const vec3 DETAIL_OCTAVE_WEIGHTS = vec3(0.33333334);"));
        assertEquals(0.5f, CloudVolume.TOP_COVERAGE_SHRINK, 1e-6f);
        assertTrue(fsh.contains("const float TOP_COVERAGE_SHRINK = 0.5;"));
        assertTrue(fsh.contains("const float PROFILE_MID_TYPE = 0.5;"));
        assertTrue(fsh.contains("const float PROFILE_MIN_WIDTH = 0.001;"));
        assertTrue(fsh.contains("const vec3 STRATUS_PROFILE = vec3(0.07, 0.12, 0.25);"));
        assertTrue(fsh.contains("const vec3 STRATOCUMULUS_PROFILE = vec3(0.12, 0.35, 0.55);"));
        assertTrue(fsh.contains("const vec3 CUMULUS_PROFILE = vec3(0.10, 0.55, 1.00);"));
        assertEquals(CloudVolume.STRATUS_PROFILE[1], 0.07f, 1e-6f);
        assertEquals(CloudVolume.STRATOCUMULUS_PROFILE[3], 0.55f, 1e-6f);
        assertEquals(CloudVolume.CUMULUS_PROFILE[3], 1.00f, 1e-6f);

        assertEquals(0.11f, CloudVolume.MID_EROSION_AMOUNT, 1e-6f);
        assertTrue(fsh.contains("const float MID_EROSION_AMOUNT = 0.11;"));
        assertEquals(0.78f, CloudVolume.FINE_EROSION_AMOUNT, 1e-6f);
        assertTrue(fsh.contains("const float FINE_EROSION_AMOUNT = 0.78;"));
        assertEquals(0.003f, CloudVolume.FINE_EROSION_SKIP_THRESHOLD, 1e-6f);
        assertTrue(fsh.contains("const float FINE_EROSION_SKIP_THRESHOLD = 0.003;"));
        assertEquals(8.0f, CloudVolume.DETAIL_WISPY_HEIGHT_SCALE, 1e-6f);
        assertTrue(fsh.contains("const float DETAIL_WISPY_HEIGHT_SCALE = 8.0;"));
        assertEquals(0.05f, CloudVolume.SHARPNESS_CUT, 1e-6f);
        assertTrue(fsh.contains("const float SHARPNESS_CUT = 0.05;"));
        assertEquals(0.03f, CloudVolume.SHARPNESS_MIN_WIDTH, 1e-6f);
        assertTrue(fsh.contains("const float SHARPNESS_MIN_WIDTH = 0.03;"));
        assertEquals(0.6f, CloudVolume.SHARPNESS_WIDTH_EXPONENT, 1e-6f);
        assertTrue(fsh.contains("const float SHARPNESS_WIDTH_EXPONENT = 0.6;"));
        assertEquals(0.002f, CloudVolume.DENSITY_CUT, 1e-6f);
        assertTrue(fsh.contains("const float DENSITY_CUT = 0.002;"));

        assertEquals(0.82f, CloudVolume.HG_FORWARD_G, 1e-6f);
        assertTrue(fsh.contains("const float HG_FORWARD_G = 0.82;"));
        assertEquals(-0.25f, CloudVolume.HG_BACK_G, 1e-6f);
        assertTrue(fsh.contains("const float HG_BACK_G = -0.25;"));
        assertEquals(0.72f, CloudVolume.PHASE_FORWARD_MIX, 1e-6f);
        assertTrue(fsh.contains("const float PHASE_FORWARD_MIX = 0.72;"));
        assertTrue(fsh.contains("const float PHASE_STEP_SCALE_2 = 0.5;"));
        assertTrue(fsh.contains("const float PHASE_STEP_SCALE_3 = 0.25;"));
        assertTrue(fsh.contains("const float MULTISCAT_WEIGHT_2 = 0.5;"));
        assertTrue(fsh.contains("const float MULTISCAT_WEIGHT_3 = 0.25;"));
        assertTrue(fsh.contains("const float MULTISCAT_EXTINCTION_2 = 0.5;"));
        assertTrue(fsh.contains("const float MULTISCAT_EXTINCTION_3 = 0.25;"));
        assertEquals(0.6f, CloudVolume.POWDER_STRENGTH, 1e-6f);
        assertTrue(fsh.contains("const float POWDER_STRENGTH = 0.6;"));
        assertTrue(fsh.contains("const float POWDER_BASE = 0.2;"));
        assertTrue(fsh.contains("const float POWDER_SCALE = 0.15;"));
        assertEquals(0.05f, CloudVolume.CREASE_DEPTH_BASE, 1e-6f);
        assertTrue(fsh.contains("const float CREASE_DEPTH_BASE = 0.05;"));
        assertTrue(fsh.contains("const float CREASE_DEPTH_SCALE = 1.5;"));
        assertTrue(fsh.contains("const float CREASE_DEPTH_HEIGHT_LOW = 0.30;"));
        assertTrue(fsh.contains("const float CREASE_DEPTH_HEIGHT_HIGH = 0.85;"));
        assertTrue(fsh.contains("const float CREASE_DEPTH_EXP_LOW = 0.5;"));
        assertTrue(fsh.contains("const float CREASE_DEPTH_EXP_HIGH = 2.0;"));
        assertTrue(fsh.contains("const float CREASE_VERTICAL_HEIGHT_LOW = 0.07;"));
        assertTrue(fsh.contains("const float CREASE_VERTICAL_HEIGHT_HIGH = 0.14;"));
        assertTrue(fsh.contains("const float CREASE_VERTICAL_LOW = 0.1;"));
        assertTrue(fsh.contains("const float CREASE_VERTICAL_HIGH = 1.0;"));
        assertTrue(fsh.contains("const float CREASE_VERTICAL_POWER = 0.8;"));
        assertTrue(fsh.contains("const float CREASE_INSCT_SCALE = 1.6;"));
        assertTrue(fsh.contains("const float AMBIENT_INSCT_WEIGHT = 0.6;"));
    }

    @Test
    void fragmentShaderImplementsVolumetricNoiseErosionAndLighting() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        // True 3D samplers and the Cloudscape-style helpers.
        assertTrue(fsh.contains("uniform sampler2D Sampler0;"));
        assertTrue(fsh.contains("uniform sampler2D Sampler1;"));
        assertTrue(fsh.contains("uniform sampler3D NoiseShape;"));
        assertTrue(fsh.contains("uniform sampler3D NoiseDetail;"));
        assertTrue(fsh.contains("vec4 cloudProfile(float t)"));
        assertTrue(fsh.contains("vec2 cloudWeather(vec3 W)"));
        assertTrue(fsh.contains("float cloudBase(vec3 W, float h, vec2 wt, float lod)"));
        assertTrue(fsh.contains("float erodeOctave(float b, vec3 p, float tileH, float tileV, float h, float amount,"));
        assertTrue(fsh.contains("float cloudDetailLight(vec3 W, float h, float base)"));
        assertTrue(fsh.contains("float cloudDetail(vec3 W, float h, float base, float fp)"));
        assertTrue(fsh.contains("float lightOD(vec3 W, vec2 wt, float sigma)"));
        assertTrue(fsh.contains("float phaseHG(float c, float g)"));
        assertTrue(fsh.contains("float cloudPhase(float c, float k)"));
        assertTrue(fsh.contains("float multiScatterBeer(float ph0, float ph1, float ph2, float od)"));
        assertTrue(fsh.contains("float creaseInScatter(float unscaledDensity, float h)"));

        // 3D noise lookups + two-stage erosion and curl warp in the primary march.
        assertTrue(fsh.contains("vec4 n = textureLod(NoiseShape, uv, lod);"),
                "shape must sample the 3D Perlin-Worley texture");
        assertTrue(fsh.contains("float n = dot(textureLod(NoiseDetail, uv, lod).rgb, DETAIL_OCTAVE_WEIGHTS);"),
                "detail must sample the 3D Alligator texture");
        assertTrue(fsh.contains("vec3 curl = textureLod(Sampler1, p.xz / CurlTileBlocks + CURL_UV_OFFSET, 0.0).rgb"),
                "turbulence must sample the 2D curl map");
        assertTrue(fsh.contains("float fac = Turbulence * (1.0 - 0.7 * clamp(h, 0.0, 1.0));"));
        assertTrue(fsh.contains("float b = erodeOctave(base, p + DETAIL_DECORRELATE, MidTileH, MidTileV, h,"));
        assertTrue(fsh.contains("return erodeOctave(b, p, FineTileH, FineTileV, h, FINE_EROSION_AMOUNT, fp,"));
        assertTrue(fsh.contains("if (b <= FINE_EROSION_SKIP_THRESHOLD) {"));
        assertTrue(fsh.contains("float threshold = m * Erosion * amount;"));
        // Primary march: adaptive steps, light march, early-outs, empty-space skip.
        assertTrue(fsh.contains("for (int i = 0; i < VOLUME_STEPS; i++)"));
        assertTrue(fsh.contains("for (int i = 0; i < LIGHT_STEPS; i++)"));
        assertTrue(fsh.contains("int stepCount = max(1, int(stepCountF + 0.5));"));
        assertTrue(fsh.contains("t += dt * 2.0;"),
                "empty cloud space must take 2x steps");
        assertTrue(fsh.contains("t += dt;"));
        assertTrue(fsh.contains("if (i >= stepCount || t >= t1 || transmittance < EARLY_OUT_TRANSMITTANCE) {"));
        assertTrue(fsh.contains("if (transmittance < EARLY_OUT_TRANSMITTANCE) {"));
        // Lighting: multi-scatter Beer + powder + crease in-scatter + ambient.
        assertTrue(fsh.contains("float beer = multiScatterBeer(ph0, ph1, ph2, od);"));
        assertTrue(fsh.contains("float powder = mix(1.0, 1.0 - exp(-sE * POWDER_SCALE), powderW);"));
        assertTrue(fsh.contains("float inScat = creaseInScatter(dens0, h);"));
        assertTrue(fsh.contains("vec3 amb = mix(AmbientBottom, AmbientTop, h)"));
        assertTrue(fsh.contains("vec3 sampleColor = SunColor * beer * powder * inScat + amb;"));
        assertTrue(fsh.contains("float a = 1.0 - exp(-sE * dt);"));
        assertTrue(fsh.contains("accumRGB += transmittance * a * sampleColor;"));
        assertTrue(fsh.contains("transmittance *= (1.0 - a);"));
        assertTrue(fsh.contains("float d = i < 2 ? cloudDetailLight(p, hf, b) : b * 0.8;"),
                "light march uses detail near the sample and base shape further out");
        assertTrue(fsh.contains("cloudRGB = mix(cloudRGB, HorizonColor, haze);"),
                "3D horizon haze must be merged into the same fragment pass");

        // Accepted 2D flat-sheet branch stays untouched behind Volume3D < 0.5.
        assertTrue(fsh.contains("if (Volume3D < 0.5) {"));
        assertTrue(fsh.contains("float rayDistance = (LayerAltitude - CamPos.y) / dir.y;"));
        assertTrue(fsh.contains("vec3 color = haze > 0.5 ? HorizonColor : tex.rgb * CloudColor;"));
        assertTrue(fsh.contains("fragColor = vec4(color, alpha);"));

        // No obsolete round-24/25/26 slice or single-sheet shape constants remain.
        assertFalse(fsh.contains("SliceCount"));
        assertFalse(fsh.contains("SliceSpacing"));
        assertFalse(fsh.contains("SliceShearBlocks"));
        assertFalse(fsh.contains("SliceWarpBlocks"));
        assertFalse(fsh.contains("WeightNorm"));
        assertFalse(fsh.contains("SHAPE_ALPHA_LOW"));
        assertFalse(fsh.contains("VolumeShearBlocks"));
        assertFalse(fsh.contains("VolumeWarpBlocks"));
    }

    @Test
    void shaderJsonDeclaresEveryUniformAndSampler() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        String vsh = resource("/assets/snow/shaders/core/clouds.vsh");
        String json = resource("/assets/snow/shaders/core/clouds.json");

        String[] floatUniforms = {
                "VolumeMinAltitude", "VolumeMaxAltitude", "LayerAltitude", "TileBlocks",
                "RotCos", "RotSin", "UvOffsetU", "UvOffsetV", "LayerAlpha", "HazePass",
                "Volume3D", "WindDirX", "WindDirZ", "WeatherTileBlocks", "Coverage",
                "CloudType", "DensitySigma", "Erosion", "Turbulence", "Crease", "Sharpness",
                "ShapeTileH", "ShapeTileV", "MidTileH", "MidTileV", "FineTileH", "FineTileV",
                "ShapeLodBias", "MidLodBias", "FineLodBias", "WindShearBlocks",
                "CurlWarpBlocks", "CurlWarpVerticalBlocks", "CurlTileBlocks"
        };
        for (String uniform : floatUniforms) {
            assertTrue(fsh.contains("uniform float " + uniform + ";"),
                    "fragment shader must declare float uniform " + uniform);
            assertTrue(json.contains("\"name\": \"" + uniform + "\""),
                    "clouds.json must declare uniform " + uniform);
        }
        String[] vec2Uniforms = {"WindOffset"};
        for (String uniform : vec2Uniforms) {
            assertTrue(fsh.contains("uniform vec2 " + uniform + ";"),
                    "fragment shader must declare vec2 uniform " + uniform);
            assertTrue(json.contains("\"name\": \"" + uniform + "\""),
                    "clouds.json must declare uniform " + uniform);
        }
        String[] vec3Uniforms = {
                "CamPos", "CloudColor", "HorizonColor", "SunDir", "AmbientTop",
                "AmbientBottom", "SunColor"
        };
        for (String uniform : vec3Uniforms) {
            assertTrue(fsh.contains("uniform vec3 " + uniform + ";"),
                    "fragment shader must declare vec3 uniform " + uniform);
            assertTrue(json.contains("\"name\": \"" + uniform + "\""),
                    "clouds.json must declare uniform " + uniform);
        }
        assertTrue(vsh.contains("uniform float DomeRadius;"));
        assertTrue(json.contains("\"name\": \"DomeRadius\""));

        // Only the two 2D samplers may be declared in JSON: ShaderInstance.apply() binds JSON
        // samplers to GL_TEXTURE_2D, so sampler3D uniforms are configured manually by
        // CloudNoiseTextures (binding units 2/3 + glUniform1i). Listing them here would make
        // ShaderInstance bind a 2D texture id on the wrong target.
        assertTrue(json.contains("\"name\": \"Sampler0\""));
        assertTrue(json.contains("\"name\": \"Sampler1\""));
        assertFalse(json.contains("NoiseShape"),
                "sampler3D NoiseShape must NOT be a JSON sampler (manual binding only)");
        assertFalse(json.contains("NoiseDetail"),
                "sampler3D NoiseDetail must NOT be a JSON sampler (manual binding only)");
        assertTrue(json.contains("\"samplers\""));
        int samplerCount = countOccurrences(json.substring(json.indexOf("\"samplers\""),
                json.indexOf("\"uniforms\"")), "\"name\"");
        assertEquals(2, samplerCount, "clouds.json must list exactly Sampler0 and Sampler1");

        // JSON defaults carry the round-27 volume ranges/tiles and normal alpha blend.
        assertTrue(json.contains("\"values\": [ 158.0 ]"));
        assertTrue(json.contains("\"values\": [ 298.0 ]"));
        assertTrue(json.contains("\"name\": \"ShapeTileV\""));
        assertTrue(json.contains("\"values\": [ 240.0 ]"));
        assertTrue(json.contains("\"values\": [ 3000.0 ]"));
        assertTrue(json.contains("\"srcrgb\": \"srcalpha\""), "clouds.json normal blend srcrgb");
        assertTrue(json.contains("\"dstrgb\": \"1-srcalpha\""),
                "clouds.json normal blend dstrgb");
        // Obsolete round-24/25/26 uniforms must be gone from the JSON too.
        assertFalse(json.contains("SliceCount"));
        assertFalse(json.contains("SliceSpacing"));
        assertFalse(json.contains("SliceShearBlocks"));
        assertFalse(json.contains("SliceWarpBlocks"));
        assertFalse(json.contains("WeightNorm"));
        assertFalse(json.contains("VolumeShearBlocks"));
        assertFalse(json.contains("VolumeWarpBlocks"));
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
