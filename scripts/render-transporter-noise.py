#!/usr/bin/env python3
"""The blue-noise texture the transporter's dissolve shader thresholds (plan section 14.4): 64 by 64, one grey channel,
made by the void-and-cluster method (Ulichney 1993) with a fixed seed, so it is the same on every run.

    python3 scripts/render-transporter-noise.py           writes it
    python3 scripts/render-transporter-noise.py --check   fails when the committed texture differs
"""
import sys
import zlib
import struct
import numpy as np

SIZE = 64
SIGMA = 1.5
SEED = 152
OUT = "modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/effect/transporter_noise.png"


def _kernel():
    offsets = np.arange(SIZE)
    offsets = np.minimum(offsets, SIZE - offsets)
    distance = offsets[:, None] ** 2 + offsets[None, :] ** 2
    return np.fft.rfft2(np.exp(-distance / (2 * SIGMA * SIGMA)))


KERNEL = _kernel()


def _energy(pattern):
    return np.fft.irfft2(np.fft.rfft2(pattern) * KERNEL, s=pattern.shape)


def noise():
    rng = np.random.default_rng(SEED)
    pattern = np.zeros((SIZE, SIZE))
    initial = SIZE * SIZE // 10
    pattern.flat[rng.choice(SIZE * SIZE, initial, replace=False)] = 1
    while True:
        energy = _energy(pattern)
        cluster = np.argmax(np.where(pattern == 1, energy, -np.inf))
        pattern.flat[cluster] = 0
        energy = _energy(pattern)
        void = np.argmin(np.where(pattern == 0, energy, np.inf))
        if void == cluster:
            pattern.flat[cluster] = 1
            break
        pattern.flat[void] = 1
    rank = np.zeros(SIZE * SIZE, dtype=np.int64)
    work = pattern.copy()
    ones = int(work.sum())
    for r in range(ones - 1, -1, -1):
        energy = _energy(work)
        cluster = np.argmax(np.where(work == 1, energy, -np.inf))
        work.flat[cluster] = 0
        rank[cluster] = r
    work = pattern.copy()
    for r in range(ones, SIZE * SIZE):
        energy = _energy(work)
        void = np.argmin(np.where(work == 0, energy, np.inf))
        work.flat[void] = 1
        rank[void] = r
    return (rank * 256 // (SIZE * SIZE)).astype(np.uint8).reshape(SIZE, SIZE)


def png(grey):
    raw = b"".join(b"\x00" + bytes(row) for row in grey)
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    header = struct.pack(">IIBBBBB", SIZE, SIZE, 8, 0, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def main():
    data = png(noise())
    if sys.argv[1:] == ["--check"]:
        try:
            with open(OUT, "rb") as kept:
                same = kept.read() == data
        except FileNotFoundError:
            same = False
        print("PASS: the transporter noise is the script's" if same else
              "FAIL: run python3 scripts/render-transporter-noise.py")
        sys.exit(0 if same else 1)
    import os
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "wb") as out:
        out.write(data)
    print(f"wrote {OUT}, {len(data)} bytes")


if __name__ == "__main__":
    main()
