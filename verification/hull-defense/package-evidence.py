#!/usr/bin/env python3
"""Copies a finished run's evidence into verification/hull-defense/evidence/<name>/ at a size fit to commit.

Usage: package-evidence.py tour <run dir> <name>          (capture.sh's output directory)
       package-evidence.py tour-brief <run dir> <name>    (the same, key frames only: a renderer variant)
       package-evidence.py mp <report dir> <name>         (hull-defense-multiplayer-smoke.sh's report directory)
       package-evidence.py perf <out dir> <name>          (hull-defense-server-perf.sh's output directory)

Key frames become JPEG (quality 85, full size), the film is re-encoded to 960x540 H.264 at CRF 30 with ffmpeg, and the
judge's verdict, its JSON and the harness's own log lines (HDTOUR / HDMP, the server's replies) are copied as text.
Nothing else is copied: client logs hold paths and the frames not listed here add little.
"""

import os
import re
import shutil
import subprocess
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))

TOUR_FRAMES = [
    "00-strake-normal", "02-defense-console-pressed", "03-defense-console-face", "04-spread-2", "04-spread-5",
    "05-polarized-idle", "06-impact-2", "07-breach-03", "07-breach-06", "07-breach-09", "08-breach-sealed",
    "09-field-hit", "10-field-collapse-1", "11-field-recovered", "12-defense-console-face-camo", "13-camouflage-a",
    "16-cloak-engaging-3", "17-cloaked-outside", "18-cloaked-aboard", "19-cloaked-outside-again", "20-cloaked-hit",
    "22-decloak-2", "23-visible-again",
]


BRIEF_FRAMES = [
    "00-strake-normal", "05-polarized-idle", "07-breach-06", "08-breach-sealed", "13-camouflage-a",
    "17-cloaked-outside", "18-cloaked-aboard", "19-cloaked-outside-again", "23-visible-again",
]


def jpeg(source, target):
    Image.open(source).convert("RGB").save(target, "JPEG", quality=85, optimize=True)


def film(source, target):
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", source, "-vf", "scale=960:540", "-c:v", "libx264",
                    "-preset", "slow", "-crf", "30", "-pix_fmt", "yuv420p", "-an", target], check=True)


def lines(source, target, pattern):
    with open(source, errors="replace") as handle, open(target, "w") as out:
        for line in handle:
            if re.search(pattern, line):
                out.write(re.sub(r"/home/\S+?/voidcraft-prime/", "", line))


def main():
    kind, source, name = sys.argv[1:4]
    target = os.path.join(HERE, "evidence", name)
    os.makedirs(target, exist_ok=True)
    if kind in ("tour", "tour-brief"):
        for frame in TOUR_FRAMES if kind == "tour" else BRIEF_FRAMES:
            path = os.path.join(source, frame + ".png")
            if os.path.exists(path):
                jpeg(path, os.path.join(target, frame + ".jpg"))
        if os.path.exists(os.path.join(source, "hull-defense.mp4")):
            film(os.path.join(source, "hull-defense.mp4"), os.path.join(target, "hull-defense.mp4"))
        shutil.copy(os.path.join(source, "judge.json"), target)
        lines(os.path.join(source, "tour.txt"), os.path.join(target, "tour.txt"), r"HDTOUR|ADR-0148")
    elif kind == "mp":
        shots = os.path.join(source, "screenshots")
        for frame in sorted(os.listdir(shots)) if os.path.isdir(shots) else []:
            if frame.endswith(".png"):
                jpeg(os.path.join(shots, frame), os.path.join(target, frame[:-4] + ".jpg"))
        for name_ in ("judge.txt", "judge.json", "processes.txt"):
            if os.path.exists(os.path.join(source, name_)):
                shutil.copy(os.path.join(source, name_), target)
        for log, pattern in (("server.log", r"HDMP|defense |section |field |stealth |player \S+ (ABOARD|outside)"
                                            r"|replication bytes|joined|left the game"),
                             ("server-restart.log", r"defense |section |field |stealth |emitter |device "),
                             ("client-a.log", r"HDMP"), ("client-b.log", r"HDMP")):
            if os.path.exists(os.path.join(source, log)):
                lines(os.path.join(source, log), os.path.join(target, log.replace(".log", ".txt")), pattern)
    elif kind == "perf":
        for name_ in ("summary.txt", "state.txt"):
            if os.path.exists(os.path.join(source, name_)):
                shutil.copy(os.path.join(source, name_), target)
        lines(os.path.join(source, "server.log"), os.path.join(target, "ticks.txt"), r"COMBATTICK")
    else:
        raise SystemExit("kind must be tour, tour-brief, mp or perf")
    total = sum(os.path.getsize(os.path.join(target, f)) for f in os.listdir(target))
    print(f"{target}: {len(os.listdir(target))} files, {total / 1e6:.1f} MB")


if __name__ == "__main__":
    main()
