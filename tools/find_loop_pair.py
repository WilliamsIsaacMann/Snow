#!/usr/bin/env python3
"""Exhaustive start/end frame search, exactly as the user specified.

For every pair (start, end), start != end:
  compare each pixel of the start frame with the pixel at the same place in
  the end frame; count matching and not-matching pixels; a pair is recorded
  when notMatching / matching < 1%.

The full check is ~276k pairs x 410k pixels for a minute of footage, so a
sampled-pixel prefilter rejects hopeless pairs first (a pair matching at 1%
overall must match on almost all sampled pixels too); every survivor is then
verified exactly on the complete frame.

Usage:
    python3 tools/find_loop_pair.py <frames dir> [--tolerance 1.0]
"""
import argparse
import glob
import os

import numpy as np
from PIL import Image

SAMPLES = 2000
SAMPLE_SEED = 1234


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frames_dir")
    parser.add_argument("--tolerance", type=float, default=1.0,
                        help="maximum notMatching/matching percentage")
    parser.add_argument("--prefilter", type=float, default=95.0,
                        help="minimum sampled-pixel match percentage to verify exactly")
    args = parser.parse_args()

    files = sorted(glob.glob(os.path.join(args.frames_dir, "*.jpg")))
    if not files:
        raise SystemExit(f"no frames in {args.frames_dir}")
    n = len(files)
    print(f"{n} frames")

    first = np.asarray(Image.open(files[0]).convert("RGB"))
    height, width = first.shape[:2]
    rng = np.random.RandomState(SAMPLE_SEED)
    ys = rng.randint(0, height, SAMPLES)
    xs = rng.randint(0, width, SAMPLES)

    sampled = np.empty((n, SAMPLES, 3), dtype=np.uint8)
    for k, f in enumerate(files):
        image = np.asarray(Image.open(f).convert("RGB"))
        sampled[k] = image[ys, xs]
    print(f"sampled {SAMPLES} pixel positions per frame ({width}x{height})")

    candidates = []
    for i in range(n):
        equal = (sampled[i + 1:] == sampled[i]).all(axis=2).mean(axis=1) * 100.0
        for offset in np.nonzero(equal >= args.prefilter)[0]:
            candidates.append((i, i + 1 + int(offset), float(equal[offset])))
    print(f"{len(candidates)} candidate pairs after the sampled-pixel prefilter")

    recorded = []
    best = None
    for (i, j, _) in candidates:
        a = np.asarray(Image.open(files[i]).convert("RGB"))
        b = np.asarray(Image.open(files[j]).convert("RGB"))
        matching_pixels = (a == b).all(axis=2)
        matching = int(matching_pixels.sum())
        not_matching = matching_pixels.size - matching
        if matching == 0:
            continue
        ratio = 100.0 * not_matching / matching
        if best is None or ratio < best[0]:
            best = (ratio, i + 1, j + 1)
        if ratio < args.tolerance:
            recorded.append((ratio, i + 1, j + 1))

    if best is not None:
        print("closest verified pair: frames %d..%d, notMatching/matching = %.2f%%"
              % (best[1], best[2], best[0]))
    print(f"recorded pairs below {args.tolerance}%: {len(recorded)}")
    for (ratio, i, j) in sorted(recorded)[:20]:
        print("  %.3f%%  frames %d..%d (loop %d)" % (ratio, i, j, j - i))


if __name__ == "__main__":
    main()
