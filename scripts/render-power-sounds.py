#!/usr/bin/env python3
"""Renders the sounds of a ship's power: a breaker thrown open or closed, and the life support lock.

Everything is synthesised here, so there are no third-party samples and no licensing to track. It needs numpy, and
an ffmpeg with libvorbis on PATH or named with --ffmpeg=PATH. Regenerate the committed files with
`python3 scripts/render-power-sounds.py`; `--verify` only decodes them and prints their length and level.
`--out=DIR` writes elsewhere.

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/power/.

  breaker_open    a sprung bar lets go: the clack, the arc it draws out as the contacts part, the bus hum falling away
  breaker_close   the bar driven home: two hard blows, and the bus hum coming up under them
  life_support_lock_on    valves shut one after another, the bus sinks, and two low falling notes
  life_support_lock_off   a valve lets go with a breath of air, the bus comes up, and two rising notes

The first blow of every one is in its first 30 ms: the switch on screen moves in the same instant.
"""

import shutil
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

import numpy as np

SR = 44100
OUT = (Path(__file__).resolve().parent.parent
       / "modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/power")


def clock(seconds):
    return np.arange(int(seconds * SR)) / SR


def lay(out, sound, at, loud=1.0):
    """Adds a sound at a moment, let down over its last 80 ms (or half of it) so that it never stops with a click."""
    begin = int(at * SR)
    down = min(len(sound) // 2, int(0.08 * SR))
    sound = np.concatenate([sound[:-down], sound[-down:] * np.linspace(1, 0, down) ** 2])
    end = min(len(out), begin + len(sound))
    out[begin:end] += sound[:end - begin] * loud


def band(rng, n, low, high):
    """Noise between two frequencies, its edges soft, at unit level."""
    spectrum = np.fft.rfft(rng.standard_normal(n))
    octaves = np.log2(np.maximum(np.fft.rfftfreq(n, 1 / SR), 1.0))
    gate = 1 / (1 + np.exp(-(octaves - np.log2(low)) * 9)) / (1 + np.exp((octaves - np.log2(high)) * 9))
    out = np.fft.irfft(spectrum * gate, n)
    return out / np.sqrt(np.mean(out ** 2))


def blow(rng, body, weight, bright):
    """Metal struck home: the snap, the plate it rings in, and the weight behind it."""
    t = clock(0.5)
    out = band(rng, len(t), 1400, 9000) * np.exp(-t * 420) * bright
    for ratio, loud, fall in ((1.0, 1.0, 26), (1.52, 0.7, 34), (2.31, 0.55, 48), (3.67, 0.35, 70), (5.41, 0.2, 95)):
        out += np.sin(2 * np.pi * body * ratio * rng.uniform(0.985, 1.015) * t + rng.uniform(0, 6)) * loud * 0.5 \
            * np.exp(-t * fall)
    low = 58 + 70 * np.exp(-t * 45)
    out += np.sin(2 * np.pi * np.cumsum(low) / SR) * np.exp(-t / 0.075) * weight
    return out * np.clip(t / 0.0006, 0, 1)


def hum(seconds, level):
    """The bus: the mains tone and what rides on it, as loud from moment to moment as level(t) says."""
    t = clock(seconds)
    tone = sum(loud * np.sin(2 * np.pi * hz * t + hz) for hz, loud in
               ((60, 0.5), (120, 1.0), (240, 0.55), (360, 0.32), (480, 0.16), (600, 0.12)))
    return np.tanh(tone * 1.3) * level(t)


def arc(rng, seconds, fall):
    """An arc drawn out between parting contacts: torn at mains rate, thinner and higher till it breaks."""
    t = clock(seconds)
    tear = np.abs(np.sin(2 * np.pi * 60 * t)) ** 0.4 * (0.6 + 0.4 * np.sign(np.sin(2 * np.pi * 187 * t)))
    spit = np.repeat(rng.exponential(1.0, len(t) // 90 + 1), 90)[:len(t)]
    low, high = band(rng, len(t), 700, 5200), band(rng, len(t), 3000, 13000)
    x = t / seconds
    return (low * (1 - x) + high * x) * tear * np.minimum(spit, 2.4) * np.exp(-t / fall) * np.clip(t / 0.002, 0, 1)


def valve(rng, body):
    """A heavy valve seating, and the air it shuts off."""
    t = clock(0.6)
    out = np.zeros(len(t))
    lay(out, blow(rng, body, 1.1, 0.5), 0.0)
    out += band(rng, len(t), 1800, 7000) * np.exp(-t * 22) * 0.22
    return out


def note(hz, seconds, fall):
    """A panel's own voice: a soft plain tone with a little body."""
    t = clock(seconds)
    out = sum(loud * np.sin(2 * np.pi * hz * ratio * t) * np.exp(-t * (1 + ratio) / fall)
              for ratio, loud in ((1, 1.0), (2, 0.35), (3, 0.16), (4.02, 0.06)))
    return out * np.clip(t / 0.012, 0, 1) * np.clip((seconds - t) / 0.05, 0, 1)


def room(rng, dry, seconds, wet):
    """A steel compartment round it."""
    t = clock(seconds)
    tail = band(rng, len(t), 250, 5200) * np.exp(-t * 6.9 / seconds)
    tail[:int(0.011 * SR)] = 0
    size = len(dry) + len(tail)
    echo = np.fft.irfft(np.fft.rfft(dry, size) * np.fft.rfft(tail, size), size)[:len(dry)]
    return dry + echo * wet * np.sqrt(np.mean(dry ** 2) / np.mean(echo ** 2))


def breaker_open(rng):
    out = np.zeros(int(1.15 * SR))
    lay(out, blow(rng, 410, 0.9, 1.0), 0.0)
    lay(out, arc(rng, 0.24, 0.09), 0.006, 0.42)
    lay(out, blow(rng, 285, 0.7, 0.45), 0.085, 0.6)
    lay(out, hum(1.1, lambda t: np.exp(-t * 5.5)), 0.0, 0.26)
    return room(rng, out, 0.45, 0.3)


def breaker_close(rng):
    out = np.zeros(int(1.3 * SR))
    lay(out, blow(rng, 330, 0.8, 0.8), 0.0, 0.7)
    lay(out, blow(rng, 235, 1.5, 0.9), 0.062)
    lay(out, arc(rng, 0.05, 0.02), 0.058, 0.3)
    lay(out, hum(1.22, lambda t: np.clip(t / 0.12, 0, 1) * np.exp(-np.maximum(t - 0.25, 0) * 4.2)), 0.065, 0.34)
    return room(rng, out, 0.45, 0.28)


def lock_on(rng):
    out = np.zeros(int(2.5 * SR))
    for at, body, loud in ((0.0, 190, 1.0), (0.21, 172, 0.85), (0.40, 158, 0.95)):
        lay(out, valve(rng, body), at, loud)
    t = clock(1.5)
    sink = 118 * 2 ** (-t * 0.9)
    lay(out, np.tanh(1.6 * np.sin(2 * np.pi * np.cumsum(sink) / SR)) * np.exp(-t * 2.2) * np.clip(t / 0.05, 0, 1), 0.12, 0.3)
    lay(out, note(392.0, 0.55, 0.8), 0.72, 0.42)
    lay(out, note(293.7, 1.15, 1.3), 1.06, 0.46)
    return room(rng, out, 0.7, 0.3)


def lock_off(rng):
    out = np.zeros(int(2.2 * SR))
    lay(out, valve(rng, 210), 0.0, 0.9)
    t = clock(0.9)
    lay(out, band(rng, len(t), 900, 6500) * np.clip(t / 0.05, 0, 1) * np.exp(-t * 5.0), 0.03, 0.3)
    t = clock(1.3)
    rise = 70 * 2 ** np.minimum(t * 1.4, 0.8)
    lay(out, np.tanh(1.6 * np.sin(2 * np.pi * np.cumsum(rise) / SR)) * np.clip(t / 0.4, 0, 1) * np.exp(-np.maximum(t - 0.5, 0) * 4),
        0.1, 0.24)
    lay(out, note(293.7, 0.5, 0.8), 0.5, 0.36)
    lay(out, note(440.0, 1.1, 1.3), 0.78, 0.42)
    return room(rng, out, 0.7, 0.3)


# name: (renderer, peak dB, Vorbis quality). The lock cues are at quality 2 to keep every sound inside
# ClientAssetCompletenessTest's 1.5 MiB total.
CUES = {
    "breaker_open": (breaker_open, -5.0, 4),
    "breaker_close": (breaker_close, -4.5, 4),
    "life_support_lock_on": (lock_on, -5.0, 2),
    "life_support_lock_off": (lock_off, -6.0, 2),
}


def finished(pcm, level):
    fade = int(0.05 * SR)
    pcm = np.tanh(pcm / np.max(np.abs(pcm)) * 1.5)
    pcm[-fade:] *= 0.5 + 0.5 * np.cos(np.linspace(0, np.pi, fade))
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
            pcm = finished(make(np.random.default_rng(9200 + number)), level)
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
        loudest = np.max(np.abs(pcm))
        assert loudest < 1.0, name + " clips"
        first = np.argmax(np.abs(pcm) > 0.25 * loudest) / SR
        assert first < 0.03, f"{name} starts {first:.3f} s late"
        print("%-22s %6d B %.2f s peak %5.1f rms %5.1f dB, struck at %.0f ms" % (name, path.stat().st_size,
              len(pcm) / SR, 20 * np.log10(loudest), 10 * np.log10(np.mean(pcm ** 2)), first * 1000))
    print("total %.0f KB" % (total / 1024))


if __name__ == "__main__":
    target = Path(option("out", str(OUT)))
    if "--verify" not in sys.argv[1:]:
        render(target)
    verify(target)
