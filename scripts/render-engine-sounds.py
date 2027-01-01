#!/usr/bin/env python3
"""Renders the sounds of a ship's engines: how each sort lights, burns, surges, coughs and dies.

Everything is synthesised here, so there are no third-party samples and no licensing to track. It needs numpy, and
an ffmpeg with libvorbis on PATH or named with --ffmpeg=PATH. Regenerate the committed files with
`python3 scripts/render-engine-sounds.py`; `--verify` decodes them and prints length, level, brightness and, for a loop,
how it joins. `--out=DIR` writes elsewhere.

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/engine/.

  main_loop, maneuver_loop, lift_loop, thruster_loop
      4.000 s exactly and seamless: noise shaped in the frequency domain is periodic over the loop, and so is every
      tone and wobble laid on it. Each has a voice of its own and beats in the time of its flame (EngineLook.Act):
      a main engine is an ion beam, a low chord that sings and opens twice a second; a maneuvering engine hammers
      eleven times a second; a lift engine is a huge turbine with a thick wave five times in two seconds; an attitude
      thruster lets go of cold gas in little bursts, seven a second.
  main_ignite, maneuver_ignite, lift_ignite
      A spark, a needle that climbs and the beam opening; a crack like a gun and the first blows; a turbine taken up
      to speed. The fire is on screen at once, so each begins in the first 30 ms.
  main_surge
      The beam forced wider: its note torn upward, and a weight that drops out from under it.
  main_cut, maneuver_cut, lift_cut
      A snap falling through every note and a hollow ring; two last blows and a spit; a turbine winding down. The
      metal ticks as it cools.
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


def beats(n, each_second, start=0.0):
    """Where in its beat each moment of a loop is, 0 to 1; a whole number of beats fits the loop."""
    return (np.arange(n) / n * round(each_second * n / SR) + start) % 1.0


def chord(n, notes, drift=0.15):
    """Held notes with their overtones, each a little unsteady, all whole over the loop."""
    out = np.zeros(n)
    for hz, loud, overtones in notes:
        for k in range(1, overtones + 1):
            out += loud / k ** 1.25 * tone(n, hz * k, drift * k ** 0.5, 0.25 * (1 + k % 3))
    return out


def room(rng, pcm, seconds, wet, low=120, high=3200):
    """The size of the place: a short dark tail, laid over the end for a one-shot."""
    n = int(seconds * SR)
    tail = noise(rng, n) * np.exp(-np.arange(n) / SR * 6.9 / seconds)
    tail[: int(0.004 * SR)] = 0
    size = len(pcm) + n
    freqs = np.fft.rfftfreq(size, 1 / SR)
    band = 1 / (1 + (low / np.maximum(freqs, 1)) ** 2) / (1 + (freqs / high) ** 2)
    far = np.fft.irfft(np.fft.rfft(pcm, size) * np.fft.rfft(tail, size) * band, size)[: len(pcm)]
    return pcm + wet * far / (np.sqrt(np.mean(far ** 2)) + 1e-12) * np.sqrt(np.mean(pcm ** 2))


def glide(n, hz):
    """A tone whose pitch moves: hz(t) in Hz."""
    t = clock(n)
    return np.sin(2 * np.pi * np.cumsum(hz(t)) / SR)


def main_loop(rng):
    # An ion beam: a low chord that sings, opening and closing with the long pulses that run out along the flame.
    pulse = (0.5 + 0.5 * np.cos(2 * np.pi * beats(LOOP, 2.0))) ** 1.6
    dark = chord(LOOP, [(41, 1.0, 3), (61.5, 0.6, 3), (82, 0.45, 3)])
    bright = chord(LOOP, [(82, 0.6, 10), (123, 0.5, 9), (164.25, 0.35, 8), (246.5, 0.22, 6)], 0.4)
    arc = 0.0
    for hz, loud in ((1180, 1.0), (1573, 0.7), (1994, 0.5), (2710, 0.3)):
        arc = arc + loud * tone(LOOP, hz, 3.0, 5) * (0.5 + 0.5 * tone(LOOP, hz / 29.5))
    roar = shaped(rng, LOOP, [(24, -40), (38, -3), (75, 0), (180, -8), (500, -17), (1500, -28), (5000, -44), (12000, -70)])
    rush = shaped(rng, LOOP, [(400, -40), (900, -6), (1900, 0), (4200, -8), (9000, -26)])
    out = 0.50 * dark + bright * (0.16 + 0.50 * pulse) + 0.060 * arc * (0.25 + 0.75 * np.roll(pulse, 3000))
    out += 0.62 * roar * wobble(rng, LOOP, (3, 7, 12), 0.25) + 0.24 * rush * (0.3 + 0.7 * pulse)
    return soft(out, 0.75)


def hammer(rng, n, at, hard):
    """One blow: a crack, the burst behind it and the knock under it."""
    t = clock(n)
    burst = swept(rng, n, lambda s: 380 + 2100 * np.exp(-s * 42), lambda s: 0.95, 512) * np.exp(-t * 30)
    knock = thump(n, 210, 78, 0.035, 0.0015)
    crack = noise(rng, n) * np.exp(-t * 420)
    return hard * (0.9 * burst + 1.25 * knock + 0.35 * crack) * np.clip(t / at, 0, 1)


def maneuver_loop(rng):
    # Blow after blow, as many as the flame has, none quite like the last, over a hoarse afterburner.
    count = 11 * LOOP // SR
    out = np.zeros(LOOP)
    length = int(0.16 * SR)
    for i in range(count):
        begin = i * LOOP // count
        out[(begin + np.arange(length)) % LOOP] += hammer(rng, length, 0.001, rng.uniform(0.75, 1.1))
    hoarse = shaped(rng, LOOP, [(160, -40), (420, -6), (900, 0), (2100, -5), (5200, -18), (11000, -42)])
    low = shaped(rng, LOOP, [(50, -30), (95, 0), (170, -2), (360, -14), (900, -36)])
    sag = 1 - 0.55 * beats(LOOP, 11)
    growl = chord(LOOP, [(110, 0.8, 7), (116.5, 0.5, 6)], 0.8)
    return soft(1.15 * out + 0.34 * hoarse * sag + 0.38 * low + 0.16 * growl * sag, 0.9)


def lift_loop(rng):
    # A huge turbine: blades turning slowly through heavy air, one thick wave for each ring that rolls down the flame.
    at = beats(LOOP, 2.5)
    wave = np.exp(-(((at - 0.28 + 0.5) % 1.0 - 0.5) / 0.20) ** 2)
    sub = tone(LOOP, 32) + 0.8 * tone(LOOP, 48, 0.3, 0.5) + 0.3 * tone(LOOP, 64)
    blades = 0.6 * tone(LOOP, 96, 0.5, 0.5) + 0.42 * tone(LOOP, 97.5, 0.5, 0.75) + 0.20 * tone(LOOP, 192, 0.8, 0.5)
    whirr = 0.5 * tone(LOOP, 576, 2.0, 0.5) + 0.35 * tone(LOOP, 864, 2.5, 0.75)
    ground = shaped(rng, LOOP, [(20, -36), (34, 0), (62, 0), (130, -9), (320, -20), (900, -38)])
    air = shaped(rng, LOOP, [(110, -34), (240, -4), (480, 0), (900, -7), (2200, -24), (6000, -48)])
    out = 0.50 * sub * (0.55 + 0.6 * wave) + 0.44 * blades + 0.070 * whirr * (0.6 + 0.4 * wave)
    out += 0.55 * ground * (0.45 + 0.75 * wave) + 0.62 * air * (0.18 + 0.95 * np.roll(wave, 2600))
    return soft(out, 0.7)


def psst(rng, n, pitch, fall):
    """Cold gas let go: the valve's tick, then a sharp breath that sinks."""
    t = clock(n)
    gas = swept(rng, n, lambda s: pitch * (0.62 + 0.55 * np.exp(-s * 22)), lambda s: 0.55, 512)
    gas *= np.clip(t / 0.003, 0, 1) * np.exp(-t * fall)
    tick = np.sin(2 * np.pi * 2350 * t) * np.exp(-t * 900) + 0.6 * thump(n, 520, 190, 0.010, 0.0008)
    return 0.85 * gas + 0.55 * tick


def thruster_loop(rng):
    # Little bursts, in the time of the flame's, with thin cold air between them.
    count = 7 * LOOP // SR
    length = int(0.15 * SR)
    out = np.zeros(LOOP)
    for i in range(count):
        out[(i * LOOP // count + np.arange(length)) % LOOP] += rng.uniform(0.7, 1.0) * psst(rng, length, rng.uniform(3300, 4700), 26)
    hiss = shaped(rng, LOOP, [(900, -40), (2200, -8), (4800, 0), (8200, -6), (14000, -24)])
    return soft(out + 0.20 * hiss + 0.10 * shaped(rng, LOOP, [(120, -40), (260, 0), (500, -6), (1400, -30)]), 0.6)


def main_ignite(rng):
    # A spark at once; a needle of sound that climbs; then the beam opens with everything under it.
    n = int(2.2 * SR)
    t = clock(n)
    opens = 0.42
    spark = swept(rng, n, lambda s: 2600 * np.exp(-s * 20) + 300, lambda s: 0.9) * np.exp(-t * 30) * np.clip(t / 0.001, 0, 1)
    knock = thump(n, 130, 52, 0.09, 0.002)
    climb = lambda s: 170 + 1250 * np.clip(s / opens, 0, 1.15) ** 2.4
    needle = glide(n, climb) + 0.5 * glide(n, lambda s: climb(s) * 1.503) + 0.25 * glide(n, lambda s: climb(s) * 2.01)
    needle *= np.clip(t / opens, 0, 1) ** 1.3 * np.exp(-np.maximum(t - opens, 0) * 16)
    on = np.clip((t - opens) / 0.03, 0, 1)
    after = np.maximum(t - opens, 0)
    boom = np.roll(thump(n, 118, 33, 0.55), int(opens * SR)) * on
    roar = swept(rng, n, lambda s: 130 + 1500 * np.exp(-max(0, s - opens) * 3.0) * (s > opens - 0.02), lambda s: 1.1) * on * np.exp(-after / 0.42)
    beam = sum(loud * np.sin(2 * np.pi * hz * t) for hz, loud in ((82, 1.0), (123, 0.8), (164, 0.6), (246, 0.4), (328, 0.25), (492, 0.14)))
    beam *= on * np.exp(-after / 0.6) * (0.7 + 0.3 * np.cos(2 * np.pi * 2.0 * after))
    return room(rng, soft(0.55 * spark + 0.7 * knock + 0.20 * needle + 1.35 * boom + 0.62 * roar + 0.26 * beam, 1.2), 0.9, 0.16)


def maneuver_ignite(rng):
    # A crack like a gun, and three fast blows falling in behind it.
    n = int(1.0 * SR)
    t = clock(n)
    crack = noise(rng, n) * np.exp(-t * 130) * np.clip(t / 0.0006, 0, 1)
    shock = swept(rng, n, lambda s: 260 + 3200 * np.exp(-s * 20), lambda s: 1.0) * np.exp(-t * 11) * np.clip(t / 0.001, 0, 1)
    out = 0.55 * crack + 1.0 * shock + 1.5 * thump(n, 260, 62, 0.13, 0.001)
    for i, hard in ((1, 0.75), (2, 0.6), (3, 0.42), (4, 0.25)):
        begin = int(i / 11 * SR)
        out[begin:] += hammer(rng, n - begin, 0.001, hard)
    return room(rng, soft(out, 1.5), 0.45, 0.14, 200, 4500)


def lift_ignite(rng):
    # A turbine taken up to speed, with the air it pushes coming after it.
    n = int(2.0 * SR)
    t = clock(n)
    up = lambda s: 1 - np.exp(-s * 3.4)
    spool = sum(loud * glide(n, lambda s, k=k: k * (26 + 70 * up(s))) for k, loud in ((1, 1.0), (2, 0.55), (3, 0.22), (6, 0.10), (9, 0.06)))
    spool *= np.clip(t / 0.12, 0, 1) * np.exp(-np.maximum(t - 0.7, 0) / 0.42)
    heave = thump(n, 78, 29, 0.50, 0.010)
    air = swept(rng, n, lambda s: 120 + 620 * up(s), lambda s: 0.95) * np.clip(t / 0.45, 0, 1) ** 1.6 * np.exp(-np.maximum(t - 0.5, 0) / 0.42)
    latch = swept(rng, n, lambda s: 700 * np.exp(-s * 25) + 160, lambda s: 0.8) * np.exp(-t * 32) * np.clip(t / 0.002, 0, 1)
    return room(rng, soft(0.42 * spool + 1.25 * heave + 0.60 * air + 0.55 * latch, 1.15), 1.0, 0.15, 60, 1400)


def surge(rng):
    # The beam forced wider: its note torn upward, then a weight that drops out from under it.
    n = int(1.2 * SR)
    t = clock(n)
    top = 0.20
    lift = np.clip(t / top, 0, 1) ** 1.6 * np.exp(-np.maximum(t - top, 0) / 0.20)
    torn = sum(loud * glide(n, lambda s, k=k: k * (82 + 150 * np.clip(s / top, 0, 1) ** 2 * np.exp(-np.maximum(s - top, 0) * 5))) for k, loud in ((1, 1.0), (1.5, 0.7), (2, 0.5), (3, 0.35), (4, 0.25), (6, 0.15)))
    sweep = swept(rng, n, lambda s: 180 + 1900 * np.clip(s / top, 0, 1) ** 2 * np.exp(-max(0, s - top) * 5), lambda s: 0.85)
    drop = np.roll(thump(n, 125, 34, 0.32), int(0.07 * SR))
    drop[:int(0.07 * SR)] = 0
    return room(rng, soft(0.36 * torn * lift + 0.68 * sweep * lift + 1.35 * drop, 1.3), 0.7, 0.14)


def main_cut(rng):
    # The beam is gone at once: a snap falling through every note, a hollow ring, and metal cooling.
    n = int(2.4 * SR)
    t = clock(n)
    snap = glide(n, lambda s: 46 + 1500 * np.exp(-s * 26)) * np.exp(-t * 9) * np.clip(t / 0.001, 0, 1)
    fizz = swept(rng, n, lambda s: 220 + 3800 * np.exp(-s * 13), lambda s: 0.7) * np.exp(-t * 11) * np.clip(t / 0.002, 0, 1)
    hollow = (np.sin(2 * np.pi * 61.5 * t) + 0.5 * np.sin(2 * np.pi * 92.6 * t) + 0.22 * np.sin(2 * np.pi * 187 * t)) * np.exp(-t / 0.38)
    out = soft(0.9 * snap + 0.55 * fizz + 0.60 * hollow + 1.0 * thump(n, 150, 40, 0.12, 0.002), 1.2)
    return room(rng, out, 1.1, 0.18) + 0.11 * ticks(rng, n, 0.75, 9)


def maneuver_cut(rng):
    # It chokes: two last blows, too close together, and a spit of fuel.
    n = int(0.9 * SR)
    t = clock(n)
    out = np.zeros(n)
    for at, hard in ((0.0, 1.0), (0.062, 0.62), (0.155, 0.28)):
        begin = int(at * SR)
        out[begin:] += hammer(rng, n - begin, 0.001, hard)
    spit = swept(rng, n, lambda s: 900 + 3600 * np.exp(-s * 9), lambda s: 0.6) * np.exp(-t * 9) * np.clip(t / 0.03, 0, 1)
    return room(rng, soft(out + 0.30 * spit, 1.3), 0.4, 0.13, 200, 4500) + 0.08 * ticks(rng, n, 0.34, 4)


def lift_cut(rng):
    # The turbine lets go and winds down, slower and slower, with a sigh of air.
    n = int(2.2 * SR)
    t = clock(n)
    down = lambda s: 22 + 74 * np.exp(-s * 2.3)
    spool = sum(loud * glide(n, lambda s, k=k: k * down(s)) for k, loud in ((1, 1.0), (2, 0.5), (3, 0.2), (6, 0.09), (9, 0.05)))
    spool *= np.exp(-t / 0.60) * (0.75 + 0.25 * np.sin(2 * np.pi * np.cumsum(down(t) / 16) / SR))
    sigh = swept(rng, n, lambda s: 110 + 620 * np.exp(-s * 2.6), lambda s: 0.8) * np.clip(t / 0.05, 0, 1) * np.exp(-t / 0.42)
    out = soft(0.62 * spool + 0.60 * sigh + 0.9 * thump(n, 92, 30, 0.20, 0.004), 1.1)
    return room(rng, out, 1.1, 0.14, 60, 1400) + 0.07 * ticks(rng, n, 0.9, 5)


def puff(rng, pitch):
    n = int(0.34 * SR)
    return room(rng, soft(psst(rng, n, pitch, 17), 1.0), 0.16, 0.07, 800, 8000)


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
    "main_ignite": (main_ignite, -4.5, 5),
    "maneuver_ignite": (maneuver_ignite, -5.5, 4),
    "lift_ignite": (lift_ignite, -5.0, 4),
    "main_surge": (surge, -5.0, 5),
    "main_cut": (main_cut, -5.5, 5),
    "maneuver_cut": (maneuver_cut, -7.0, 4),
    "lift_cut": (lift_cut, -6.0, 4),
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
        pcm = np.where(np.abs(pcm) > 0.6, np.sign(pcm) * (0.6 + 0.3 * np.tanh((np.abs(pcm) - 0.6) / 0.3)), pcm)
        # A file is coded worst at its two ends, so they meet where the loop is stillest.
        near = np.convolve(np.r_[pcm[-64:], pcm, pcm[:63]] ** 2, np.ones(128), "valid")
        return np.roll(pcm, -int(np.argmin(near)))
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
            step = abs(pcm[0] - pcm[-1]) / np.sqrt(np.mean(np.diff(pcm) ** 2))
            assert step < 3.0, f"{name}: a click where it joins, {step:.1f} of its usual steps"
            join = f"join {step:.1f} steps"
        print("%-16s %6d B %.2f s peak %5.1f rms %5.1f dB  <60 .2k .8k 2.5k 6k >6k: %s %s" % (
            name, path.stat().st_size, len(pcm) / SR, 20 * np.log10(np.max(np.abs(pcm))),
            10 * np.log10(np.mean(pcm ** 2)), " ".join("%4.1f" % b for b in bands), join))
    print("total %.0f KB" % (total / 1024))


if __name__ == "__main__":
    target = Path(option("out", str(OUT)))
    if "--verify" not in sys.argv[1:]:
        render(target)
    verify(target)
