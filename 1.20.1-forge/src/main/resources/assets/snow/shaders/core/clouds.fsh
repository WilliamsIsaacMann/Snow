#version 150

uniform sampler2D Sampler0;
uniform vec3 CamPos;
uniform float LayerAltitude;
uniform float SliceSpacing;
uniform float SliceCount;
uniform float WeightNorm;
uniform float TileBlocks;
uniform float RotCos;
uniform float RotSin;
uniform float UvOffsetU;
uniform float UvOffsetV;
uniform vec3 CloudColor;
uniform vec3 HorizonColor;
uniform float LayerAlpha;
uniform float HazePass;
uniform float SliceShearBlocks;
uniform float SliceWarpBlocks;
uniform float WindDirX;
uniform float WindDirZ;

in vec3 rayDir;

out vec4 fragColor;

const float PI = 3.14159265358979323846;
const float HAZE_END = 0.42;
const float MAX_RAY_DISTANCE = 6000.0;
// Mirrors CloudVolume.SLICE_EDGE_* constants: outer 3D slices shed faint fringes so the
// volume bulges in the middle (rounded billowing silhouette), never a hard vertical wall.
const float EDGE_THRESHOLD_CENTER = 0.06;
const float EDGE_THRESHOLD_OUTER_DELTA = 0.42;
const float EDGE_ALPHA_UPPER = 0.92;

void main() {
    // Per-fragment ray direction: the dome mesh only carries directions, so world-anchored
    // planar cloud UVs are computed per pixel (no faceted polygon texture projection).
    vec3 dir = normalize(rayDir);

    // Horizon haze profile, identical to AtmosphereSky.cloudHorizonFade(elevation):
    // fade -> 1 at the horizon and -> 0 above HAZE_END (~24 deg). Below the horizon there
    // is no horizon haze (only relevant when flying above the cloud slab).
    float haze = HazePass > 0.5 ? 1.0 : 0.0;
    float fade = 0.0;
    if (dir.y > 0.0) {
        float elevation = asin(clamp(dir.y, 0.0, 1.0));
        fade = 1.0 - smoothstep(0.0, HAZE_END, elevation);
    }
    float profile = haze > 0.5 ? fade : (1.0 - fade);
    if (profile <= 0.002) {
        discard;
    }

    int count = int(SliceCount + 0.5);
    if (count < 1) {
        discard;
    }

    // In 3D mode each compositing layer is a thick slab of 'count' slices (34 blocks / 8 slices
    // for the main deck, 12 blocks / 5 slices for scud); in 2D mode count = 1 and
    // SliceSpacing = 0, giving the previous flat plane. For a camera below the slab, lowest
    // slices are nearest; from above, highest slices are nearest (front-to-back).
    bool fromAbove = CamPos.y > LayerAltitude;
    float accumA = 0.0;
    vec3 accumRGB = vec3(0.0);

    for (int i = 0; i < 10; i++) {
        if (i >= count) {
            break;
        }
        int slice = fromAbove ? count - 1 - i : i;
        float t = (float(slice) + 0.5) / float(count);
        float altitude = LayerAltitude
                + (float(slice) + 0.5 - 0.5 * float(count)) * SliceSpacing;

        float dy = dir.y;
        if (abs(dy) < 0.00005) {
            continue;
        }
        float rayDistance = (altitude - CamPos.y) / dy;
        if (rayDistance <= 0.0) {
            continue;
        }
        // Clamp the horizontal projection distance near the horizon like the 2D renderer
        // did; the horizon haze has already faded/discarded there anyway.
        float distanceForUv = min(rayDistance, MAX_RAY_DISTANCE);
        float worldX = CamPos.x + dir.x * distanceForUv;
        float worldZ = CamPos.z + dir.z * distanceForUv;
        // Real 3D volume shape: upper slices lean downwind AND slide across the wind, so each
        // altitude samples visibly different cloud structure instead of stacking the same
        // silhouette. Both terms vanish in 2D (count == 1).
        if (count > 1) {
            float shear = (t - 0.5) * SliceShearBlocks;
            worldX += WindDirX * shear;
            worldZ += WindDirZ * shear;
            float crossWarp = (t - 0.5) * SliceWarpBlocks;
            worldX += -WindDirZ * crossWarp;
            worldZ += WindDirX * crossWarp;
        }
        float u = (worldX * RotCos - worldZ * RotSin) / TileBlocks + UvOffsetU;
        float v = (worldX * RotSin + worldZ * RotCos) / TileBlocks + UvOffsetV;

        vec4 tex = texture(Sampler0, vec2(u, v));
        if (tex.a <= 0.001) {
            continue;
        }
        // Rounded 3D volume edges: outer slices require denser texels, carving the variable
        // overcast alpha and soft fringes into rounded billowing lobes. In 2D mode (count == 1)
        // the texture alpha is used unchanged.
        float volumeAlpha = tex.a;
        if (count > 1) {
            float edgeThreshold = EDGE_THRESHOLD_CENTER
                    + EDGE_THRESHOLD_OUTER_DELTA * abs(2.0 * t - 1.0);
            volumeAlpha = smoothstep(edgeThreshold, EDGE_ALPHA_UPPER, tex.a);
        }

        // Broad square-root bell vertical opacity profile (CloudVolume.sliceWeight): soft slab
        // edges with real silhouette mass in the outer slices and a dense cloud core. For
        // count == 1, t = 0.5 and WeightNorm == 1 so this is exactly the flat sheet alpha.
        float sliceWeight = sqrt(max(sin(PI * t), 0.0)) * WeightNorm;
        float alpha = clamp(volumeAlpha * LayerAlpha * sliceWeight * profile, 0.0, 1.0);
        if (alpha <= 0.0005) {
            continue;
        }

        vec3 sliceColor;
        if (haze > 0.5) {
            // Aerial-perspective haze pass: the mask texture's coverage in horizon color.
            sliceColor = HorizonColor;
        } else {
            // Vertical volume lighting: lower slices shaded with a cool blue-grey underside
            // tint, upper slices bright white. Disabled for a single 2D slice so its color
            // matches the flat pass exactly.
            float shade = 1.0;
            vec3 sliceTint = vec3(1.0);
            if (count > 1) {
                shade = mix(0.78, 1.0, t);
                sliceTint = mix(vec3(0.82, 0.88, 0.97), vec3(1.0), t);
            }
            sliceColor = tex.rgb * CloudColor * sliceTint * shade;
        }

        // Front-to-back compositing of this pixel's volume slices into one blend result.
        accumRGB += (1.0 - accumA) * alpha * sliceColor;
        accumA += (1.0 - accumA) * alpha;
        if (accumA >= 0.997) {
            break;
        }
    }

    if (accumA <= 0.001) {
        discard;
    }
    // Unpremultiplied color + total alpha for normal alpha blending over the scene.
    fragColor = vec4(accumRGB / accumA, accumA);
}
