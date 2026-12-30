#!/usr/bin/env python3
"""Generates the realistic Alaska-inspired weather cloud deck textures for Snow worlds.

Six tileable RGBA cloud layers drive the in-game cloud decks (see SnowCloudRenderer):
``clouds_clear.png`` (sparse fair-weather cumulus banks), ``clouds_stratus.png`` (broken
light-snow stratocumulus), ``clouds_medium.png`` (layered altocumulus/altostratus veil),
``clouds_heavy.png`` (thick nimbostratus deck), ``clouds_blizzard.png`` (darker
wind-streaked storm deck) and ``clouds_scud.png`` (low ragged pannus shreds). Each sheet
also gets a white-RGB ``*_mask.png`` twin carrying ONLY the coverage alpha: the renderer uses
that mask for the aerial-perspective haze toward the horizon so distant clouds dissolve into
the exact horizon/fog color without a cloud-free band.

Morphology (round 25 - after round-24 clouds read as small, repetitive/patterny and not 3D):

* Large coherent cloud masses only: the fine 23x17 / 46x34 cellular pebbles and 30..80
  frequency grain from round 24 are GONE. Cloud structure comes from broad wind-stretched
  coverage banks (FFT fBM, 0.35..1.7 frequencies), warped rounded billows at three LARGE
  scales (3x2, 6x4, 10x7 cells, each widely Gaussian-blurred and heavily domain-warped) and
  broad lenticular wave fields. Every feature reads as a huge soft cumulus mound or a broad
  rolling stratocumulus undulation, never a small repeated bump or grid.
* Fair-weather / stratocumulus: ONE shared large-mass field (seed 3401), stretched along the
  wind. ``clouds_clear.png`` is the dense high-threshold core (~23% coverage, big isolated
  cumulus banks) and ``clouds_stratus.png`` the same field opened up (~50% coverage, giant
  broken banks) so clear <-> snow transitions grow/shrink the same cloud positions.
* Layered altocumulus / altostratus, nimbostratus and storm blizzard: full decks built from
  broad rolling waves and huge billows with VARIABLE alpha (thin translucent valleys ~0.46
  through dense cores ~0.98) instead of near-opaque near-constant alpha. The in-game 3D
  volume shader's outer-slice thresholds carve this variable density into rounded billowing
  volumes with visible depth.
* Baked multi-scale photographic lighting: three blurred-density height levels (large,
  medium, small) with a dominant large-scale Lambert light from the upper-left, thick-core
  darkening, broad brightness drift, thin-edge rim lift and cool blue-grey shadows - strong
  directional white tops vs shaded blue-grey bases so each large mass clearly reads as a
  three-dimensional cloud even before the volumetric shader adds depth.
* Scud: sparse large wind-stretched low shreds from the same large-mass vocabulary.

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
    """Soft rounded puffs: wide-blurred, heavily warped large billows (no cells/grid remain)."""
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
    """Baked large-scale cloud lighting: dominant big-mass Lambert relief + cool shadows.

    Round 25 uses three widely blurred density height levels (large cloud body, medium
    billow, subtle lip) weighted toward the large scale so a whole cumulus mound has a
    bright sunlit side and a shaded blue-grey underside instead of fine pebble texture.
    """
    n = density.shape[0]
    h_big = periodic_blur(density, cfg.get("r_big", 20.0))
    h_mid = periodic_blur(density, cfg.get("r_mid", 7.2))
    h_small = periodic_blur(density, cfg.get("r_small", 3.2))
    l_big = _lambert(h_big, cfg.get("s_big", 56.0))
    l_mid = _lambert(h_mid, cfg.get("s_mid", 94.0))
    l_small = _lambert(h_small, cfg.get("s_small", 130.0))
    lambert = 0.58 * l_big + 0.30 * l_mid + 0.12 * l_small
    thickness = smoothstep(0.12, 0.95, density)
    broad = norm01(band_noise(n, 0.7, 2.8, 1.3, rng, stretch_x=1.5))
    lip = norm01(band_noise(n, 2.2, 7.0, 1.45, rng, stretch_x=1.35))
    brightness = (
        cfg["base"]
        - cfg.get("thick_dark", 0.15) * thickness
        + cfg.get("relief", 0.52) * (lambert - 0.58)
        + cfg.get("broad_amp", 0.03) * (broad - 0.5) * 2.0
        + cfg.get("fine_amp", 0.018) * (lip - 0.5) * 2.0
    )
    edge = 1.0 - smoothstep(0.18, 0.86, mask)
    brightness += cfg.get("edge_lift", 0.09) * edge * (0.35 + 0.65 * lambert)
    brightness = np.clip(brightness, cfg.get("min_bright", 0.34), 0.993)
    cool = np.clip((0.86 - brightness) / 0.26, 0.0, 1.0)
    red = brightness * (0.990 - 0.105 * cool)
    green = brightness * (0.994 - 0.050 * cool)
    blue = brightness * (1.000 + 0.012 * cool)
    return np.clip(np.stack([red, green, blue], axis=-1), 0.0, 1.0)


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


def _cumulus_field(seed: int = 3401, stretch: float = 1.5,
                   n: int = SIZE) -> tuple[np.ndarray, dict[str, np.ndarray]]:
    """Shared large-mass broken-cloud field (no small cells).

    Huge wind-stretched coverage banks, three big warped billow scales (3x2, 6x4, 10x7
    cells) and broad wave rolls make giant cumulus banks; only low-frequency fBM adds
    irregularity, so no repetitive small puffs or fine grain exist.
    """
    rng = np.random.default_rng(seed)
    cover = norm01(warp(band_noise(n, 0.35, 1.7, 1.35, rng, stretch_x=stretch,
                                   stretch_y=0.80), rng, 55.0, 0.35, 1.6))
    b1 = soft_billows(n, rng, 3, 2, 18.0, 42.0, 14.0)
    b2 = soft_billows(n, rng, 6, 4, 9.0, 26.0, 9.0)
    b3 = soft_billows(n, rng, 10, 7, 5.2, 16.0, 5.0)
    f1 = norm01(warp(band_noise(n, 2.0, 8.0, 1.6, rng, stretch_x=stretch * 1.1,
                                stretch_y=0.90), rng, 24.0, 1.0, 4.0))
    f2 = norm01(warp(band_noise(n, 7.0, 18.0, 1.55, rng, stretch_x=stretch,
                                stretch_y=0.95), rng, 12.0, 2.0, 7.0))
    waves = norm01(warp(band_noise(n, 0.8, 3.2, 1.45, rng, stretch_x=stretch * 1.4,
                                   stretch_y=0.76), rng, 28.0, 0.5, 2.0))
    field = norm01(0.30 * cover + 0.21 * b1 + 0.185 * b2 + 0.085 * b3
                   + 0.105 * f1 + 0.030 * f2 + 0.065 * waves)
    field = periodic_blur(field, 2.2)
    return field, dict(cover=cover, b1=b1, b2=b2, b3=b3, f1=f1, f2=f2, waves=waves)


def _cumulus_tex(field: np.ndarray, features: dict[str, np.ndarray],
                 rng: np.random.Generator, lo: float, hi: float, edge_soft: float,
                 shade: dict, gate_cover: bool = False, erosion: float = 0.03) -> Image.Image:
    comb = (field
            + (features["f1"] - 0.5) * erosion
            + (features["f2"] - 0.5) * erosion * 0.35)
    raw = smoothstep(lo, hi, comb)
    if gate_cover:
        # Keep only clouds sitting inside significant large-scale coverage banks: removes
        # isolated fair-weather specks while preserving dense cores of the stratus banks.
        raw = raw * smoothstep(0.42, 0.78, features["cover"])
    alpha = np.clip((periodic_blur(raw, edge_soft) - 0.004) / 0.996, 0.0, 1.0)
    density = np.clip(smoothstep(lo, hi + 0.26, field), 0.0, 1.0)
    rgb = shaded_rgb(density, alpha, rng, shade)
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.2), 0.0, 1.0)
    return make_rgba(alpha, rgb)


def _overcast_field(seed: int, stretch: float = 1.7,
                    n: int = SIZE) -> tuple[np.ndarray, dict[str, np.ndarray]]:
    """Broad rolling overcast deck field: large waves + huge warped billows, no pebbles."""
    rng = np.random.default_rng(seed)
    waves = norm01(warp(band_noise(n, 0.55, 2.6, 1.5, rng, stretch_x=stretch * 1.35,
                                   stretch_y=0.74), rng, 36.0, 0.45, 2.0))
    cover = norm01(warp(band_noise(n, 0.35, 1.6, 1.35, rng, stretch_x=stretch,
                                   stretch_y=0.82), rng, 50.0, 0.35, 1.8))
    b1 = soft_billows(n, rng, 3, 2, 20.0, 48.0, 16.0)
    b2 = soft_billows(n, rng, 6, 4, 10.0, 30.0, 10.0)
    b3 = soft_billows(n, rng, 10, 7, 5.6, 20.0, 6.0)
    turb = norm01(warp(band_noise(n, 1.8, 6.5, 1.55, rng, stretch_x=stretch,
                                  stretch_y=0.90), rng, 26.0, 1.0, 4.0))
    detail = norm01(warp(band_noise(n, 5.5, 14.0, 1.5, rng, stretch_x=stretch * 0.9,
                                    stretch_y=0.95), rng, 14.0, 2.0, 7.0))
    field = norm01(0.29 * waves + 0.21 * cover + 0.21 * b1 + 0.14 * b2 + 0.075 * b3
                   + 0.06 * turb + 0.015 * detail)
    field = periodic_blur(field, 2.6)
    return field, dict(waves=waves, cover=cover, b1=b1, b2=b2, b3=b3, turb=turb,
                       detail=detail)


def _overcast_tex(seed: int, lo_alpha: float, hi_alpha: float, cfg: dict,
                  stretch: float = 1.7, n: int = SIZE) -> Image.Image:
    """Layered overcast deck with variable alpha so 3D volume edges carve rounded billows."""
    field, features = _overcast_field(seed, stretch, n)
    alpha = lo_alpha + (hi_alpha - lo_alpha) * smoothstep(0.16, 0.84, field)
    alpha = periodic_blur(np.clip(alpha, 0.0, 1.0), 2.4)
    density = norm01(0.55 * field + 0.25 * features["b1"] + 0.20 * features["b2"])
    density = smoothstep(0.05, 0.95, density)
    rgb = shaded_rgb(density, alpha, np.random.default_rng(seed + 77), cfg)
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.4), 0.0, 1.0)
    return make_rgba(alpha, rgb)


def stratocumulus(n: int = SIZE) -> Image.Image:
    """Broken light-snow stratocumulus: giant smooth puffy banks with open blue lanes."""
    field, features = _cumulus_field(3401, 1.5, n)
    return _cumulus_tex(
        field, features, np.random.default_rng(6102), 0.555, 0.652, 3.6,
        dict(base=0.935, thick_dark=0.13, relief=0.50, r_big=20.0, r_mid=7.2, r_small=3.2,
             s_big=56.0, s_mid=94.0, s_small=130.0, edge_lift=0.09, min_bright=0.42,
             broad_amp=0.030, fine_amp=0.020),
        erosion=0.026)


def clear_sky_clouds(n: int = SIZE) -> Image.Image:
    """Fair-weather clouds: giant isolated cumulus banks, dense cores of the SAME field."""
    field, features = _cumulus_field(3401, 1.5, n)
    return _cumulus_tex(
        field, features, np.random.default_rng(6101), 0.678, 0.775, 3.6,
        dict(base=0.955, thick_dark=0.12, relief=0.52, r_big=20.0, r_mid=7.2, r_small=3.2,
             s_big=58.0, s_mid=96.0, s_small=132.0, edge_lift=0.10, min_bright=0.44,
             broad_amp=0.028, fine_amp=0.018),
        gate_cover=True, erosion=0.022)


def altostratus(n: int = SIZE) -> Image.Image:
    """Layered altocumulus/altostratus veil with broad waves and large soft billows."""
    return _overcast_tex(
        3412, 0.46, 0.97,
        dict(base=0.92, thick_dark=0.14, relief=0.50, r_big=24.0, r_mid=8.0, r_small=3.4,
             s_big=48.0, s_mid=82.0, s_small=120.0, edge_lift=0.03, min_bright=0.46,
             broad_amp=0.038, fine_amp=0.020),
        stretch=1.60)


def nimbostratus(n: int = SIZE) -> Image.Image:
    """Thick nimbostratus deck: dark large rolling billows, cool shadows, bright ridges."""
    return _overcast_tex(
        3413, 0.52, 0.985,
        dict(base=0.79, thick_dark=0.17, relief=0.56, r_big=24.0, r_mid=8.0, r_small=3.4,
             s_big=48.0, s_mid=82.0, s_small=120.0, edge_lift=0.0, min_bright=0.30,
             broad_amp=0.042, fine_amp=0.022),
        stretch=1.65)


def blizzard_deck(n: int = SIZE) -> Image.Image:
    """Storm nimbostratus: darker wind-streaked turbulent cloud mass."""
    return _overcast_tex(
        3414, 0.58, 0.995,
        dict(base=0.61, thick_dark=0.20, relief=0.60, r_big=22.0, r_mid=7.5, r_small=3.2,
             s_big=46.0, s_mid=78.0, s_small=114.0, edge_lift=0.0, min_bright=0.17,
             broad_amp=0.045, fine_amp=0.020),
        stretch=1.95)


def scud(n: int = SIZE) -> Image.Image:
    """Stratus fractus / pannus: sparse large wind-stretched low shreds with soft edges."""
    field, features = _cumulus_field(3421, 2.2, n)
    return _cumulus_tex(
        field, features, np.random.default_rng(6106), 0.655, 0.760, 4.0,
        dict(base=0.77, thick_dark=0.10, relief=0.44, r_big=18.0, r_mid=6.5, r_small=3.0,
             s_big=62.0, s_mid=100.0, s_small=138.0, edge_lift=0.07, min_bright=0.43,
             broad_amp=0.035, fine_amp=0.018),
        erosion=0.040)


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
