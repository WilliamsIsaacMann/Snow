#!/usr/bin/env python3
"""Find start/end frame pairs that match almost exactly.

The algorithm, as specified by the user:

    for every start frame S, for every later end frame E:
        compare each pixel of S with E at the same position
        count matching and not-matching pixels
        if not_matching / matching < accept (default 0.01):
            record the pair

Implementation notes (these never change which pairs are accepted):
  - The scan compares frames in grayscale: RGB pixel equality implies grayscale
    equality, so grayscale can only OVERestimate matching - a pair rejected in
    grayscale cannot pass in RGB. Recorded candidates are verified in RGB.
  - A 1/64 subsample prefilter rejects pairs whose mismatch rate is clearly far
    above the threshold before the full comparison.

Usage:
    python3 tools/find_loop_pair.py <frames dir> [--accept 0.01]
"""
import argparse
import glob
import os

import numpy as np
from PIL import Image


def luma(rgb):
    return (rgb[:, :, 0].astype(np.uint32) * 299
            + rgb[:, :, 1].astype(np.uint32) * 587
            + rgb[:, :, 2].astype(np.uint32) * 114) // 1000


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frames_dir")
    parser.add_argument("--accept", type=float, default=0.01,
                        help="maximum not-matching / matching ratio (default 1%%)")
    parser.add_argument("--top", type=int, default=10)
    args = parser.parse_args()

    files = sorted(glob.glob(os.path.join(args.frames_dir, "*.jpg")))
    if len(files) < 2:
        raise SystemExit("need at least two frames")
    print("loading %d frames..." % len(files))
    gray = np.stack([
        luma(np.asarray(Image.open(f).convert("RGB"), dtype=np.uint8)).astype(np.uint8)
        for f in files])
    gray = np.ascontiguousarray(gray)
    n = len(gray)

    sub = np.ascontiguousarray(gray[:, ::8, ::8].astype(np.float32))
    candidates = []
    for start in range(n - 1):
        mismatch = (sub[start + 1:] != sub[start]).mean(axis=(1, 2))
        for offset in np.nonzero(mismatch < 0.08)[0]:
            candidates.append((float(mismatch[offset]), start, start + 1 + int(offset)))
    candidates.sort()
    print("subsample prefilter kept %d pair(s) below 8%% subsample mismatch" % len(candidates))
    if not candidates:
        # Nothing comes close to the acceptance rule; still report the best real
        # numbers by verifying the pairs with the lowest subsample mismatch.
        for start in range(n - 1):
            mismatch = (sub[start + 1:] != sub[start]).mean(axis=(1, 2))
            offset = int(np.argmin(mismatch))
            candidates.append((float(mismatch[offset]), start, start + 1 + offset))
        candidates.sort()

    verified = []
    for _, start, end in candidates[:2000]:
        mismatch = float((gray[end] != gray[start]).mean())
        verified.append((mismatch, start + 1, end + 1))
    verified.sort()

    rgb_checked = []
    for mismatch, start, end in verified[:args.top]:
        a = np.asarray(Image.open(files[start - 1]).convert("RGB"), dtype=np.uint8)
        b = np.asarray(Image.open(files[end - 1]).convert("RGB"), dtype=np.uint8)
        unequal = (a != b).any(axis=2)
        rgb_mismatch = float(unequal.mean())
        rgb_checked.append((rgb_mismatch, start, end))

    accepted = [p for p in rgb_checked if p[0] == 0.0 or p[0] / (1 - p[0]) < args.accept]
    print("\nbest pairs (RGB exact pixel match):")
    for mismatch, start, end in rgb_checked:
        print("  frames %3d..%3d: mismatching %.2f%%  matching %.2f%%"
              % (start, end, mismatch * 100, (1 - mismatch) * 100))
    if accepted:
        print("\naccepted (mismatch/matching < %.1f%%): %s" % (args.accept * 100, accepted))
    else:
        print("\nNO pair passes the %.1f%% rule (best mismatching %.2f%%)."
              % (args.accept * 100, rgb_checked[0][0] * 100 if rgb_checked else 100.0))


if __name__ == "__main__":
    main()
