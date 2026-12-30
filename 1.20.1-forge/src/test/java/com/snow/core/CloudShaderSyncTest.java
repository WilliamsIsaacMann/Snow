package com.snow.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the GPU cloud shader against drifting from the pure Java cloud volume constants.
 *
 * <p>Minecraft compiles {@code assets/snow/shaders/core/clouds.fsh} only at runtime and CI has
 * no GL context, so this test reads the shipped shader/JSON resources directly and asserts the
 * GLSL literals and uniform declarations still match {@link CloudVolume} and the renderer's
 * interface. Round 25 thickens the slabs, broadens the slice weights and adds cross-wind
 * slice warp plus stronger rounded-slice thresholds and cool underside shade; this test keeps
 * every one of those constants and the new uniform in sync before a shader regression can
 * reach the game.</p>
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
    void fragmentShaderRoundedEdgeAndShadeConstantsMatchCloudVolume() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        assertEquals(0.06f, CloudVolume.SLICE_EDGE_CENTER_THRESHOLD, 1e-6f);
        assertEquals(0.42f, CloudVolume.SLICE_EDGE_OUTER_THRESHOLD_DELTA, 1e-6f);
        assertEquals(0.78f, CloudVolume.SLICE_SHADE_BOTTOM, 1e-6f);
        assertEquals(1.00f, CloudVolume.SLICE_SHADE_TOP, 1e-6f);
        assertTrue(fsh.contains("EDGE_THRESHOLD_CENTER = 0.06;"),
                "GLSL EDGE_THRESHOLD_CENTER must match CloudVolume.SLICE_EDGE_CENTER_THRESHOLD");
        assertTrue(fsh.contains("EDGE_THRESHOLD_OUTER_DELTA = 0.42;"),
                "GLSL EDGE_THRESHOLD_OUTER_DELTA must match "
                        + "CloudVolume.SLICE_EDGE_OUTER_THRESHOLD_DELTA");
        assertTrue(fsh.contains("EDGE_ALPHA_UPPER = 0.92;"),
                "GLSL rounded-edge upper alpha ramp must stay 0.92");
        assertTrue(fsh.contains("smoothstep(edgeThreshold, EDGE_ALPHA_UPPER, tex.a)"),
                "outer 3D slices must round alpha with the shared edge threshold ramp");
        assertTrue(fsh.contains("mix(0.78, 1.0, t)"),
                "GLSL bottom-slice shade must match CloudVolume.SLICE_SHADE_BOTTOM/TOP");
        assertTrue(fsh.contains("vec3(0.82, 0.88, 0.97)"),
                "GLSL cool underside tint must be present for 3D cloud volumes");
    }

    @Test
    void shaderJsonDeclaresEveryUniformUsedByFragmentShader() {
        String fsh = resource("/assets/snow/shaders/core/clouds.fsh");
        String vsh = resource("/assets/snow/shaders/core/clouds.vsh");
        String json = resource("/assets/snow/shaders/core/clouds.json");
        String[] floatUniforms = {
                "CamPos", "LayerAltitude", "SliceSpacing", "SliceCount",
                "WeightNorm", "TileBlocks", "RotCos", "RotSin", "UvOffsetU", "UvOffsetV",
                "CloudColor", "HorizonColor", "LayerAlpha", "HazePass", "SliceShearBlocks",
                "SliceWarpBlocks", "WindDirX", "WindDirZ"
        };
        for (String uniform : floatUniforms) {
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
        // Custom shaders must keep the explicit normal alpha blend (round 22/23 gotcha:
        // ShaderInstance.apply() enforces the JSON blend state on every draw).
        assertTrue(json.contains("\"srcrgb\": \"srcalpha\""), "clouds.json normal blend srcrgb");
        assertTrue(json.contains("\"dstrgb\": \"1-srcalpha\""),
                "clouds.json normal blend dstrgb");
        // 2D mode must remain the exact flat sheet: shear/rounding/tint are gated to count > 1.
        assertTrue(fsh.contains("if (count > 1)"),
                "3D-only volumetric shading must stay gated off in 2D (single-slice) mode");
        assertTrue(fsh.contains("if (count > 1) {\n            float shear ="),
                "wind shear must be gated to 3D volume slices");
        assertTrue(fsh.contains("float crossWarp = (t - 0.5) * SliceWarpBlocks;"),
                "cross-wind slice warp must evolve the volume shape in 3D");
        assertTrue(fsh.contains("sqrt(max(sin(PI * t), 0.0)) * WeightNorm"),
                "GLSL slice weight must match CloudVolume.sliceWeight (sqrt(sin(pi*t)))");
    }
}
