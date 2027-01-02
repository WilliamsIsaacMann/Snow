#version 150

uniform sampler2D Sampler0; // 3D mode: weather map (R coverage, G type); 2D mode: tier sheet
uniform sampler2D Sampler1; // 3D mode: signed curl-noise map
uniform sampler3D NoiseShape;  // 128^3 Perlin-Worley shape volume (bound on unit 2)
uniform sampler3D NoiseDetail; // 64^3 Alligator detail volume (bound on unit 3)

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

// Round-27 3D volumetric cloud uniforms (Cloudscape / Nubis-style density + lighting).
uniform vec3 SunDir;
uniform vec3 AmbientTop;
uniform vec3 AmbientBottom;
uniform vec3 SunColor;
uniform vec2 WindOffset;
uniform float WeatherTileBlocks;
uniform float Coverage;
uniform float CloudType;
uniform float DensitySigma;
uniform float Erosion;
uniform float Turbulence;
uniform float Crease;
uniform float Sharpness;
uniform float ShapeTileH;
uniform float ShapeTileV;
uniform float MidTileH;
uniform float MidTileV;
uniform float FineTileH;
uniform float FineTileV;
uniform float ShapeLodBias;
uniform float MidLodBias;
uniform float FineLodBias;
uniform float WindShearBlocks;
uniform float CurlWarpBlocks;
uniform float CurlWarpVerticalBlocks;
uniform float CurlTileBlocks;

in vec3 rayDir;

out vec4 fragColor;

const float PI = 3.14159265358979323846;
const float HAZE_END = 0.42;

// ---- Round-27 3D cloud model constants: every value mirrors CloudVolume.java ----------
const int VOLUME_STEPS = 32;
const int LIGHT_STEPS = 4;
const float ADAPTIVE_STEP_MIN_FRACTION = 0.5;
const float ADAPTIVE_STEP_FULL_SEGMENT_BLOCKS = 2400.0;
const float LIGHT_STEP_START = 9.0;
const float LIGHT_STEP_GROWTH = 1.9;
const float MAX_RAY_DISTANCE = 6000.0;
const float EARLY_OUT_TRANSMITTANCE = 0.01;

const float SHAPE_RES = 128.0;
const float DETAIL_RES = 64.0;
const float WEATHER_DRIFT_FACTOR = 0.6;
const float DETAIL_DRIFT_FACTOR = 1.4;
const vec2 WEATHER_PAN = vec2(0.37, 0.19);
const float CURL_UV_OFFSET = 0.5;
const vec3 SHAPE_UV_OFFSET = vec3(0.13, 0.27, 0.41);
const vec3 DETAIL_UV_OFFSET = vec3(0.53, 0.31, 0.17);
const vec3 DETAIL_DECORRELATE = vec3(137.0, 29.0, -83.0);

const float WEATHER_COVERAGE_THRESHOLD_SCALE = 1.3;
const float WEATHER_COVERAGE_SOFTNESS = 0.45;
const float WEATHER_TYPE_JITTER = 0.7;
const float WEATHER_MIN_COVERAGE = 0.001;

const float SHAPE_FBM_WEIGHT_G = 0.625;
const float SHAPE_FBM_WEIGHT_B = 0.25;
const float SHAPE_FBM_WEIGHT_A = 0.125;
const vec3 DETAIL_OCTAVE_WEIGHTS = vec3(0.33333334);
const float TOP_COVERAGE_SHRINK = 0.5;
const float PROFILE_MID_TYPE = 0.5;
const float PROFILE_MIN_WIDTH = 0.001;
const vec3 STRATUS_PROFILE = vec3(0.07, 0.12, 0.25);
const vec3 STRATOCUMULUS_PROFILE = vec3(0.12, 0.35, 0.55);
const vec3 CUMULUS_PROFILE = vec3(0.10, 0.55, 1.00);
const float MID_EROSION_AMOUNT = 0.11;
const float FINE_EROSION_AMOUNT = 0.78;
const float FINE_EROSION_SKIP_THRESHOLD = 0.003;
const float DETAIL_WISPY_HEIGHT_SCALE = 8.0;
const float SHARPNESS_CUT = 0.05;
const float SHARPNESS_MIN_WIDTH = 0.03;
const float SHARPNESS_WIDTH_EXPONENT = 0.6;
const float DENSITY_CUT = 0.002;

const float HG_FORWARD_G = 0.82;
const float HG_BACK_G = -0.25;
const float PHASE_FORWARD_MIX = 0.72;
const float PHASE_STEP_SCALE_2 = 0.5;
const float PHASE_STEP_SCALE_3 = 0.25;
const float MULTISCAT_WEIGHT_2 = 0.5;
const float MULTISCAT_WEIGHT_3 = 0.25;
const float MULTISCAT_EXTINCTION_2 = 0.5;
const float MULTISCAT_EXTINCTION_3 = 0.25;
const float POWDER_STRENGTH = 0.6;
const float POWDER_BASE = 0.2;
const float POWDER_SCALE = 0.15;
const float CREASE_DEPTH_BASE = 0.05;
const float CREASE_DEPTH_SCALE = 1.5;
const float CREASE_DEPTH_HEIGHT_LOW = 0.30;
const float CREASE_DEPTH_HEIGHT_HIGH = 0.85;
const float CREASE_DEPTH_EXP_LOW = 0.5;
const float CREASE_DEPTH_EXP_HIGH = 2.0;
const float CREASE_VERTICAL_HEIGHT_LOW = 0.07;
const float CREASE_VERTICAL_HEIGHT_HIGH = 0.14;
const float CREASE_VERTICAL_LOW = 0.1;
const float CREASE_VERTICAL_HIGH = 1.0;
const float CREASE_VERTICAL_POWER = 0.8;
const float CREASE_INSCT_SCALE = 1.6;
const float AMBIENT_INSCT_WEIGHT = 0.6;

float remap(float v, float a, float b, float c, float d) {
    return c + (v - a) / (b - a) * (d - c);
}

float ign(vec2 p) {
    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
}

// ---- 2D flat-sheet UV projection (accepted legacy/2D mode) ---------------------------
vec2 cloudUv(float worldX, float worldZ) {
    return vec2((worldX * RotCos - worldZ * RotSin) / TileBlocks + UvOffsetU,
            (worldX * RotSin + worldZ * RotCos) / TileBlocks + UvOffsetV);
}

// ---- Round-27 volumetric cloud helpers (Cloudscape / Nubis-style) --------------------
// Vertical cloud-type profile: x = bottom fade start, y = bottom fade end,
// z = top fade start, w = top fade end (0 stratus -> 0.5 stratocumulus -> 1 cumulus).
vec4 cloudProfile(float t) {
    vec4 st = vec4(0.0, STRATUS_PROFILE);
    vec4 sc = vec4(0.0, STRATOCUMULUS_PROFILE);
    vec4 cu = vec4(0.0, CUMULUS_PROFILE);
    float c = clamp(t, 0.0, 1.0);
    return c < PROFILE_MID_TYPE ? mix(st, sc, c * 2.0) : mix(sc, cu, c * 2.0 - 1.0);
}

// Weather map -> (coverage 0..1, local cloud type 0..1). Same weather map for all tiers;
// changing Coverage grows/shrinks cloud clumps in place.
vec2 cloudWeather(vec3 W) {
    vec2 wind = WindOffset * WEATHER_DRIFT_FACTOR;
    vec2 uv = vec2(W.x - wind.x, W.z - wind.y) / WeatherTileBlocks + WEATHER_PAN;
    vec2 w = texture(Sampler0, uv).rg;
    float threshold = 1.0 - Coverage * WEATHER_COVERAGE_THRESHOLD_SCALE;
    float cov = smoothstep(threshold, threshold + WEATHER_COVERAGE_SOFTNESS,
            clamp(w.x, 0.0, 1.0));
    float type = clamp(CloudType + (clamp(w.y, 0.0, 1.0) - 0.5) * WEATHER_TYPE_JITTER,
            0.0, 1.0);
    return vec2(cov, type);
}

// Base cloud shape at W: Perlin-Worley shape remapped by the Worley FBM, gated by the
// cloud-type height profile and the weather coverage (shrinks toward the top -> domes).
float cloudBase(vec3 W, float h, vec2 wt, float lod) {
    if (wt.x <= WEATHER_MIN_COVERAGE || h < 0.0 || h > 1.0) {
        return 0.0;
    }
    vec2 wind = WindOffset;
    float px = W.x - wind.x + WindDirX * h * WindShearBlocks;
    float pz = W.z - wind.y + WindDirZ * h * WindShearBlocks;
    vec3 uv = vec3(px / ShapeTileH + SHAPE_UV_OFFSET.x,
            W.y / ShapeTileV + SHAPE_UV_OFFSET.y,
            pz / ShapeTileH + SHAPE_UV_OFFSET.z);
    vec4 n = textureLod(NoiseShape, uv, lod);
    float fbm = dot(n.gba, vec3(SHAPE_FBM_WEIGHT_G, SHAPE_FBM_WEIGHT_B,
            SHAPE_FBM_WEIGHT_A));
    float base = remap(n.r, fbm - 1.0, 1.0, 0.0, 1.0);
    vec4 g = cloudProfile(wt.y);
    base *= smoothstep(g.x, g.y, h) * (1.0 - smoothstep(g.z, g.w, h));
    float hn = clamp((h - g.y) / max(g.w - g.y, PROFILE_MIN_WIDTH), 0.0, 1.0);
    float cov = wt.x * mix(1.0, TOP_COVERAGE_SHRINK, hn * hn);
    if (cov <= WEATHER_MIN_COVERAGE) {
        return 0.0;
    }
    base = clamp((base - (1.0 - cov)) / max(cov, 0.0001), 0.0, 1.0) * cov;
    return clamp(base, 0.0, 1.0);
}

// One erosion octave: the detail FBM carves cloud edges more than dense cores; detail is
// wispy near the cloud base and billowy higher up (Cloudscape erodeOctave).
float erodeOctave(float b, vec3 p, float tileH, float tileV, float h, float amount,
        float fp, float lodBias) {
    float lod = clamp(fp + lodBias, 0.0, 5.0);
    vec3 uv = vec3(p.x / tileH + DETAIL_UV_OFFSET.x,
            p.y / tileV + DETAIL_UV_OFFSET.y,
            p.z / tileH + DETAIL_UV_OFFSET.z);
    float n = dot(textureLod(NoiseDetail, uv, lod).rgb, DETAIL_OCTAVE_WEIGHTS);
    float m = mix(n, 1.0 - n, clamp(h * DETAIL_WISPY_HEIGHT_SCALE, 0.0, 1.0));
    float threshold = m * Erosion * amount;
    return clamp((b - threshold) / max(1.0 - threshold, 0.0001), 0.0, 1.0);
}

// Cheap single-octave erosion used by light/shadow samples.
float cloudDetailLight(vec3 W, float h, float base) {
    vec2 wind = WindOffset * DETAIL_DRIFT_FACTOR;
    vec3 p = vec3(W.x - wind.x + DETAIL_DECORRELATE.x,
            W.y + DETAIL_DECORRELATE.y,
            W.z - wind.y + DETAIL_DECORRELATE.z);
    return erodeOctave(base, p, MidTileH, MidTileV, h, MID_EROSION_AMOUNT, 0.0, 0.0);
}

// Full two-stage erosion with curl turbulence warp (Cloudscape cloudDetail).
float cloudDetail(vec3 W, float h, float base, float fp) {
    vec2 wind = WindOffset * DETAIL_DRIFT_FACTOR;
    vec3 p = vec3(W.x - wind.x, W.y, W.z - wind.y);
    vec3 curl = textureLod(Sampler1, p.xz / CurlTileBlocks + CURL_UV_OFFSET, 0.0).rgb
            * 2.0 - 1.0;
    float fac = Turbulence * (1.0 - 0.7 * clamp(h, 0.0, 1.0));
    p.x += curl.x * CurlWarpBlocks * fac;
    p.z += curl.z * CurlWarpBlocks * fac;
    p.y += curl.y * CurlWarpVerticalBlocks * fac;
    float b = erodeOctave(base, p + DETAIL_DECORRELATE, MidTileH, MidTileV, h,
            MID_EROSION_AMOUNT, fp, MidLodBias);
    if (b <= FINE_EROSION_SKIP_THRESHOLD) {
        return 0.0;
    }
    return erodeOctave(b, p, FineTileH, FineTileV, h, FINE_EROSION_AMOUNT, fp,
            FineLodBias);
}

// Optical depth toward the sun with exponentially growing steps; the first two steps use
// the eroded detail shape, later steps use the base shape (Cloudscape lightOD).
float lightOD(vec3 W, vec2 wt, float sigma) {
    float od = 0.0;
    vec3 p = W;
    float ds = LIGHT_STEP_START;
    for (int i = 0; i < LIGHT_STEPS; i++) {
        p += SunDir * ds;
        float hf = (p.y - VolumeMinAltitude) / max(VolumeMaxAltitude - VolumeMinAltitude, 1.0);
        if (hf > 1.0 || hf < 0.0) {
            break;
        }
        float b = cloudBase(p, hf, wt, 1.0);
        if (b > 0.0) {
            float d = i < 2 ? cloudDetailLight(p, hf, b) : b * 0.8;
            od += d * ds;
        }
        ds *= LIGHT_STEP_GROWTH;
    }
    return od * sigma;
}

// Henyey-Greenstein phase function.
float phaseHG(float c, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (4.0 * PI * pow(max(1.0 + g2 - 2.0 * g * c, 1e-4), 1.5));
}

// Dual-lobe cloud phase: forward scattering dominates, with a soft back lobe.
float cloudPhase(float c, float k) {
    return mix(phaseHG(c, HG_BACK_G * k), phaseHG(c, HG_FORWARD_G * k), PHASE_FORWARD_MIX);
}

// Multi-scattering Beer approximation: three attenuation octaves.
float multiScatterBeer(float ph0, float ph1, float ph2, float od) {
    return ph0 * exp(-od)
            + MULTISCAT_WEIGHT_2 * ph1 * exp(-od * MULTISCAT_EXTINCTION_2)
            + MULTISCAT_WEIGHT_3 * ph2 * exp(-od * MULTISCAT_EXTINCTION_3);
}

float powderWeight(float cosSun) {
    return POWDER_STRENGTH * clamp(0.5 - 0.5 * cosSun, 0.0, 1.0) + POWDER_BASE;
}

// Nubis in-scatter probability: thin outer density and cloud bases receive less
// in-scattered light -> dark creases between billows, bright rounded rims.
float creaseInScatter(float unscaledDensity, float h) {
    float depthP = CREASE_DEPTH_BASE + pow(clamp(unscaledDensity * CREASE_DEPTH_SCALE, 0.0, 1.0),
            clamp(remap(h, CREASE_DEPTH_HEIGHT_LOW, CREASE_DEPTH_HEIGHT_HIGH,
                    CREASE_DEPTH_EXP_LOW, CREASE_DEPTH_EXP_HIGH),
                    CREASE_DEPTH_EXP_LOW, CREASE_DEPTH_EXP_HIGH));
    float vertP = pow(clamp(remap(h, CREASE_VERTICAL_HEIGHT_LOW,
            CREASE_VERTICAL_HEIGHT_HIGH, CREASE_VERTICAL_LOW, CREASE_VERTICAL_HIGH),
            CREASE_VERTICAL_LOW, CREASE_VERTICAL_HIGH), CREASE_VERTICAL_POWER);
    float combined = clamp(depthP * vertP * CREASE_INSCT_SCALE, 0.0, 1.0);
    return mix(1.0, combined, clamp(Crease, 0.0, 1.0));
}

void main() {
    // Per-fragment ray direction: the dome mesh only carries directions, so world-anchored
    // cloud coordinates are computed per pixel (no faceted polygon projection).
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

    // 3D mode: continuous sky-wide raymarched volumetric cloud field
    // [VolumeMinAltitude, VolumeMaxAltitude] driven by 3D Perlin-Worley/Alligator noise.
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

    // Aerial-perspective haze: near the horizon clouds dissolve into the exact sky/fog
    // horizon color inside this same pass (merged haze, no separate mask draw).
    float haze = 0.0;
    if (dir.y > 0.0) {
        float elevation = asin(clamp(dir.y, 0.0, 1.0));
        haze = 1.0 - smoothstep(0.0, HAZE_END, elevation);
    }

    float range = max(yMax - yMin, 1.0);
    float seg = t1 - t0;
    float stepCountF = mix(float(VOLUME_STEPS) * ADAPTIVE_STEP_MIN_FRACTION,
            float(VOLUME_STEPS),
            clamp(seg / ADAPTIVE_STEP_FULL_SEGMENT_BLOCKS, 0.0, 1.0));
    int stepCount = max(1, int(stepCountF + 0.5));
    float dt = seg / float(stepCount);
    float t = t0 + dt * ign(gl_FragCoord.xy);

    float cosT = dot(dir, SunDir);
    float ph0 = cloudPhase(cosT, 1.0);
    float ph1 = cloudPhase(cosT, PHASE_STEP_SCALE_2);
    float ph2 = cloudPhase(cosT, PHASE_STEP_SCALE_3);
    float powderW = powderWeight(cosT);
    float sigma = DensitySigma;
    float sw = mix(1.0, SHARPNESS_MIN_WIDTH,
            pow(clamp(Sharpness, 0.0, 1.0), SHARPNESS_WIDTH_EXPONENT));

    float transmittance = 1.0;
    vec3 accumRGB = vec3(0.0);

    for (int i = 0; i < VOLUME_STEPS; i++) {
        if (i >= stepCount || t >= t1 || transmittance < EARLY_OUT_TRANSMITTANCE) {
            break;
        }
        vec3 W = CamPos + dir * t;
        float h = clamp((W.y - yMin) / range, 0.0, 1.0);
        float lt = log2(max(t, 1.0));
        float lodS = clamp(lt + ShapeLodBias, 0.0, 5.0);
        vec2 wt = cloudWeather(W);
        float base = cloudBase(W, h, wt, lodS);
        if (base > 0.0) {
            float dens = cloudDetail(W, h, base, lt);
            float dens0 = dens;
            dens = clamp((dens - Sharpness * SHARPNESS_CUT) / max(sw, 0.0001), 0.0, 1.0);
            if (dens > DENSITY_CUT) {
                float sE = dens * sigma;
                float od = lightOD(W, wt, sigma);
                float beer = multiScatterBeer(ph0, ph1, ph2, od);
                float powder = mix(1.0, 1.0 - exp(-sE * POWDER_SCALE), powderW);
                float inScat = creaseInScatter(dens0, h);
                vec3 amb = mix(AmbientBottom, AmbientTop, h)
                        * mix(1.0, inScat, AMBIENT_INSCT_WEIGHT);
                vec3 sampleColor = SunColor * beer * powder * inScat + amb;
                float a = 1.0 - exp(-sE * dt);
                accumRGB += transmittance * a * sampleColor;
                transmittance *= (1.0 - a);
            }
            t += dt;
        } else {
            // Empty space: skip two steps at once (Cloudscape fast path).
            t += dt * 2.0;
        }
    }

    float accumA = 1.0 - transmittance;
    if (transmittance < EARLY_OUT_TRANSMITTANCE) {
        accumA = 1.0;
    }
    if (accumA <= 0.001) {
        discard;
    }
    // Unpremultiplied color + total alpha for normal alpha blending over terrain/sky.
    vec3 cloudRGB = accumRGB / max(accumA, 0.0001);
    cloudRGB = mix(cloudRGB, HorizonColor, haze);
    fragColor = vec4(clamp(cloudRGB, 0.0, 1.0), clamp(accumA, 0.0, 1.0));
}
