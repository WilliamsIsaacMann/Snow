#!/usr/bin/env python3
"""Turn a recorded real-world loop into the Snow menu background.

Extracts JPEG frames from a video and writes the matching menu.json manifest
into the mod variant's resources. Requires ffmpeg and ffprobe on PATH.

Usage:
    python3 tools/extract_menu_frames.py winter.mp4 --fps 12 --width 1280

Recording guidance for a seamless loop:
- 10-25 seconds, static or very slowly moving camera.
- No text, UI, people or camera shake.
- The last moment should flow back into the first one.
"""
import argparse
import glob
import json
import os
import subprocess
import sys


def run(cmd):
    result = subprocess.run(cmd, capture_output=True, text=True)
    if result.returncode != 0:
        sys.stderr.write(result.stderr)
        raise SystemExit(f"command failed: {' '.join(cmd)}")
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video")
    parser.add_argument("--fps", type=int, default=12)
    parser.add_argument("--width", type=int, default=1280)
    parser.add_argument("--quality", type=int, default=4,
                        help="ffmpeg -q:v value, 2 (best) .. 31 (worst)")
    parser.add_argument("--variant", default="1.20.1-forge")
    args = parser.parse_args()

    if not os.path.isfile(args.video):
        raise SystemExit(f"no such video: {args.video}")

    probe = run([
        "ffprobe", "-v", "error", "-select_streams", "v:0",
        "-show_entries", "stream=width,height", "-of", "json", args.video,
    ])
    stream = json.loads(probe)["streams"][0]
    source_width = int(stream["width"])
    source_height = int(stream["height"])

    height = int(round(args.width * source_height / source_width))
    height -= height % 2  # yuvj420p needs even dimensions for the JPEG encoder

    resources = os.path.join(args.variant, "src", "main", "resources")
    out_dir = os.path.join(resources, "assets", "snow", "textures", "gui", "menu")
    os.makedirs(out_dir, exist_ok=True)
    for old in glob.glob(os.path.join(out_dir, "frame_*.jpg")):
        os.remove(old)

    run([
        "ffmpeg", "-y", "-i", args.video,
        "-vf", f"fps={args.fps},scale={args.width}:{height}",
        "-q:v", str(args.quality),
        "-start_number", "0",
        os.path.join(out_dir, "frame_%04d.jpg"),
    ])

    frame_count = len(glob.glob(os.path.join(out_dir, "frame_*.jpg")))
    manifest = {
        "fps": args.fps,
        "frameCount": frame_count,
        "width": args.width,
        "height": height,
        "prefix": "textures/gui/menu/frame_",
        "digits": 4,
        "extension": ".jpg",
    }
    manifest_path = os.path.join(resources, "assets", "snow", "menu.json")
    with open(manifest_path, "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, indent=2)
        handle.write("\n")

    total_bytes = sum(os.path.getsize(p) for p in glob.glob(os.path.join(out_dir, "frame_*.jpg")))
    print(f"{frame_count} frames at {args.width}x{height}, {args.fps} fps, "
          f"{total_bytes / 1_000_000:.1f} MB of JPEG")
    print(f"manifest: {manifest_path}")


if __name__ == "__main__":
    main()
