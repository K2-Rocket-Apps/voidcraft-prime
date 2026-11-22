#!/usr/bin/env python3
"""Renders the warp drive's sound cues (Issue #43, ADR-0171 D9).

Everything is synthesised here, with `scripts/render-combat-sounds.py`'s own filters, envelopes and encoder (reused,
not copied), so there are no third-party samples and the cues sit in the same family as the combat and transporter
sets. It needs numpy, soundfile and an ffmpeg with libvorbis on PATH:

    python3 scripts/render-warp-sounds.py            # write the committed files
    python3 scripts/render-warp-sounds.py --verify   # decode each and print its length and peak

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/combat/, named warp_<cue>.ogg, the event
`voidcraft:combat.warp_<cue>` (CombatCue). The crew hear the first five where they stand; anyone within earshot
of the hull hears the jump and the drop-out at the hull.

  warp_arm       <= 1.30 s  a sub thump and a capacitor whine rising 180 to 1,400 Hz under a 9 Hz tremolo
  warp_ready     <= 0.80 s  three glass notes rising (660, 990, 1,320 Hz): the field is full
  warp_engage    <= 3.05 s  the spin-up: a rumble climbing 38 to 140 Hz, a whine accelerating to 2.4 kHz and noise
                            opening upward, all swelling to the moment of the jump
  warp_jump      <= 1.70 s  the bubble forming: a hard sub boom, a bright crack and a whoosh that falls away
  warp_drop_out  <= 1.50 s  the bubble collapsing: a noise swell into a chirp falling 2.2 kHz to 160 Hz and a thump
  warp_abort     <= 1.10 s  a de-energize: two falling tones with a stutter, heavier than the transporter's abort
  warp_transit   = 2.000 s  a seamless loop: 55, 110 and 165 Hz under a 220/221 Hz beat and airy band noise
                            swelling once in the loop; the crew hear it for the whole transit

The loop is built as render-combat-sounds.py's tractor_loop is: exactly LOOP_SAMPLES long, every component a whole
number of cycles in it, no fades, so it wraps without a click. These are design choices by intent, not judged by ear;
the owner judges sound by ear.
"""
import importlib.util
import shutil
import sys
import tempfile
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("render_combat_sounds", HERE / "render-combat-sounds.py")
combat = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(combat)

SR = combat.SR
CEILING = {
    "warp_arm": 1.30,
    "warp_ready": 0.80,
    "warp_engage": 3.05,
    "warp_jump": 1.70,
    "warp_drop_out": 1.50,
    "warp_abort": 1.10,
    "warp_transit": 2.00,
}
PEAK = {
    "warp_arm": -6.0,
    "warp_ready": -8.0,
    "warp_engage": -3.0,
    "warp_jump": -1.5,
    "warp_drop_out": -2.5,
    "warp_abort": -5.0,
}
QUALITY = 4


def _t(seconds):
    return np.arange(int(round(seconds * SR))) / SR


def _env(t, attack, decay_tau, t0=0.0):
    """A linear attack from t0, then an exponential decay."""
    rel = t - t0
    up = np.clip(rel / max(attack, 1e-6), 0.0, 1.0)
    down = np.exp(-np.maximum(rel - attack, 0.0) / decay_tau)
    return np.where(rel < 0.0, 0.0, up * down)


def _sweep(f, t):
    """A sine whose instantaneous frequency is the array f (Hz) over t."""
    return np.sin(2.0 * np.pi * np.cumsum(f) / SR)


def _noise(rng, n):
    return rng.standard_normal(n)


def arm():
    rng = np.random.default_rng(4301)
    t = _t(1.3)
    thump = np.sin(2.0 * np.pi * 52.0 * t) * _env(t, 0.004, 0.09)
    rise = np.clip(t / 1.15, 0.0, 1.0) ** 1.6
    freq = 180.0 + (1400.0 - 180.0) * rise
    whine = _sweep(freq, t) * (0.65 + 0.35 * np.sin(2.0 * np.pi * 9.0 * t)) * (0.2 + 0.8 * rise)
    hiss = combat.bandpass(_noise(rng, len(t)), 1500.0, 5000.0) * 0.15 * rise
    body = 1.2 * thump + 0.55 * np.tanh(1.4 * whine) + hiss
    return combat.finish(body, PEAK["warp_arm"], 2, 120)


def ready():
    t = _t(0.8)
    body = np.zeros_like(t)
    for i, freq in enumerate((660.0, 990.0, 1320.0)):
        t0 = 0.11 * i
        env = _env(t, 0.006, 0.22, t0)
        body += env * (np.sin(2.0 * np.pi * freq * t) + 0.35 * np.sin(2.0 * np.pi * freq * 2.76 * t))
    return combat.finish(body, PEAK["warp_ready"], 2, 90)


def engage():
    rng = np.random.default_rng(4302)
    t = _t(3.05)
    p = np.clip(t / 3.0, 0.0, 1.0)
    rumble_f = 38.0 + (140.0 - 38.0) * p ** 1.4
    rumble = np.tanh(1.8 * _sweep(rumble_f, t)) * (0.35 + 0.65 * p)
    whine_f = 220.0 + (2400.0 - 220.0) * p ** 2.2
    whine = _sweep(whine_f, t) * p ** 1.5
    noise = combat.sweep_filter(_noise(rng, len(t)), 300.0 + 5000.0 * p ** 2, "lowpass") * (0.15 + 0.85 * p ** 2)
    swell = 0.25 + 0.75 * p ** 1.2
    body = (0.9 * rumble + 0.45 * whine + 0.35 * noise) * swell
    return combat.finish(body, PEAK["warp_engage"], 40, 25, limit=1.1)


def jump():
    rng = np.random.default_rng(4303)
    t = _t(1.7)
    boom = np.sin(2.0 * np.pi * (44.0 * t + 30.0 * (1.0 - np.exp(-t / 0.05)) * 0.05)) * _env(t, 0.002, 0.32)
    crack = combat.highpass(_noise(rng, len(t)), 2500.0) * _env(t, 0.001, 0.035)
    whoosh_cut = 6000.0 * np.exp(-t / 0.45) + 250.0
    whoosh = combat.sweep_filter(_noise(rng, len(t)), whoosh_cut, "lowpass") * _env(t, 0.02, 0.55)
    shimmer = (np.sin(2.0 * np.pi * 1760.0 * t) + np.sin(2.0 * np.pi * 2637.0 * t)) * _env(t, 0.01, 0.4) * 0.15
    body = 1.4 * boom + 0.6 * crack + 0.8 * whoosh + shimmer
    return combat.finish(body, PEAK["warp_jump"], 1, 200, limit=1.0)


def drop_out():
    rng = np.random.default_rng(4304)
    t = _t(1.5)
    swell = combat.bandpass(_noise(rng, len(t)), 600.0, 7000.0) * np.clip(t / 0.35, 0.0, 1.0) \
        * np.exp(-np.maximum(t - 0.35, 0.0) / 0.12)
    p = np.clip((t - 0.3) / 0.9, 0.0, 1.0)
    fall_f = 2200.0 * (160.0 / 2200.0) ** p
    fall = _sweep(fall_f, t) * np.where(t < 0.3, 0.0, 1.0) * np.exp(-np.maximum(t - 0.3, 0.0) / 0.5)
    thump = np.sin(2.0 * np.pi * 48.0 * t) * _env(t, 0.003, 0.18, 0.34)
    body = 0.7 * swell + 0.6 * np.tanh(1.5 * fall) + 1.1 * thump
    return combat.finish(body, PEAK["warp_drop_out"], 20, 160)


def abort():
    t = _t(1.1)
    body = np.zeros_like(t)
    for i, (f0, f1) in enumerate(((620.0, 240.0), (465.0, 150.0))):
        t0 = 0.0 + 0.32 * i
        rel = np.clip((t - t0) / 0.55, 0.0, 1.0)
        f = f0 * (f1 / f0) ** rel
        stutter = 0.6 + 0.4 * (np.sin(2.0 * np.pi * 14.0 * t) > 0)
        body += _sweep(f, t) * _env(t, 0.01, 0.28, t0) * stutter
    sub = np.sin(2.0 * np.pi * 60.0 * t) * _env(t, 0.005, 0.25)
    return combat.finish(np.tanh(1.2 * body) + 0.6 * sub, PEAK["warp_abort"], 3, 150)


def _loop_noise(rng, low, high):
    """Noise exactly periodic over the loop, band-limited between low and high Hz in the frequency domain."""
    n = combat.LOOP_SAMPLES
    freqs = np.fft.rfftfreq(n, 1.0 / SR)
    f = np.maximum(freqs, 1.0)
    band = (1.0 / np.sqrt(1.0 + (low / f) ** 4)) / np.sqrt(1.0 + (f / high) ** 4)
    spectrum = (rng.standard_normal(len(f)) + 1j * rng.standard_normal(len(f))) * band
    spectrum[0] = 0.0
    spectrum[-1] = spectrum[-1].real
    noise = np.fft.irfft(spectrum, n)
    return noise / np.std(noise)


def transit():
    """55, 110 and 165 Hz (whole cycles in 2 s) under a 220/221 Hz beat and 400-1,400 Hz air swelling at 0.5 Hz."""
    rng = np.random.default_rng(4305)
    t = np.arange(combat.LOOP_SAMPLES) / SR
    tau = 2.0 * np.pi * t
    drone = np.sin(tau * 55.0) + 0.8 * np.sin(tau * 110.0 + 0.4) + 0.45 * np.sin(tau * 165.0 + 1.3)
    beat = 0.35 * (np.sin(tau * 220.0) + np.sin(tau * 221.0 + 0.7))
    swell = 0.75 + 0.25 * np.sin(tau * 0.5)
    air = _loop_noise(rng, 400.0, 1400.0) * (0.6 + 0.4 * np.sin(tau * 0.5 + 1.0))
    body = np.tanh(0.8 * drone) * swell + beat + 0.3 * air
    body = body * (10.0 ** (-15.0 / 20.0) / np.sqrt(np.mean(body ** 2)))
    peak = np.max(np.abs(body))
    ceiling = 10.0 ** (-4.0 / 20.0)
    return body * (ceiling / peak) if peak > ceiling else body


CUES = {
    "warp_arm": arm,
    "warp_ready": ready,
    "warp_engage": engage,
    "warp_jump": jump,
    "warp_drop_out": drop_out,
    "warp_abort": abort,
    "warp_transit": transit,
}


def verify():
    import soundfile as sf
    failures = 0
    for name, ceiling in CEILING.items():
        path = combat.OUTPUT_DIR / (name + ".ogg")
        data, rate = sf.read(str(path), dtype="float64")
        seconds = len(data) / rate
        peak = 20.0 * np.log10(np.max(np.abs(data)))
        ok = rate == SR and data.ndim == 1 and seconds <= ceiling + 1e-3
        failures += 0 if ok else 1
        print("%-20s %5.3f s (<= %.2f)  peak %6.1f dBFS  %s" % (name, seconds, ceiling, peak,
                                                               "ok" if ok else "FAIL"))
    if failures:
        raise SystemExit(f"{failures} warp cue(s) out of bounds")


def main():
    if "--verify" in sys.argv[1:]:
        verify()
        return
    if shutil.which("ffmpeg") is None:
        raise SystemExit("ffmpeg (with libvorbis) is required on PATH")
    for name in CUES:
        combat.VORBIS_QUALITY[name] = QUALITY
        if name in PEAK:
            combat.PEAK_DBFS[name] = PEAK[name]
    total = 0
    with tempfile.TemporaryDirectory() as workdir:
        for name, render in CUES.items():
            size = combat.encode(name, render(), workdir)
            total += size
            print("%-20s %6d bytes" % (name + ".ogg", size))
    print("total: %d bytes" % total)


if __name__ == "__main__":
    main()
