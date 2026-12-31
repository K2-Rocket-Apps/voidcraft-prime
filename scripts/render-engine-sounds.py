#!/usr/bin/env python3
"""Renders the sounds of a ship's engines: how each sort lights, burns, surges, coughs and dies.

Everything is synthesised here, so there are no third-party samples and no licensing to track. It needs numpy, and
an ffmpeg with libvorbis on PATH or named with --ffmpeg=PATH. Regenerate the committed files with
`python3 scripts/render-engine-sounds.py`; `--verify` decodes them and prints length, level, brightness and, for a loop,
how it joins. `--out=DIR` writes elsewhere.

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/engine/.

  main_loop, maneuver_loop, lift_loop, thruster_loop
      4.000 s exactly and seamless: noise shaped in the frequency domain is periodic over the loop, and so is every
      tone and wobble laid on it. A main engine is a deep torn roar with the crackle of a supersonic jet and a faint
      plasma chord; a maneuvering engine a rasping blast; a lift engine a heavy throb that beats nine times a second;
      an attitude thruster cold gas, a hiss.
  main_ignite, maneuver_ignite, lift_ignite
      A thump and a roar that opens. The fire is on screen at once, so the thump is in the first 30 ms.
  main_surge
      Thrust jumping: a pressure wave that tears upward.
  main_cut, maneuver_cut, lift_cut
      The flame lets go of the nozzle with a pop and falls away; the metal ticks as it cools.
  thruster_puff_1..3
      One short attitude burst.
  cough_1..2
      A damaged engine choking and catching again.

The PCM is the same on every run on one machine and library build, and the serial number ffmpeg makes up for each Ogg
file is replaced by a fixed one, so two runs give the same files.
"""

import shutil
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

import numpy as np

SR = 44100
LOOP = 4 * SR
HERE = Path(__file__).resolve().parent
OUT = HERE.parent / "modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/engine"


def noise(rng, n):
    return rng.standard_normal(n)


def shaped(rng, n, points):
    """Noise, periodic over its length, with the loudness given at a few frequencies (Hz, dB)."""
    spectrum = np.fft.rfft(noise(rng, n))
    freqs = np.maximum(np.fft.rfftfreq(n, 1 / SR), 1.0)
    x = np.log([p[0] for p in points])
    gain = np.interp(np.log(freqs), x, [p[1] for p in points], left=-90, right=-90)
    out = np.fft.irfft(spectrum * 10 ** (gain / 20), n)
    return out / np.sqrt(np.mean(out ** 2))


def swept(rng, n, centre, width, size=1024):
    """Noise through one band that moves: centre(t) in Hz and width(t) in octaves, t in seconds."""
    hop = size // 4
    raw = noise(rng, n + 2 * size)
    window = np.hanning(size + 1)[:-1]
    out = np.zeros(n + 2 * size)
    freqs = np.maximum(np.fft.rfftfreq(size, 1 / SR), 1.0)
    for at in range(0, n + size, hop):
        t = max(0.0, (at - size / 2) / SR)
        band = np.exp(-0.5 * (np.log2(freqs / centre(t)) / width(t)) ** 2)
        out[at:at + size] += np.fft.irfft(np.fft.rfft(raw[at:at + size] * window) * band, size) * window
    out = out[size:size + n]
    return out / np.sqrt(np.mean(out ** 2) + 1e-12)


def crackle(rng, n, each_second, low, high):
    """The skewed snaps of a supersonic jet, wrapping round the end."""
    out = np.zeros(n)
    for _ in range(int(each_second * n / SR)):
        length = int(SR * rng.uniform(0.0012, 0.005))
        snap = np.exp(-np.linspace(0, 6, length)) - 0.35 * np.exp(-np.linspace(0, 2, length))
        at = (rng.integers(0, n) + np.arange(length)) % n
        out[at] += snap * rng.uniform(low, high) * rng.exponential(1.0)
    return out


def wobble(rng, n, rates, depth):
    """A slow unevenness, periodic over the loop."""
    t = np.arange(n) / n
    out = np.zeros(n)
    for rate in rates:
        out += np.sin(2 * np.pi * (round(rate * n / SR) * t + rng.random())) / len(rates)
    return 1 + depth * out


def tone(n, hz, vibrato=0.0, rate=1.0):
    t = np.arange(n) / n
    seconds = n / SR
    return np.sin(2 * np.pi * round(hz * seconds) * t + vibrato * np.sin(2 * np.pi * round(rate * seconds) * t))


def thump(n, start, end, fall, at=0.004):
    t = np.arange(n) / SR
    hz = end + (start - end) * np.exp(-t * 14)
    rise = np.clip(t / at, 0, 1)
    return np.sin(2 * np.pi * np.cumsum(hz) / SR) * rise * np.exp(-t / fall)


def clock(n):
    return np.arange(n) / SR


def soft(x, drive):
    return np.tanh(x * drive) / np.tanh(drive)


def ticks(rng, n, start, count):
    """Metal cooling: a few small bright pings, further and further apart."""
    out = np.zeros(n)
    at = start
    for i in range(count):
        length = int(SR * 0.09)
        t = np.arange(length) / SR
        hz = rng.uniform(2100, 4300)
        ping = (np.sin(2 * np.pi * hz * t) + 0.5 * np.sin(2 * np.pi * hz * 2.76 * t)) * np.exp(-t * 70)
        begin = int(at * SR)
        if begin + length < n:
            out[begin:begin + length] += ping * rng.uniform(0.4, 1.0) * 0.8 ** i
        at += rng.uniform(0.06, 0.12) * (1 + 0.35 * i)
    return out


def main_loop(rng):
    body = shaped(rng, LOOP, [(22, -40), (34, -2), (70, 0), (160, -7), (420, -15), (1200, -26), (4000, -38), (9000, -52), (16000, -70)])
    tear = shaped(rng, LOOP, [(300, -50), (700, -8), (1500, 0), (3500, -6), (8000, -18), (14000, -40)])
    chord = 0.5 * tone(LOOP, 55, 0.6, 0.5) + 0.35 * tone(LOOP, 82.5, 0.5, 0.75) + 0.12 * tone(LOOP, 220, 1.6, 6) + 0.07 * tone(LOOP, 331, 2.0, 5)
    out = body * wobble(rng, LOOP, (3, 7, 11.5, 17), 0.35) + 0.20 * tear * wobble(rng, LOOP, (5, 13, 23), 0.8)
    return soft(out + 0.55 * chord + 1.5 * crackle(rng, LOOP, 55, 0.4, 1.0), 0.62)


def maneuver_loop(rng):
    body = shaped(rng, LOOP, [(40, -30), (90, -4), (190, 0), (600, -5), (1500, -14), (4000, -25), (9000, -44)])
    rasp = shaped(rng, LOOP, [(500, -40), (1100, 0), (2600, -3), (6000, -18), (12000, -44)])
    out = body * wobble(rng, LOOP, (6, 14, 21), 0.4) + 0.42 * rasp * (0.55 + 0.45 * np.sign(tone(LOOP, 31)) * 0.5 + 0.2)
    return soft(out + 0.25 * tone(LOOP, 98, 1.0, 3) + 1.0 * crackle(rng, LOOP, 35, 0.3, 0.8), 0.6)


def lift_loop(rng):
    body = shaped(rng, LOOP, [(20, -40), (36, 0), (60, 1), (120, -6), (300, -15), (900, -24), (3000, -40), (8000, -60)])
    air = shaped(rng, LOOP, [(150, -30), (350, 0), (800, -2), (1800, -14), (5000, -34)])
    beat = 0.62 + 0.38 * tone(LOOP, 9)
    out = body * beat * wobble(rng, LOOP, (1.5, 4), 0.2) + 0.35 * air * (0.5 + 0.5 * np.roll(beat, 900))
    return soft(out + 0.7 * tone(LOOP, 48) * beat + 0.18 * tone(LOOP, 144, 0.8, 2), 0.6)


def thruster_loop(rng):
    hiss = shaped(rng, LOOP, [(200, -40), (700, -14), (2200, -2), (5200, 0), (9000, -7), (15000, -26)])
    body = shaped(rng, LOOP, [(80, -40), (180, 0), (420, -4), (1200, -24)])
    return soft(hiss * wobble(rng, LOOP, (9, 15, 27), 0.3) + 0.55 * body, 0.45)


def ignite(rng, seconds, low, high, top, weight, tail):
    n = int(seconds * SR)
    t = clock(n)
    boom = thump(n, high, low, tail * 0.45)
    knock = swept(rng, n, lambda s: 900 * np.exp(-s * 18) + 180, lambda s: 0.9) * np.exp(-t * 26) * np.clip(t / 0.002, 0, 1)
    roar = swept(rng, n, lambda s: 140 + top * (1 - np.exp(-s * 5)) * np.exp(-s * 1.6), lambda s: 1.1)
    roar *= np.clip(t / 0.05, 0, 1) ** 1.5 * np.exp(-t / tail)
    snaps = crackle(rng, n, 90, 0.5, 1.2) * np.exp(-t / (tail * 0.7)) * np.clip(t / 0.06, 0, 1)
    return soft(weight * 1.5 * boom + 0.8 * knock + 0.62 * roar + 0.9 * snaps, 1.3)


def surge(rng):
    n = int(1.0 * SR)
    t = clock(n)
    sweep = swept(rng, n, lambda s: 160 + 1500 * np.clip(s / 0.22, 0, 1) ** 2 * np.exp(-max(0, s - 0.22) * 5), lambda s: 0.9)
    sweep *= np.clip(t / 0.16, 0, 1) ** 1.5 * np.exp(-np.maximum(t - 0.2, 0) / 0.24)
    kick = np.roll(thump(n, 105, 40, 0.22), int(0.05 * SR))
    kick[:int(0.05 * SR)] = 0
    snaps = crackle(rng, n, 110, 0.5, 1.2) * np.clip(t / 0.15, 0, 1) * np.exp(-np.maximum(t - 0.2, 0) / 0.2)
    return soft(0.75 * sweep + 1.3 * kick + 0.8 * snaps, 1.2)


def cut(rng, seconds, top, weight, cooling):
    n = int(seconds * SR)
    t = clock(n)
    pop = thump(n, 190, 52, 0.09, 0.002)
    fall = swept(rng, n, lambda s: 90 + top * np.exp(-s * 5.5), lambda s: 0.85) * np.clip(t / 0.01, 0, 1) * np.exp(-t / (seconds * 0.23))
    under = thump(n, 60, 24, seconds * 0.25)
    return soft(1.0 * weight * pop + 0.7 * fall + 0.7 * weight * under, 1.1) + 0.10 * ticks(rng, n, seconds * 0.34, cooling)


def puff(rng, pitch):
    n = int(0.34 * SR)
    t = clock(n)
    gas = swept(rng, n, lambda s: pitch * (1.25 - 0.5 * min(1, s / 0.2)), lambda s: 0.75, 512)
    gas *= np.clip(t / 0.006, 0, 1) * (0.35 + 0.65 * np.exp(-t * 28)) * np.exp(-np.maximum(t - 0.11, 0) / 0.05)
    valve = thump(n, 420, 150, 0.018, 0.001)
    return soft(0.8 * gas + 0.8 * valve, 1.0)


def cough(rng, seed_hz):
    n = int(0.62 * SR)
    t = clock(n)
    out = np.zeros(n)
    for at, loud in ((0.0, 1.0), (0.13 + rng.uniform(0, 0.03), 0.6), (0.30 + rng.uniform(0, 0.05), 0.85)):
        begin = int(at * SR)
        m = n - begin
        spit = swept(rng, m, lambda s: 300 + 1400 * np.exp(-s * 22), lambda s: 1.0) * np.exp(-clock(m) * 24) * np.clip(clock(m) / 0.002, 0, 1)
        out[begin:] += loud * (0.75 * spit + 1.2 * thump(m, seed_hz, 55, 0.06, 0.002))
    return soft(out + 0.7 * crackle(rng, n, 60, 0.4, 1.0) * np.exp(-t * 4), 1.3)


# name -> how it is made, peak or RMS in dBFS, Vorbis quality
CUES = {
    "main_loop": (main_loop, -13.0, 5),
    "maneuver_loop": (maneuver_loop, -14.0, 4),
    "lift_loop": (lift_loop, -13.0, 4),
    "thruster_loop": (thruster_loop, -18.0, 4),
    "main_ignite": (lambda r: ignite(r, 1.9, 34, 120, 1500, 1.0, 0.55), -4.5, 5),
    "maneuver_ignite": (lambda r: ignite(r, 0.9, 60, 170, 2300, 0.7, 0.24), -5.5, 4),
    "lift_ignite": (lambda r: ignite(r, 1.5, 30, 92, 700, 1.1, 0.48), -5.0, 4),
    "main_surge": (surge, -5.0, 5),
    "main_cut": (lambda r: cut(r, 2.2, 1700, 1.0, 9), -5.5, 5),
    "maneuver_cut": (lambda r: cut(r, 1.0, 2100, 0.7, 4), -7.0, 4),
    "lift_cut": (lambda r: cut(r, 1.8, 800, 1.1, 5), -6.0, 4),
    "thruster_puff_1": (lambda r: puff(r, 3600), -7.0, 4),
    "thruster_puff_2": (lambda r: puff(r, 4300), -7.0, 4),
    "thruster_puff_3": (lambda r: puff(r, 3100), -7.0, 4),
    "cough_1": (lambda r: cough(r, 180), -5.5, 4),
    "cough_2": (lambda r: cough(r, 150), -5.5, 4),
}


def finished(name, pcm, level):
    if name.endswith("_loop"):
        pcm = pcm - np.mean(pcm)
        pcm = pcm * 10 ** (level / 20) / np.sqrt(np.mean(pcm ** 2))
        # Held under full scale by bending only what stands out.
        return np.where(np.abs(pcm) > 0.6, np.sign(pcm) * (0.6 + 0.3 * np.tanh((np.abs(pcm) - 0.6) / 0.3)), pcm)
    fade = int(0.04 * SR)
    pcm = pcm.copy()
    pcm[-fade:] *= 0.5 + 0.5 * np.cos(np.linspace(0, np.pi, fade))
    pcm[:64] *= np.linspace(0, 1, 64)
    return pcm * 10 ** (level / 20) / np.max(np.abs(pcm))


def option(name, other):
    return next((a.split("=", 1)[1] for a in sys.argv[1:] if a.startswith(f"--{name}=")), other)


def ffmpeg():
    found = option("ffmpeg", shutil.which("ffmpeg"))
    if not found:
        raise SystemExit("ffmpeg (with libvorbis) is required on PATH, or give --ffmpeg=PATH")
    return found


def pinned(data):
    """The Ogg file with a serial number of our own in every page, and each page's checksum made right again."""
    table = []
    for i in range(256):
        c = i << 24
        for _ in range(8):
            c = ((c << 1) ^ 0x04C11DB7 if c & 0x80000000 else c << 1) & 0xFFFFFFFF
        table.append(c)
    out, at = bytearray(), 0
    while at < len(data):
        lacing = data[at + 26]
        size = 27 + lacing + sum(data[at + 27:at + 27 + lacing])
        page = bytearray(data[at:at + size])
        page[14:18] = (0x56434D45).to_bytes(4, "little")
        page[22:26] = bytes(4)
        c = 0
        for b in page:
            c = ((c << 8) & 0xFFFFFFFF) ^ table[(c >> 24) ^ b]
        page[22:26] = c.to_bytes(4, "little")
        out += page
        at += size
    return bytes(out)


def render(out):
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as work:
        for number, (name, (make, level, quality)) in enumerate(CUES.items()):
            wav, ogg = Path(work) / "a.wav", Path(work) / "a.ogg"
            pcm = finished(name, make(np.random.default_rng(9100 + number)), level)
            with wave.open(str(wav), "wb") as file:
                file.setnchannels(1)
                file.setsampwidth(2)
                file.setframerate(SR)
                file.writeframes(np.round(pcm * 32767).astype("<i2").tobytes())
            subprocess.run([ffmpeg(), "-v", "error", "-y", "-fflags", "+bitexact", "-flags:a", "+bitexact", "-i", str(wav),
                            "-c:a", "libvorbis", "-q:a", str(quality), "-ac", "1", "-ar", str(SR), str(ogg)], check=True)
            (out / (name + ".ogg")).write_bytes(pinned(ogg.read_bytes()))


def verify(out):
    total = 0
    for name in CUES:
        path = out / (name + ".ogg")
        head = path.read_bytes()[28:58]
        assert head[1:7] == b"vorbis" and head[11] == 1 and int.from_bytes(head[12:16], "little") == SR, name
        raw = subprocess.run([ffmpeg(), "-v", "error", "-i", str(path), "-f", "f64le", "-"], check=True,
                             capture_output=True).stdout
        pcm = np.frombuffer(raw, dtype="<f8")
        total += path.stat().st_size
        assert np.max(np.abs(pcm)) < 1.0, name + " clips"
        power = np.abs(np.fft.rfft(pcm)) ** 2
        freqs = np.fft.rfftfreq(len(pcm), 1 / SR)
        bands = [100 * power[(freqs >= a) & (freqs < b)].sum() / power.sum()
                 for a, b in ((0, 60), (60, 200), (200, 800), (800, 2500), (2500, 6000), (6000, SR))]
        join = ""
        if name.endswith("_loop"):
            assert len(pcm) == LOOP, f"{name}: {len(pcm)} samples, want {LOOP}"
            join = "join %.1f steps" % (abs(pcm[0] - pcm[-1]) / np.sqrt(np.mean(np.diff(pcm) ** 2)))
        print("%-16s %6d B %.2f s peak %5.1f rms %5.1f dB  <60 .2k .8k 2.5k 6k >6k: %s %s" % (
            name, path.stat().st_size, len(pcm) / SR, 20 * np.log10(np.max(np.abs(pcm))),
            10 * np.log10(np.mean(pcm ** 2)), " ".join("%4.1f" % b for b in bands), join))
    print("total %.0f KB" % (total / 1024))


if __name__ == "__main__":
    target = Path(option("out", str(OUT)))
    if "--verify" not in sys.argv[1:]:
        render(target)
    verify(target)
