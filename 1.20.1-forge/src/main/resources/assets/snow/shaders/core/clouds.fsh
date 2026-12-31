#version 150

uniform sampler2D Sampler0;
uniform vec3 CamPos;
uniform float VolumeMinAltitude;
uniform float VolumeMaxAltitude;
uniform float LayerAltitude;
uniform float TileBlocks;
uniform float RotCos;
uniform float RotSin;
uniform float UvOffsetU;
uniform float UvOffsetV;
uniform vec3 CloudColor;
uniform vec3 HorizonColor;
uniform float LayerAlpha;
uniform float HazePass;
uniform float Volume3D;
uniform float WindDirX;
uniform float WindDirZ;
uniform float VolumeShearBlocks;
uniform float VolumeWarpBlocks;

in vec3 rayDir;

out vec4 fragColor;

const float PI = 3.14159265358979323846;
const float HAZE_END = 0.42;
const float MAX_RAY_DISTANCE = 6000.0;

// Round-26 continuous sky-wide cloud volume: every constant mirrors CloudVolume in Java.
const int VOLUME_STEPS = 18;
const float SHAPE_ALPHA_LOW = 0.12;
const float SHAPE_ALPHA_HIGH = 0.88;
const float RELIEF_LOW = 0.42;
const float RELIEF_HIGH = 0.95;
const float SHAPE_RELIEF_FLOOR = 0.55;
const float SHAPE_RELIEF_GAIN = 0.45;
const float BASE_FRACTION_HIGH = 0.29;
const float BASE_SHAPE_DROP_FRACTION = 0.27;
const float THICKNESS_MIN_FRACTION = 0.17;
const float THICKNESS_SHAPE_FRACTION = 0.80;
const float PROFILE_BOTTOM_RISE = 0.14;
const float PROFILE_TOP_FALL_START = 0.58;
const float EXTINCTION_PER_BLOCK = 0.06;
const float SHADE_BOTTOM = 0.62;
const float SHADE_TOP = 1.00;
const float SHADE_RAMP = 1.15;
const vec3 UNDERSIDE_TINT = vec3(0.80, 0.86, 0.97);

vec2 cloudUv(float worldX, float worldZ) {
    return vec2((worldX * RotCos - worldZ * RotSin) / TileBlocks + UvOffsetU,
            (worldX * RotSin + worldZ * RotCos) / TileBlocks + UvOffsetV);
}

void main() {
    // Per-fragment ray direction: the dome mesh only carries directions, so world-anchored
    // cloud UVs are computed per pixel (no faceted polygon texture projection).
    vec3 dir = normalize(rayDir);

    // 2D mode (Video Settings "Snow clouds: 2D"): the accepted flat multi-altitude sheets.
    // One plane at LayerAltitude per layer, normal pass + horizon-colored haze pass.
    if (Volume3D < 0.5) {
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
        if (abs(dir.y) < 0.00005) {
            discard;
        }
        float rayDistance = (LayerAltitude - CamPos.y) / dir.y;
        if (rayDistance <= 0.0) {
            discard;
        }
        float distanceForUv = min(rayDistance, MAX_RAY_DISTANCE);
        float worldX = CamPos.x + dir.x * distanceForUv;
        float worldZ = CamPos.z + dir.z * distanceForUv;
        vec4 tex = texture(Sampler0, cloudUv(worldX, worldZ));
        float alpha = clamp(tex.a * LayerAlpha * profile, 0.0, 1.0);
        if (alpha <= 0.001) {
            discard;
        }
        vec3 color = haze > 0.5 ? HorizonColor : tex.rgb * CloudColor;
        fragColor = vec4(color, alpha);
        return;
    }

    // 3D mode: ONE continuous sky-wide raymarched cloud volume spanning
    // [VolumeMinAltitude, VolumeMaxAltitude]. Thin, light wisps and thick, heavy cloud towers
    // are all part of the same field, with real vertical extent that grows with density.
    float yMin = VolumeMinAltitude;
    float yMax = VolumeMaxAltitude;
    float dy = dir.y;
    float t0;
    float t1;
    if (abs(dy) < 0.00001) {
        if (CamPos.y < yMin || CamPos.y > yMax) {
            discard;
        }
        t0 = 0.0;
        t1 = MAX_RAY_DISTANCE;
    } else {
        float ta = (yMin - CamPos.y) / dy;
        float tb = (yMax - CamPos.y) / dy;
        t0 = max(min(ta, tb), 0.0);
        t1 = min(max(ta, tb), MAX_RAY_DISTANCE);
        if (t1 <= t0) {
            discard;
        }
    }

    // Aerial-perspective haze: near the horizon clouds dissolve into the exact sky/fog horizon
    // color inside this same pass (no separate haze draw or zoomed-out dome pass).
    float haze = 0.0;
    if (dir.y > 0.0) {
        float elevation = asin(clamp(dir.y, 0.0, 1.0));
        haze = 1.0 - smoothstep(0.0, HAZE_END, elevation);
    }

    float range = max(yMax - yMin, 1.0);
    float stepLength = (t1 - t0) / float(VOLUME_STEPS);
    float accumA = 0.0;
    vec3 accumRGB = vec3(0.0);

    for (int i = 0; i < VOLUME_STEPS; i++) {
        float t = t0 + (float(i) + 0.5) * stepLength;
        float worldX = CamPos.x + dir.x * t;
        float worldZ = CamPos.z + dir.z * t;
        float worldY = CamPos.y + dy * t;
        float heightNorm = clamp((worldY - yMin) / range, 0.0, 1.0);

        // Height-dependent wind shear + cross-wind warp so every altitude samples different
        // cloud structure (evolving billowing sides) instead of extruding one silhouette.
        float shear = (heightNorm - 0.5) * VolumeShearBlocks;
        worldX += WindDirX * shear;
        worldZ += WindDirZ * shear;
        float warp = (heightNorm - 0.5) * VolumeWarpBlocks;
        worldX += -WindDirZ * warp;
        worldZ += WindDirX * warp;

        vec4 tex = texture(Sampler0, cloudUv(worldX, worldZ));
        if (tex.a <= 0.001) {
            continue;
        }
        float luminance = dot(tex.rgb, vec3(0.299, 0.587, 0.114));
        float shape = smoothstep(SHAPE_ALPHA_LOW, SHAPE_ALPHA_HIGH, clamp(tex.a, 0.0, 1.0))
                * (SHAPE_RELIEF_FLOOR
                        + SHAPE_RELIEF_GAIN * smoothstep(RELIEF_LOW, RELIEF_HIGH,
                                clamp(luminance, 0.0, 1.0)));
        if (shape <= 0.0005) {
            continue;
        }

        // Thin locations are short, light cloud near the middle altitude; dense bright cores
        // grow much thicker, extending both downward and upward (real height increases).
        float base = yMin + (BASE_FRACTION_HIGH - BASE_SHAPE_DROP_FRACTION * shape) * range;
        float thickness = (THICKNESS_MIN_FRACTION
                + THICKNESS_SHAPE_FRACTION * shape) * range;
        float top = base + thickness;
        if (worldY < base || worldY > top) {
            continue;
        }
        float hfrac = clamp((worldY - base) / max(thickness, 1.0), 0.0, 1.0);
        float profile = smoothstep(0.0, PROFILE_BOTTOM_RISE, hfrac)
                * (1.0 - smoothstep(PROFILE_TOP_FALL_START, 1.0, hfrac));
        if (profile <= 0.001) {
            continue;
        }

        float density = clamp(tex.a, 0.0, 1.0) * shape * profile;
        float opticalDepth = density * stepLength * EXTINCTION_PER_BLOCK
                * clamp(LayerAlpha, 0.0, 1.0);
        float alpha = 1.0 - exp(-opticalDepth);
        if (alpha <= 0.0005) {
            continue;
        }

        float shade = SHADE_BOTTOM
                + (SHADE_TOP - SHADE_BOTTOM) * clamp(hfrac * SHADE_RAMP, 0.0, 1.0);
        vec3 tint = mix(UNDERSIDE_TINT, vec3(1.0), hfrac);
        vec3 sampleColor = tex.rgb * CloudColor * tint * shade;

        accumRGB += (1.0 - accumA) * alpha * sampleColor;
        accumA += (1.0 - accumA) * alpha;
        if (accumA >= 0.995) {
            break;
        }
    }

    if (accumA <= 0.001) {
        discard;
    }
    // Unpremultiplied color + total alpha for normal alpha blending over the terrain/sky.
    vec3 cloudRGB = accumRGB / max(accumA, 0.0001);
    cloudRGB = mix(cloudRGB, HorizonColor, haze);
    fragColor = vec4(cloudRGB, clamp(accumA, 0.0, 1.0));
}
