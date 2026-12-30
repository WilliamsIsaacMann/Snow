#!/usr/bin/env python3
"""Generates the smooth, realistic weather-specific cloud deck textures for Snow worlds.

Six tileable RGBA cloud layers drive the in-game cloud decks (see SnowCloudRenderer):
``clouds_clear.png`` (sparse fair-weather cloud banks), ``clouds_stratus.png`` (broken
light-snow stratocumulus), ``clouds_medium.png`` (smooth altostratus veil),
``clouds_heavy.png`` (soft dark nimbostratus deck), ``clouds_blizzard.png`` (darker
wind-streaked storm deck) and ``clouds_scud.png`` (low elongated pannus shreds). Each
sheet also gets a white-RGB ``*_mask.png`` twin carrying ONLY the coverage alpha: the
renderer uses that mask for the aerial-perspective haze toward the horizon so distant
clouds dissolve into the exact horizon/fog color without a cloud-free band.

Morphology (rewritten in round 23 after the older cellular Worley clouds read as
blocky and scattered):

* All sheets are built from smooth, periodic, wind-elongated fractal fields that are
  domain-warped into organic cloud banks, combined with heavily Gaussian-blurred
  low-frequency billows (rounded puffs with no hard cellular grid), then thresholded
  with wide smoothstep ramps and a final periodic blur so every outline is soft and
  anti-aliased - no jagged cells, no tiny scattered speckles.
* Stratocumulus / fair-weather clouds: a few large wind-stretched cloud banks with
  broad, gentle billows. The clear sheet is literally the high-density core of the
  SAME field used for the stratus sheet (higher coverage threshold, ~27% coverage vs
  ~60%), so fair-weather clouds are fewer, larger coherent banks and clear<->snow
  transitions grow/shrink the same cloud positions instead of popping clouds.
* Altostratus: a continuous soft grey veil with slow rolling undulation, no cells.
* Nimbostratus / blizzard: smooth dark decks with broad soft billows / wind streaks
  and gentle baked underside shading; no golf-ball cells.
* Scud: soft, low, wind-stretched wisps with feathered translucent edges.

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
    """Low-frequency rounded puffs with all cell borders Gaussian-blurred away."""
    _, bump = worley_bumps(n, cells_x, cells_y, rng)
    bump = periodic_blur(bump, blur_radius)
    if warp_coarse > 0.0:
        bump = warp(bump, rng, warp_coarse, 0.9, 3.0)
    if warp_fine > 0.0:
        bump = warp(bump, rng, warp_fine, 3.0, 10.0)
    return norm01(bump)


def shaded_rgb(alpha_density: np.ndarray, cfg: dict, rng: np.random.Generator) -> np.ndarray:
    """Soft baked underside lighting: white cloud tops, grey thick bases, gentle relief."""
    n = alpha_density.shape[0]
    thickness = smoothstep(0.15, 0.92, alpha_density)
    height = periodic_blur(alpha_density, cfg.get("relief_radius", 16.0))
    gx = (np.roll(height, -1, axis=1) - np.roll(height, 1, axis=1)) * 0.5
    gy = (np.roll(height, -1, axis=0) - np.roll(height, 1, axis=0)) * 0.5
    slope = cfg.get("relief_scale", 100.0)
    nx = -gx * slope
    ny = -gy * slope
    nz = np.ones_like(nx)
    inv = 1.0 / np.sqrt(nx * nx + ny * ny + nz * nz)
    nx *= inv
    ny *= inv
    nz *= inv
    # Light from upper-left and above (image y points down, so light y is negative).
    lx, ly, lz = -0.42, -0.52, 0.74
    lambert = np.clip(nx * lx + ny * ly + nz * lz, 0.0, 1.0)
    broad = band_noise(n, 1.0, 5.0, 1.25, rng, stretch_x=cfg.get("broad_stretch", 1.4))
    broad = norm01(broad)
    brightness = (cfg["base"] - cfg.get("thick_dark", 0.14) * thickness
                  + cfg.get("relief", 0.17) * (lambert - 0.62)
                  + cfg.get("mottle", 0.035) * (broad - 0.5) * 2.0)
    edge_light = (1.0 - thickness) * cfg.get("edge_lift", 0.04)
    brightness = brightness + edge_light
    brightness = np.clip(brightness, cfg.get("min_bright", 0.55), 0.992)
    rgb = np.stack([brightness * 0.992, brightness * 0.996, brightness * 1.0], axis=-1)
    return np.clip(rgb, 0.0, 1.0)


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


def _cumulus_field(seed: int = 2101, n: int = SIZE) -> np.ndarray:
    """Shared smooth broken-cloud field: a few large wind-stretched banks + soft billows.

    The coverage bank field dominates and the finished field is blurred at radius 2.7, so
    cloud masses are large and connected with soft rolling contours - small isolated puffs
    and speckles are smoothed away instead of scattering across the sky.
    """
    rng = np.random.default_rng(seed)
    cover = band_noise(n, 0.6, 1.9, 1.30, rng, stretch_x=1.9, stretch_y=0.82)
    cover = norm01(warp(cover, rng, 24.0, 0.6, 2.0))
    big = soft_billows(n, rng, 4, 3, 16.0, 22.0, 6.0)
    medium = soft_billows(n, rng, 7, 5, 11.0, 14.0, 4.0)
    fine = norm01(warp(band_noise(n, 2.0, 7.0, 1.55, rng, stretch_x=1.3, stretch_y=0.95),
                       rng, 10.0, 1.0, 4.0))
    detail = norm01(band_noise(n, 8.0, 24.0, 1.5, rng, stretch_x=1.2, stretch_y=1.0))
    field = norm01(0.42 * cover + 0.27 * big + 0.11 * medium + 0.15 * fine + 0.05 * detail)
    return periodic_blur(field, 2.7)


def _cumulus_tex(field: np.ndarray, rng: np.random.Generator, lo: float, hi: float,
                 edge_soft: float, shade: dict) -> Image.Image:
    raw = smoothstep(lo, hi, field)
    alpha = np.clip((periodic_blur(raw, edge_soft) - 0.012) / 0.988, 0.0, 1.0)
    density = np.clip(smoothstep(lo, hi + 0.24, field), 0.0, 1.0)
    rgb = shaded_rgb(density, shade, rng)
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.4), 0.0, 1.0)
    return make_rgba(alpha, rgb)


def stratocumulus(n: int = SIZE) -> Image.Image:
    """Broken light-snow stratocumulus: large smooth cloud banks with open sky lanes."""
    field = _cumulus_field(2101, n)
    return _cumulus_tex(field, np.random.default_rng(3002), 0.34, 0.49, 2.2,
                        dict(base=0.93, thick_dark=0.13, relief=0.17, relief_radius=18.0,
                             relief_scale=100.0, mottle=0.04, edge_lift=0.06, min_bright=0.64))


def clear_sky_clouds(n: int = SIZE) -> Image.Image:
    """Fair-weather clouds: high-density cores of the SAME smooth stratocumulus field.

    An extra wide periodic blur (radius 22) dissolves small isolated puffs before the high
    threshold, leaving only large coherent fair-weather banks that still sit on the same
    dense cores of the stratus field (no pop between clear and snow).
    """
    field = norm01(periodic_blur(_cumulus_field(2101, n), 22.0))
    return _cumulus_tex(field, np.random.default_rng(3001), 0.65, 0.75, 2.4,
                        dict(base=0.94, thick_dark=0.10, relief=0.15, relief_radius=20.0,
                             relief_scale=95.0, mottle=0.03, edge_lift=0.06, min_bright=0.68))


def _overcast_field(seed: int, n: int = SIZE, stretch: float = 1.6) -> np.ndarray:
    rng = np.random.default_rng(seed)
    roll = band_noise(n, 0.8, 2.6, 1.45, rng, stretch_x=stretch, stretch_y=0.88)
    roll = norm01(warp(roll, rng, 30.0, 0.8, 2.2))
    billow = soft_billows(n, rng, 4, 3, 20.0, 3.0, 0.0)
    soft = band_noise(n, 2.0, 7.0, 1.55, rng, stretch_x=stretch, stretch_y=0.9)
    soft = norm01(warp(soft, rng, 16.0, 1.0, 3.2))
    field = norm01(0.52 * roll + 0.22 * billow + 0.26 * soft)
    return periodic_blur(field, 1.1)


def _overcast_tex(field: np.ndarray, rng: np.random.Generator, alpha_base: float,
                  shade: dict, density_base: float) -> Image.Image:
    alpha = alpha_base + (1.0 - alpha_base) * smoothstep(0.12, 0.55, field)
    alpha = periodic_blur(np.clip(alpha, 0.0, 1.0), 1.6)
    density = np.clip(density_base + (1.0 - density_base) * smoothstep(0.05, 0.93, field),
                      0.0, 1.0)
    rgb = shaded_rgb(density, shade, rng)
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.6), 0.0, 1.0)
    return make_rgba(alpha, rgb)


def altostratus(n: int = SIZE) -> Image.Image:
    """Altostratus: continuous soft grey veil with slow rolling undulation, no cells."""
    field = _overcast_field(2112, n, 1.6)
    return _overcast_tex(field, np.random.default_rng(3003), 0.90,
                         dict(base=0.92, thick_dark=0.15, relief=0.13, relief_radius=28.0,
                              relief_scale=70.0, mottle=0.045, broad_stretch=1.5,
                              edge_lift=0.02, min_bright=0.70), 0.35)


def nimbostratus(n: int = SIZE) -> Image.Image:
    """Nimbostratus: thick dark deck with smooth broad rolling billows, no hard cells."""
    field = _overcast_field(2113, n, 1.45)
    return _overcast_tex(field, np.random.default_rng(3004), 0.94,
                         dict(base=0.80, thick_dark=0.18, relief=0.19, relief_radius=26.0,
                              relief_scale=90.0, mottle=0.05, broad_stretch=1.4,
                              edge_lift=0.0, min_bright=0.52), 0.20)


def blizzard_deck(n: int = SIZE) -> Image.Image:
    """Storm nimbostratus: darker smooth wind-streaked cloud base."""
    rng = np.random.default_rng(2114)
    roll = norm01(warp(band_noise(n, 0.7, 2.4, 1.35, rng, stretch_x=1.95, stretch_y=0.82),
                       rng, 30.0, 0.7, 2.0))
    streak = norm01(warp(band_noise(n, 1.8, 6.5, 1.5, rng, stretch_x=2.4, stretch_y=0.82),
                         rng, 18.0, 0.9, 3.0))
    soft = norm01(warp(band_noise(n, 2.5, 9.0, 1.55, rng, stretch_x=1.8, stretch_y=0.85),
                       rng, 14.0, 1.0, 2.8))
    field = periodic_blur(norm01(0.42 * roll + 0.34 * streak + 0.24 * soft), 1.2)
    density = np.clip(0.18 + 0.82 * smoothstep(0.03, 0.9, field), 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=0.62, thick_dark=0.22, relief=0.30,
                                   relief_radius=22.0, relief_scale=110.0, mottle=0.045,
                                   broad_stretch=1.6, edge_lift=0.0, min_bright=0.26),
                     np.random.default_rng(3005))
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.6), 0.0, 1.0)
    return make_rgba(np.ones_like(field), rgb)


def scud(n: int = SIZE) -> Image.Image:
    """Stratus fractus / pannus: soft wind-stretched low shreds with feathered edges."""
    rng = np.random.default_rng(2115)
    base = norm01(warp(band_noise(n, 1.0, 4.0, 1.45, rng, stretch_x=3.0, stretch_y=0.78),
                       rng, 20.0, 1.0, 2.6))
    shred = norm01(warp(band_noise(n, 2.5, 9.0, 1.5, rng, stretch_x=2.8, stretch_y=0.8),
                        rng, 9.0, 1.5, 4.5))
    field = periodic_blur(norm01(0.64 * base + 0.36 * shred), 1.2)
    raw = smoothstep(0.50, 0.69, field)
    alpha = periodic_blur(raw, 2.6)
    alpha = np.clip(alpha * (0.72 + 0.28 * smoothstep(0.45, 0.82, field)), 0.0, 1.0)
    density = np.clip(smoothstep(0.38, 0.95, field), 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=0.77, thick_dark=0.10, relief=0.13,
                                   relief_radius=22.0, relief_scale=75.0, mottle=0.04,
                                   broad_stretch=1.8, edge_lift=0.04, min_bright=0.55),
                     np.random.default_rng(3006))
    for channel in range(3):
        rgb[..., channel] = np.clip(periodic_blur(rgb[..., channel], 1.5), 0.0, 1.0)
    return make_rgba(alpha, rgb)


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
