#!/usr/bin/env python3
"""Generates the realistic weather-specific cloud deck textures for Snow worlds.

Five tileable RGBA cloud layers drive the in-game cloud decks (see SnowCloudRenderer):
``clouds_stratus.png`` (broken light-snow stratocumulus with real clear-sky lanes),
``clouds_medium.png`` (thicker altostratus veil), ``clouds_heavy.png`` (nimbostratus),
``clouds_blizzard.png`` (dark wind-streaked storm nimbostratus) and ``clouds_scud.png``
(ragged stratus fractus / pannus shreds below the deck). Each sheet also gets a white-RGB
``*_mask.png`` twin that carries ONLY the coverage alpha: the renderer draws that mask in the
fog/horizon color over the cloud deck near the horizon (aerial perspective), so distant
clouds dissolve into haze color while still covering the sky instead of vanishing into a
cloud-free band.

Unlike isotropic fractal noise, the sheets are built from real cloud morphology:

* Stratocumulus: periodic Worley cellular billows (rounded clumps with darker lanes) gated by
  a larger-scale coverage field, warped so cells are irregular, with sun-side relief shading
  and grey thick bases.
* Altostratus: smooth wind-drawn (anisotropic) undulating veil with faint fibrous streaks,
  almost no cells.
* Nimbostratus: very smooth, almost featureless dark base with broad rolling undulation only.
* Blizzard nimbostratus: darker, denser, wind-streaked turbulent bands.
* Scud: elongated tattered strips stretched along the wind axis.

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
    # stretch_x > 1 elongates features along the X (wind) axis: the band-pass acts on a
    # frequency scaled by stretch, so low frequencies survive along the stretched axis.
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
    """Periodic jittered-grid cellular noise: returns (f1_normalized, bump).

    ``f1_normalized`` is 0 at cell feature points and rises to ~1 on cell borders;
    ``bump`` is 1 at the rounded cell centers and 0 at the darker lanes between cells.
    Cells are ``cells_x`` across and ``cells_y`` down, so cells_y < cells_x stretches the
    clumps along the wind (texture U) axis.
    """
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


def cell_field(n: int, rng: np.random.Generator, cells_x: int, cells_y: int,
               warp_coarse: float = 18.0, warp_fine: float = 4.0) -> np.ndarray:
    """Rounded cellular billows warped so the clumps are irregular, not a neat grid."""
    _, bump = worley_bumps(n, cells_x, cells_y, rng)
    field = bump.astype(np.float64)
    if warp_coarse > 0.0:
        field = warp(field, rng, warp_coarse, 1.0, 3.5)
    if warp_fine > 0.0:
        field = warp(field, rng, warp_fine, 3.0, 12.0)
    return norm01(field)


def shaded_rgb(alpha_density: np.ndarray, cfg: dict, rng: np.random.Generator) -> np.ndarray:
    """Baked underside lighting: bright thin edges, grey thick bases, real relief shading.

    ``alpha_density`` is a 0..1 thickness field. A blurred copy acts as a cloud-top height
    field: its gradient gives a surface normal that is lit from above-left (the sun above the
    deck), so billows facing the light turn bright white while their lee sides and thick
    cloud bases stay blue-grey. ``thick_dark`` dims optically thick bases further and
    ``mottle`` adds slow large-scale brightness drift.
    """
    n = alpha_density.shape[0]
    thickness = smoothstep(0.15, 0.92, alpha_density)
    height = periodic_blur(alpha_density, cfg.get("relief_radius", 9.0))
    gx = (np.roll(height, -1, axis=1) - np.roll(height, 1, axis=1)) * 0.5
    gy = (np.roll(height, -1, axis=0) - np.roll(height, 1, axis=0)) * 0.5
    slope = cfg.get("relief_scale", 120.0)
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
    broad = band_noise(n, 1.0, 5.0, 1.25, rng, stretch_x=cfg.get("broad_stretch", 1.3))
    broad = norm01(broad)
    brightness = (cfg["base"] - cfg.get("thick_dark", 0.18) * thickness
                  + cfg.get("relief", 0.20) * (lambert - 0.62)
                  + cfg.get("mottle", 0.035) * (broad - 0.5) * 2.0)
    # Thin edges catch light: push the outermost fringe toward bright white.
    edge_light = (1.0 - thickness) * cfg.get("edge_lift", 0.04)
    brightness = brightness + edge_light
    brightness = np.clip(brightness, cfg.get("min_bright", 0.42), 0.992)
    rgb = np.stack([brightness * 0.992, brightness * 0.996, brightness * 1.0], axis=-1)
    return np.clip(rgb, 0.0, 1.0)


def make_rgba(alpha: np.ndarray, rgb: np.ndarray) -> Image.Image:
    rgba = np.concatenate([rgb * 255.0, alpha[..., None] * 255.0], axis=-1)
    return Image.fromarray(np.clip(np.rint(rgba), 0, 255).astype(np.uint8), "RGBA")


def _stratus_fields(seed: int = 1911, n: int = SIZE):
    """Shared broken-stratocumulus density field used by both the snowing stratus sheet and
    the sparser clear-weather fair-weather cloud sheet (so clear-sky clouds are literally the
    dense cores of the same cloud banks - no cloud ever teleports or pops between the two
    sheets, only thinner fringes grow/shrink around the same clump positions)."""
    rng = np.random.default_rng(seed)
    # Large-scale cloud banks and open lanes.
    cover = band_noise(n, 1.0, 3.6, 1.25, rng, stretch_x=1.15, stretch_y=0.95)
    cover = warp(cover, rng, 22.0, 1.0, 3.0)
    cover = norm01(cover)
    # Three scales of rounded cellular billows (Perlin-Worley style): big rolls, medium
    # clumps and small puffs, each co-located inside the coverage banks.
    big = cell_field(n, rng, 6, 5, 16.0, 4.0)
    med = cell_field(n, rng, 13, 10, 12.0, 3.0)
    small = cell_field(n, rng, 27, 21, 7.0, 2.0)
    bumps = norm01(0.52 * big + 0.32 * med + 0.16 * small)
    detail = band_noise(n, 18.0, 60.0, 1.5, rng, stretch_x=1.1)
    detail = norm01(detail)
    # Coverage gates the cells so open lanes stay clear and bank cores build up.
    field = (0.42 * cover + 0.46 * bumps * (0.22 + 0.78 * cover)
             + 0.07 * bumps + 0.05 * detail)
    field = warp(field, rng, 4.0, 5.0, 20.0)
    field = norm01(field)
    er = band_noise(n, 22.0, 80.0, 1.4, rng)
    shade_rng = np.random.default_rng(seed + 77)
    return field, er, shade_rng


def stratocumulus(n: int = SIZE) -> Image.Image:
    """Broken stratocumulus (plain snow): cellular clumps in banks with clear-sky lanes."""
    field, er, shade_rng = _stratus_fields(1911, n)
    # Ragged but defined fluffy outline (finer erosion breaks the smooth contour).
    alpha = smoothstep(0.42, 0.53, field + er * 0.028)
    density = np.clip(smoothstep(0.40, 0.86, field) + 0.10 * (alpha - 0.5), 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=0.955, thick_dark=0.20, relief=0.26,
                                   relief_radius=9.0, relief_scale=120.0, mottle=0.04,
                                   edge_lift=0.06, min_bright=0.55), shade_rng)
    return make_rgba(alpha, rgb)


def clear_sky_clouds(n: int = SIZE) -> Image.Image:
    """Clear-weather fair-weather clouds: only the dense cores of the same stratocumulus
    banks, so the clear day/night keeps visibly fewer, well-separated drifting clouds and the
    same clump positions persist when the weather thickens or clears."""
    field, er, shade_rng = _stratus_fields(1911, n)
    alpha = smoothstep(0.565, 0.66, field + er * 0.022)
    density = np.clip(smoothstep(0.56, 0.92, field) + 0.10 * (alpha - 0.5), 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=0.965, thick_dark=0.19, relief=0.24,
                                   relief_radius=9.0, relief_scale=120.0, mottle=0.03,
                                   edge_lift=0.05, min_bright=0.58), shade_rng)
    return make_rgba(alpha, rgb)


def altostratus(n: int = SIZE) -> Image.Image:
    """Altostratus veil: continuous gray sheet with broad soft billows and slow waves."""
    rng = np.random.default_rng(1912)
    waves = band_noise(n, 1.2, 5.0, 1.35, rng, stretch_x=1.45, stretch_y=0.9)
    waves = warp(waves, rng, 34.0, 1.0, 2.6)
    waves = norm01(waves)
    billow = cell_field(n, rng, 8, 6, 20.0, 5.0)
    soft = band_noise(n, 4.0, 14.0, 1.55, rng, stretch_x=1.6, stretch_y=0.95)
    soft = warp(soft, rng, 18.0, 1.0, 4.0)
    soft = norm01(soft)
    field = norm01(0.50 * waves + 0.26 * billow + 0.24 * soft)
    # One continuous veil, only a few slightly thinner translucent windows.
    alpha = 0.90 + 0.10 * smoothstep(0.15, 0.45, field)
    density = np.clip(0.22 + 0.76 * field, 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=0.93, thick_dark=0.22, relief=0.26,
                                   relief_radius=16.0, relief_scale=120.0, mottle=0.05,
                                   broad_stretch=1.5, edge_lift=0.02, min_bright=0.58), rng)
    return make_rgba(alpha, rgb)


def nimbostratus(n: int = SIZE, seed: int = 1913, base: float = 0.83) -> Image.Image:
    """Nimbostratus: thick dark deck with ragged, soft cloud-base billows."""
    rng = np.random.default_rng(seed)
    roll = band_noise(n, 1.0, 3.5, 1.35, rng, stretch_x=1.35, stretch_y=0.95)
    roll = warp(roll, rng, 36.0, 1.0, 2.4)
    roll = norm01(roll)
    billow = cell_field(n, rng, 9, 7, 18.0, 4.5)
    soft = band_noise(n, 3.0, 11.0, 1.45, rng, stretch_x=1.5, stretch_y=0.9)
    soft = warp(soft, rng, 16.0, 1.0, 3.5)
    soft = norm01(soft)
    field = norm01(0.40 * roll + 0.34 * billow + 0.26 * soft)
    alpha = 0.95 + 0.05 * smoothstep(0.12, 0.5, field)
    density = np.clip(0.18 + 0.82 * field, 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=base, thick_dark=0.22, relief=0.34,
                                   relief_radius=12.0, relief_scale=140.0, mottle=0.045,
                                   broad_stretch=1.4, edge_lift=0.0, min_bright=0.42), rng)
    return make_rgba(alpha, rgb)


def blizzard_deck(n: int = SIZE) -> Image.Image:
    """Storm nimbostratus: darker, denser, ragged turbulent cloud bases."""
    rng = np.random.default_rng(1914)
    roll = band_noise(n, 1.0, 3.2, 1.3, rng, stretch_x=1.45, stretch_y=0.9)
    roll = warp(roll, rng, 30.0, 1.0, 2.4)
    roll = norm01(roll)
    turb = band_noise(n, 2.5, 11.0, 1.4, rng, stretch_x=1.9, stretch_y=0.85)
    turb = warp(turb, rng, 18.0, 1.0, 3.6)
    turb = norm01(turb)
    cell = cell_field(n, rng, 11, 7, 16.0, 4.0)
    field = norm01(0.32 * roll + 0.32 * turb + 0.36 * cell)
    alpha = np.ones_like(field)
    density = np.clip(0.15 + 0.85 * field, 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=0.64, thick_dark=0.25, relief=0.42,
                                   relief_radius=10.0, relief_scale=160.0, mottle=0.05,
                                   broad_stretch=1.6, edge_lift=0.0, min_bright=0.24), rng)
    return make_rgba(alpha, rgb)


def scud(n: int = SIZE) -> Image.Image:
    """Stratus fractus / pannus: tattered dark shreds stretched along the wind."""
    rng = np.random.default_rng(1915)
    base = band_noise(n, 2.0, 8.0, 1.45, rng, stretch_x=2.6, stretch_y=0.8)
    base = warp(base, rng, 18.0, 1.0, 3.0)
    base = norm01(base)
    shred = band_noise(n, 7.0, 28.0, 1.4, rng, stretch_x=2.4, stretch_y=0.85)
    shred = warp(shred, rng, 6.0, 2.5, 10.0)
    shred = norm01(shred)
    field = norm01(0.66 * base + 0.34 * shred)
    er = band_noise(n, 16.0, 56.0, 1.5, rng, stretch_x=2.0)
    alpha = smoothstep(0.54, 0.68, field + er * 0.035)
    alpha *= 0.74 + 0.26 * smoothstep(0.5, 0.82, field)
    density = np.clip(field, 0.0, 1.0)
    rgb = shaded_rgb(density, dict(base=0.76, thick_dark=0.14, relief=0.16,
                                   relief_radius=8.0, relief_scale=100.0, mottle=0.045,
                                   broad_stretch=1.8, edge_lift=0.03, min_bright=0.42), rng)
    return make_rgba(alpha, rgb)


def make_mask(rgba: Image.Image) -> Image.Image:
    """White-RGB twin carrying only the cloud coverage alpha (aerial-perspective haze pass)."""
    arr = np.asarray(rgba)
    out = np.empty_like(arr)
    out[..., 0:3] = 255
    out[..., 3] = arr[..., 3]
    return Image.fromarray(out, "RGBA")


CLOUDS = {
    "clouds_stratus.png": stratocumulus,
    "clouds_clear.png": clear_sky_clouds,
    "clouds_medium.png": altostratus,
    "clouds_heavy.png": lambda: nimbostratus(base=0.83),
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
            arr = np.asarray(image).astype(np.float32) / 255.0
            h, w, _ = arr.shape
            ys, xs = np.mgrid[0:512, 0:512].astype(np.float64)

            def layer(tile_frac, rot, drift=0.0):
                wx = xs / 512.0 * tile_frac + drift
                wy = ys / 512.0 * tile_frac + drift * 0.4
                ca, sa = np.cos(rot), np.sin(rot)
                u = wx * ca - wy * sa
                v = wx * sa + wy * ca
                return sample_periodic(arr, u * w, v * h)

            layers = [(-0.32, 0.0, 0.78), (-0.45, 0.86, 0.62), (-0.70, 1.97, 0.50)]
            out = np.zeros((512, 512, 3), np.float32) + np.array([0.03, 0.04, 0.06], np.float32)
            for frac, rot, strength in layers:
                tex = layer(frac, rot)
                a = tex[..., 3] * strength
                tint = np.array([0.30, 0.33, 0.40], np.float32)
                col = tex[..., :3] * tint
                out = out * (1 - a[..., None]) + col * a[..., None]
            Image.fromarray((np.clip(out, 0, 1) ** (1 / 2.2) * 255).astype(np.uint8)).save(
                preview_dir / f"composite_{filename}")


if __name__ == "__main__":
    main()
