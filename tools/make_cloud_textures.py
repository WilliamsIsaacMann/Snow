#!/usr/bin/env python3
"""Generates the realistic Alaska-inspired weather cloud deck textures for Snow worlds.

Six tileable RGBA cloud layers drive the in-game cloud decks (see SnowCloudRenderer):
``clouds_clear.png`` (sparse fair-weather cumulus banks), ``clouds_stratus.png`` (broken
light-snow stratocumulus), ``clouds_medium.png`` (layered altocumulus/altostratus veil),
``clouds_heavy.png`` (thick textured nimbostratus deck), ``clouds_blizzard.png`` (darker
wind-streaked storm deck) and ``clouds_scud.png`` (low ragged pannus shreds). Each sheet
also gets a white-RGB ``*_mask.png`` twin carrying ONLY the coverage alpha: the renderer uses
that mask for the aerial-perspective haze toward the horizon so distant clouds dissolve into
the exact horizon/fog color without a cloud-free band.

Morphology (round 24 - after round-23 clouds read as giant smooth blobs):

* Multi-scale cloud structure: large wind-elongated coverage banks + soft rounded billows at
  several sizes (5x4, 11x8, 23x17, 46x34 cells) + fine warped fBM + broad lenticular wave
  fields, all derived from periodic FFT / wrapped Worley fields. Every cellular bump is
  heavily Gaussian-blurred and domain-warped before use, so no hard cells or grid ever show;
  the added small-scale detail is what makes the clouds read as three-dimensional puffy
  cloud masses instead of flat blurred blobs at Minecraft's world scale.
* Fair-weather / stratocumulus: ONE shared multi-scale field (seed 3301). Clear is the
  high-density core of that same field, additionally gated by the large-scale coverage bank
  so only coherent fair-weather banks survive (about 23% coverage vs 49% for stratus), which
  keeps clear <-> snow transitions growing/shrinking the same cloud positions.
* Layered altocumulus / altostratus veil: continuous multi-scale deck with slow wind-stretched
  wave rolls, soft billows and fine detail, cool grey-blue shadows and bright ridges.
* Nimbostratus / storm blizzard: progressively darker full decks with large turbulent billows,
  wind streaks and ragged texture; the blizzard sheet is stretched along the wind.
* Scud: sparse soft wind-stretched low shreds with ragged, feathered edges.
* Lighting: baked multi-scale heightfield shading (three blurred-density height levels with
  Lambert light from the upper-left) plus thick-core darkening, broad/fine mottling, bright
  edge lift on thin cloud rims and a cool blue-grey tint in shadows. This is the photographic
  cloud lighting look; the in-game volumetric shader adds per-slice shear, rounded volume
  edges and a cool shaded underside on top of the baked diffuse texture detail.

Usage: python3 Snow/tools/make_cloud_textures.py [--preview DIR]
"""
from __future__ import annotations

import argparse
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = (
    ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "snow"
    / "textures" / "environment"
)
SIZE = 1024


def band_noise(n: int, k_lo: float, k_hi: float, beta: float, rng: np.random.Generator,
               stretch_x: float = 1.0, stretch_y: float = 1.0,
               angle: float = 0.0) -> np.ndarray:
    """Periodic band-limited 1/f^beta noise (FFT filtered, wrap-seamless), unit std."""
    white = rng.standard_normal((n, n))
    spectrum = np.fft.fft2(white)
    fy = np.fft.fftfreq(n) * n
    fx = np.fft.fftfreq(n) * n
    ca, sa = np.cos(angle), np.sin(angle)
    kr = fx[None, :] * ca + fy[:, None] * sa
    ks = -fx[None, :] * sa + fy[:, None] * ca
    # stretch_x > 1 elongates features along the X (wind) axis.
    k = np.sqrt((kr * stretch_x) ** 2 + (ks * stretch_y) ** 2)
    lo = np.clip((k - k_lo) / (0.25 * k_lo + 1e-6), 0.0, 1.0)
    hi = np.clip((k_hi - k) / (0.25 * k_hi + 1e-6), 0.0, 1.0)
    safe_k = np.where(k > 0, k, 1.0)
    amp = np.where(k > 0, safe_k ** (-beta), 0.0) * lo * hi
    out = np.fft.ifft2(spectrum * amp).real
    std = out.std()
    return out / std if std > 1e-9 else out


def norm01(values: np.ndarray, lo: float = 0.5, hi: float = 99.5) -> np.ndarray:
    p_lo, p_hi = np.percentile(values, [lo, hi])
    return np.clip((values - p_lo) / max(p_hi - p_lo, 1e-9), 0.0, 1.0)


def sample_periodic(field: np.ndarray, sx: np.ndarray, sy: np.ndarray) -> np.ndarray:
    n = field.shape[0]
    y0 = np.floor(sy).astype(int)
    x0 = np.floor(sx).astype(int)
    fy = sy - y0
    fx = sx - x0
    y0 %= n
    x0 %= n
    y1 = (y0 + 1) % n
    x1 = (x0 + 1) % n
    if field.ndim == 3:
        fx = fx[..., None]
        fy = fy[..., None]
    return (field[y0, x0] * (1 - fx) * (1 - fy)
            + field[y0, x1] * fx * (1 - fy)
            + field[y1, x0] * (1 - fx) * fy
            + field[y1, x1] * fx * fy)


def warp(field: np.ndarray, rng: np.random.Generator, strength: float,
         k_lo: float = 1.0, k_hi: float = 7.0) -> np.ndarray:
    n = field.shape[0]
    wx = band_noise(n, k_lo, k_hi, 1.6, rng)
    wy = band_noise(n, k_lo, k_hi, 1.6, rng)
    ys, xs = np.mgrid[0:n, 0:n].astype(np.float64)
    return sample_periodic(field, xs + wx * strength, ys + wy * strength)


def smoothstep(lo: float, hi: float, x: np.ndarray) -> np.ndarray:
    if hi <= lo:
        return (x >= hi).astype(np.float64)
    t = np.clip((x - lo) / (hi - lo), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def periodic_blur(field: np.ndarray, radius: float) -> np.ndarray:
    n = field.shape[0]
    spectrum = np.fft.fft2(field)
    kx = np.fft.fftfreq(n)
    ky = np.fft.fftfreq(n)
    k2 = kx[None, :] ** 2 + ky[:, None] ** 2
    spectrum *= np.exp(-2.0 * (np.pi ** 2) * (radius ** 2) * k2)
    return np.fft.ifft2(spectrum).real


def worley_bumps(n: int, cells_x: int, cells_y: int, rng: np.random.Generator,
                 jitter: float = 0.95) -> tuple[np.ndarray, np.ndarray]:
    """Periodic jittered-grid cellular noise: returns (f1_normalized, bump)."""
    ys, xs = np.mgrid[0:n, 0:n].astype(np.float64)
    px = xs / n * cells_x
    py = ys / n * cells_y
    ix = np.floor(px).astype(np.int32)
    iy = np.floor(py).astype(np.int32)
    fx = px - ix
    fy = py - iy
    off = (1.0 - jitter) * 0.5
    jx = rng.uniform(0.0, jitter, (cells_y, cells_x)) + off
    jy = rng.uniform(0.0, jitter, (cells_y, cells_x)) + off
    f1 = np.full((n, n), 1.0e9, dtype=np.float64)
    for dy in (-1, 0, 1):
        for dx in (-1, 0, 1):
            cx = (ix + dx) % cells_x
            cy = (iy + dy) % cells_y
            ox = (dx + jx[cy, cx] - fx) / cells_x
            oy = (dy + jy[cy, cx] - fy) / cells_y
            d = np.sqrt(ox * ox + oy * oy)
            f1 = np.minimum(f1, d)
    f1n = norm01(f1, 0.2, 99.8)
    bump = 1.0 - smoothstep(0.0, 0.92, f1n)
    return f1n, bump


def soft_billows(n: int, rng: np.random.Generator, cells_x: int, cells_y: int,
                 blur_radius: float, warp_coarse: float = 18.0,
                 warp_fine: float = 4.0) -> np.ndarray:
    """Soft rounded puffs: cellular bumps blurred wide and warped so no cells/grid remain."""
    _, bump = worley_bumps(n, cells_x, cells_y, rng)
    bump = periodic_blur(bump, blur_radius)
    if warp_coarse > 0.0:
        bump = warp(bump, rng, warp_coarse, 0.8, 2.8)
    if warp_fine > 0.0:
        bump = warp(bump, rng, warp_fine, 3.0, 12.0)
    return norm01(bump)


def _lambert(height: np.ndarray, slope: float, lx: float = -0.42, ly: float = -0.52,
             lz: float = 0.74) -> np.ndarray:
    """Lambert light from upper-left/above for a periodic heightfield (image y points down)."""
    gx = (np.roll(height, -1, axis=1) - np.roll(height, 1, axis=1)) * 0.5
    gy = (np.roll(height, -1, axis=0) - np.roll(height, 1, axis=0)) * 0.5
    nx = -gx * slope
    ny = -gy * slope
    nz = np.ones_like(nx)
    inv = 1.0 / np.sqrt(nx * nx + ny * ny + nz * nz)
    nx *= inv
    ny *= inv
    nz *= inv
    return np.clip(nx * lx + ny * ly + nz * lz, 0.0, 1.0)


def shaded_rgb(density: np.ndarray, mask: np.ndarray, rng: np.random.Generator,
               cfg: dict) -> np.ndarray:
    """Baked multi-scale cloud lighting with cool blue-grey shadows and bright ridges.

    Three blurred-density height levels (large lobes, puffs, fine billows) are lit with
    upper-left Lambert relief, combined with thick-core darkening, broad/fine mottling and
    a gentle rim lift on thin cloud edges. Shadows get a subtle cool blue-grey tint (Alaska
    overcast light) so clouds read as photographic volumes rather than grey flat blobs.
    """
    n = density.shape[0]
    h1 = periodic_blur(density, cfg.get("r1", 11.0))
    h2 = periodic_blur(density, cfg.get("r2", 4.8))
    h3 = periodic_blur(density, cfg.get("r3", 2.0))
    l1 = _lambert(h1, cfg.get("s1", 46.0))
    l2 = _lambert(h2, cfg.get("s2", 85.0))
    l3 = _lambert(h3, cfg.get("s3", 130.0))
    lambert = 0.44 * l1 + 0.35 * l2 + 0.21 * l3
    thickness = smoothstep(0.10, 0.92, density)
    broad = norm01(band_noise(n, 1.0, 5.0, 1.25, rng, stretch_x=cfg.get("broad_stretch", 1.4)))
    mottle = norm01(band_noise(n, 5.0, 20.0, 1.35, rng, stretch_x=1.2))
    grain = norm01(band_noise(n, 20.0, 55.0, 1.4, rng, stretch_x=1.2))
    brightness = (
        cfg["base"]
        - cfg.get("thick_dark", 0.18) * thickness
        + cfg.get("relief", 0.36) * (lambert - 0.60)
        + cfg.get("broad_amp", 0.035) * (broad - 0.5) * 2.0
        + cfg.get("fine_amp", 0.030) * (mottle - 0.5) * 2.0
        + cfg.get("grain_amp", 0.012) * (grain - 0.5) * 2.0
    )
    edge = 1.0 - smoothstep(0.25, 0.90, mask)
    brightness += cfg.get("edge_lift", 0.075) * edge * (0.4 + 0.6 * lambert)
    brightness = np.clip(brightness, cfg.get("min_bright", 0.40), 0.992)
    cool = np.clip((0.86 - brightness) / 0.26, 0.0, 1.0)
    r = brightness * (0.992 - 0.085 * cool)
    g = brightness * (0.995 - 0.040 * cool)
    b = brightness * (1.000 + 0.008 * cool)
    return np.clip(np.stack([r, g, b], axis=-1), 0.0, 1.0)


def make_rgba(alpha: np.ndarray, rgb: np.ndarray) -> Image.Image:
    rgba = np.concatenate([rgb * 255.0, alpha[..., None] * 255.0], axis=-1)
    return Image.fromarray(np.clip(np.rint(rgba), 0, 255).astype(np.uint8), "RGBA")


def make_mask(rgba: Image.Image) -> Image.Image:
    """White-RGB twin carrying only the cloud coverage alpha (aerial-perspective haze pass)."""
    arr = np.asarray(rgba)
    out = np.empty_like(arr)
    out[..., 0:3] = 255
    out[..., 3] = arr[..., 3]
    return Image.fromarray(out, "RGBA")


def _cumulus_field(seed: int = 3301, n: int = SIZE) -> tuple[np.ndarray, dict[str, np.ndarray]]:
    """Shared multi-scale broken-cloud field + its component fields.

    The large coverage bank dominates the overall placement, while blurred billows at four
    scales (5x4 down to 46x34 cells), warped fine fBM and a broad lenticular wave field add
    the puffy detail that makes clouds read as real volumes at Minecraft scale. Every
    cellular source is widely Gaussian-blurred and warped, so no hard cell edges remain.
    """
    rng = np.random.default_rng(seed)
    cover = band_noise(n, 0.55, 2.0, 1.32, rng, stretch_x=1.9, stretch_y=0.80)
    cover = norm01(warp(cover, rng, 34.0, 0.5, 2.0))
    b1 = soft_billows(n, rng, 5, 4, 7.5, 24.0, 8.0)
    b2 = soft_billows(n, rng, 11, 8, 4.0, 16.0, 6.0)
    b3 = soft_billows(n, rng, 23, 17, 2.1, 10.0, 4.0)
    b4 = soft_billows(n, rng, 46, 34, 1.2, 5.0, 2.5)
    f1 = norm01(warp(band_noise(n, 4.0, 16.0, 1.6, rng, stretch_x=1.45, stretch_y=0.9),
                     rng, 12.0, 1.5, 6.0))
    f2 = norm01(warp(band_noise(n, 14.0, 40.0, 1.5, rng, stretch_x=1.3, stretch_y=0.95),
                     rng, 7.0, 3.0, 10.0))
    f3 = norm01(band_noise(n, 40.0, 90.0, 1.4, rng, stretch_x=1.2, stretch_y=0.95))
    waves = norm01(warp(band_noise(n, 1.4, 5.0, 1.5, rng, stretch_x=2.2, stretch_y=0.72),
                        rng, 18.0, 0.8, 2.4))
    field = norm01(0.40 * cover + 0.18 * b1 + 0.14 * b2 + 0.12 * b3 + 0.04 * b4
                   + 0.075 * f1 + 0.025 * f2 + 0.005 * f3 + 0.035 * waves)
    field = periodic_blur(field, 1.4)
    return field, dict(cover=cover, b1=b1, b2=b2, b3=b3, b4=b4, f1=f1, f2=f2, f3=f3,
                       waves=waves)


def _cumulus_tex(field: np.ndarray, features: dict[str, np.ndarray],
                 rng: np.random.Generator, lo: float, hi: float, edge_soft: float,
                 shade: dict, gate_cover: bool = False,
                 alpha_erosion: float = 0.0) -> Image.Image:
    comb = (field
            + (features["f1"] - 0.5) * alpha_erosion
            + (features["b3"] - 0.5) * alpha_erosion * 0.5)
    raw = smoothstep(lo, hi, comb)
    if gate_cover:
        # Keep only clouds sitting inside significant large-scale coverage banks: removes
        # isolated fair-weather specks while preserving the dense cores of the stratus banks.
        raw = raw * smoothstep(0.42, 0.72, features["cover"])
    alpha = np.clip((periodic_blur(raw, edge_soft) - 0.004) / 0.996, 0.0, 1.0)
    density = np.clip(smoothstep(lo, hi + 0.30, field), 0.0, 1.0)
    puff = norm01(0.28 * features["b1"] + 0.26 * features["b2"] + 0.24 * features["b3"]
                  + 0.12 * features["b4"] + 0.10 * features["f1"])
    shade_density = np.clip(0.58 * density
                            + 0.42 * (puff * smoothstep(lo - 0.05, hi + 0.14, field)),
                            0.0, 1.0)
    rgb = shaded_rgb(shade_density, alpha, rng, shade)
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.3), 0.0, 1.0)
    return make_rgba(alpha, rgb)


def stratocumulus(n: int = SIZE) -> Image.Image:
    """Broken light-snow stratocumulus: multi-scale puffy bank with open blue lanes (~49%)."""
    field, features = _cumulus_field(3301, n)
    return _cumulus_tex(
        field, features, np.random.default_rng(6002), 0.505, 0.645, 2.6,
        dict(base=0.93, thick_dark=0.21, relief=0.36, r1=10.0, r2=4.6, r3=2.0,
             s1=46.0, s2=85.0, s3=130.0, edge_lift=0.075, min_bright=0.40,
             broad_amp=0.035, fine_amp=0.030, grain_amp=0.012),
        alpha_erosion=0.05)


def clear_sky_clouds(n: int = SIZE) -> Image.Image:
    """Fair-weather clouds: coherent high-density cores of the SAME stratocumulus field.

    Uses the identical seed-3301 field with a higher threshold (~23% coverage) AND a
    large-scale coverage gate, so clear weather shows fewer, coherent puffy cumulus banks
    sitting on the exact same cloud positions that grow during clear -> snow transitions.
    """
    field, features = _cumulus_field(3301, n)
    return _cumulus_tex(
        field, features, np.random.default_rng(6001), 0.64, 0.79, 2.6,
        dict(base=0.95, thick_dark=0.18, relief=0.36, r1=11.0, r2=4.8, r3=2.0,
             s1=48.0, s2=90.0, s3=135.0, edge_lift=0.080, min_bright=0.43,
             broad_amp=0.030, fine_amp=0.028, grain_amp=0.010),
        gate_cover=True, alpha_erosion=0.045)


def _overcast_tex(seed: int, alpha_level: float, cfg: dict, wave_weight: float,
                  billow_weight: float, stretch: float, extra_blur: float,
                  n: int = SIZE) -> Image.Image:
    """Layered overcast deck: wind-stretched wave rolls + multi-scale soft billows."""
    rng = np.random.default_rng(seed)
    waves = norm01(warp(band_noise(n, 1.0, 4.5, 1.5, rng, stretch_x=2.0, stretch_y=0.78),
                        rng, 24.0, 0.7, 2.2))
    b1 = soft_billows(n, rng, 5, 4, 8.0, 20.0, 6.0)
    b2 = soft_billows(n, rng, 11, 8, 4.2, 14.0, 5.0)
    b3 = soft_billows(n, rng, 23, 17, 2.1, 8.0, 3.5)
    b4 = soft_billows(n, rng, 45, 33, 1.2, 4.0, 2.0)
    turbulence = norm01(warp(
        band_noise(n, 3.0, 12.0, 1.55, rng, stretch_x=stretch, stretch_y=0.88),
        rng, 14.0, 1.0, 4.0))
    fine = norm01(warp(
        band_noise(n, 12.0, 35.0, 1.5, rng, stretch_x=stretch, stretch_y=0.92),
        rng, 7.0, 3.0, 10.0))
    grain = norm01(band_noise(n, 30.0, 80.0, 1.35, rng, stretch_x=1.2))
    field = norm01(wave_weight * waves + billow_weight * b1 + 0.15 * b2 + 0.11 * b3
                   + 0.04 * b4 + 0.15 * turbulence + 0.055 * fine + 0.008 * grain)
    field = periodic_blur(field, extra_blur)
    alpha = alpha_level + (1.0 - alpha_level) * smoothstep(0.0, 0.45, field)
    alpha = periodic_blur(np.clip(alpha, 0.0, 1.0), 1.8)
    puff = norm01(0.28 * b1 + 0.28 * b2 + 0.26 * b3 + 0.12 * b4 + 0.06 * fine)
    density = norm01(0.48 * field + 0.52 * (puff * smoothstep(0.02, 0.50, field)))
    rgb = shaded_rgb(density, alpha, np.random.default_rng(seed + 77), cfg)
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.5), 0.0, 1.0)
    return make_rgba(alpha, rgb)


def altostratus(n: int = SIZE) -> Image.Image:
    """Layered altocumulus/altostratus veil with wind-stretched wave rolls and soft detail."""
    return _overcast_tex(
        3312, 0.885,
        dict(base=0.915, thick_dark=0.20, relief=0.32, r1=13.0, r2=5.5, r3=2.3,
             s1=42.0, s2=75.0, s3=120.0, edge_lift=0.02, min_bright=0.52,
             broad_amp=0.045, fine_amp=0.028, grain_amp=0.012, broad_stretch=1.6),
        wave_weight=0.36, billow_weight=0.24, stretch=1.5, extra_blur=1.0, n=n)


def nimbostratus(n: int = SIZE) -> Image.Image:
    """Thick textured nimbostratus deck: dark lumpy billows, cool shadows, bright ridges."""
    return _overcast_tex(
        3313, 0.945,
        dict(base=0.78, thick_dark=0.24, relief=0.36, r1=12.0, r2=5.0, r3=2.1,
             s1=44.0, s2=80.0, s3=125.0, edge_lift=0.0, min_bright=0.35,
             broad_amp=0.050, fine_amp=0.032, grain_amp=0.012, broad_stretch=1.55),
        wave_weight=0.24, billow_weight=0.32, stretch=1.55, extra_blur=1.0, n=n)


def blizzard_deck(n: int = SIZE) -> Image.Image:
    """Storm nimbostratus: darker wind-streaked turbulent cloud base."""
    return _overcast_tex(
        3314, 1.0,
        dict(base=0.58, thick_dark=0.26, relief=0.40, r1=12.0, r2=5.0, r3=2.1,
             s1=42.0, s2=76.0, s3=120.0, edge_lift=0.0, min_bright=0.20,
             broad_amp=0.050, fine_amp=0.032, grain_amp=0.012, broad_stretch=1.8),
        wave_weight=0.42, billow_weight=0.20, stretch=1.8, extra_blur=1.2, n=n)


def scud(n: int = SIZE) -> Image.Image:
    """Stratus fractus / pannus: sparse soft wind-stretched low shreds with ragged edges."""
    field, features = _cumulus_field(3321, n)
    return _cumulus_tex(
        field, features, np.random.default_rng(6006), 0.695, 0.825, 2.8,
        dict(base=0.77, thick_dark=0.14, relief=0.26, r1=11.0, r2=5.0, r3=2.0,
             s1=55.0, s2=95.0, s3=135.0, edge_lift=0.055, min_bright=0.47,
             broad_amp=0.040, fine_amp=0.030, grain_amp=0.012),
        alpha_erosion=0.07)


CLOUDS = {
    "clouds_stratus.png": stratocumulus,
    "clouds_clear.png": clear_sky_clouds,
    "clouds_medium.png": altostratus,
    "clouds_heavy.png": nimbostratus,
    "clouds_blizzard.png": blizzard_deck,
    "clouds_scud.png": scud,
}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--preview", default="", help="optional directory for preview PNGs")
    args = parser.parse_args()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    preview_dir = Path(args.preview) if args.preview else None
    if preview_dir:
        preview_dir.mkdir(parents=True, exist_ok=True)
    for filename, builder in CLOUDS.items():
        image = builder()
        out_path = OUT_DIR / filename
        image.save(out_path, optimize=True)
        mask_path = OUT_DIR / filename.replace(".png", "_mask.png")
        make_mask(image).save(mask_path, optimize=True)
        alpha = np.asarray(image)[:, :, 3].astype(np.float32) / 255.0
        rgb = np.asarray(image)[:, :, :3].astype(np.float32) / 255.0
        vis = alpha > 0.05
        print(f"wrote {out_path.relative_to(ROOT)} ({image.size[0]}x{image.size[1]}, "
              f"{out_path.stat().st_size} B, alpha>0.1={float((alpha > 0.1).mean()):.2f}, "
              f"mean={alpha.mean():.2f}, rgbVis={rgb[vis].mean():.3f}, "
              f"mask={mask_path.stat().st_size} B)")
        if preview_dir is not None:
            bg = Image.new("RGBA", image.size, (80, 120, 180, 255))
            composite = Image.alpha_composite(bg, image).resize((512, 512), Image.LANCZOS)
            composite.convert("RGB").save(preview_dir / f"preview_{filename}")


if __name__ == "__main__":
    main()
