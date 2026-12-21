#!/usr/bin/env python3
"""Renders the collision cues (Issue #684, master plan section 12.4).

Everything is synthesised here, with `scripts/render-combat-sounds.py`'s own filters, envelopes and encoder (reused,
not copied), so there are no third-party samples. It needs numpy, soundfile and an ffmpeg with libvorbis on PATH:

    python3 scripts/render-collision-sounds.py            # write the committed files
    python3 scripts/render-collision-sounds.py --verify   # decode each and print its length and peak
    python3 scripts/render-collision-sounds.py --only collision_bump,collision_scrape_loop

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/combat/, named collision_<cue>.ogg, the event
`voidcraft:combat.collision_<cue>` (CombatCue). Each ceiling below is what CombatCueProfile's duration was sized for
at pitch 0.6, the lowest a material and a structure-borne listener play it:

  bump              <= 0.35 s  a dull knock through plating: a low thump and a short metallic ring
  impact_moderate   <= 0.80 s  a metal impact: a thump, a clang of inharmonic partials and grit
  impact_heavy      <= 1.40 s  a deep slam: a sub hit, a long ring of plating and a rattle
  impact_severe     <= 2.40 s  a huge impact: a sub boom, a chorus of rings and a long debris tail
  crush             <= 1.60 s  structure tearing: crackling noise bursts and falling groans
  scrape_start      <= 0.40 s  metal biting onto a surface: a hard onset into grind
  scrape_loop        = 2.000 s a seamless grinding loop: banded noise with a slip-stick judder
  scrape_end        <= 0.60 s  the grind letting go: a squeal falling away
  shield_crackle    <= 0.90 s  energy crackle: sparse sharp pops over a falling buzz
  field_thrum       <= 1.00 s  a low electric thrum: 55 Hz and its harmonics, swelling and dying
  rock_break        <= 0.75 s  stone splitting, grit and rubble falling
  machine_break     <= 0.75 s  fasteners popping in sequence over a seizing rotor
  flyby             <= 0.48 s  a short vortex whistle, pitched at runtime by the fragment
  gear_failure      <= 1.20 s  a strut buckles, then its fasteners shear
  landing_thud      <= 1.20 s  a hull coming down: a deep thud with soil and a short settle

The scrape loop is built as render-combat-sounds.py's tractor_loop is: exactly LOOP_SAMPLES long, every component a
whole number of cycles in it, no fades, so it wraps without a click.
"""
import importlib.util
import math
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
    "collision_bump": 0.35,
    "collision_impact_moderate": 0.80,
    "collision_impact_heavy": 1.40,
    "collision_impact_severe": 2.40,
    "collision_crush": 1.60,
    "collision_scrape_start": 0.40,
    "collision_scrape_loop": 2.00,
    "collision_scrape_end": 0.60,
    "collision_shield_crackle": 0.90,
    "collision_field_thrum": 1.00,
    "collision_landing_thud": 1.20,
    "collision_gear_failure": 1.20,
    "collision_rock_break": 0.75,
    "collision_machine_break": 0.75,
    "collision_flyby": 0.48,
}
PEAK = {
    "collision_bump": -6.0,
    "collision_impact_moderate": -4.0,
    "collision_impact_heavy": -2.5,
    "collision_impact_severe": -1.5,
    "collision_crush": -3.0,
    "collision_scrape_start": -5.0,
    "collision_scrape_end": -6.0,
    "collision_shield_crackle": -5.0,
    "collision_field_thrum": -5.0,
    "collision_landing_thud": -2.0,
    "collision_gear_failure": -2.0,
    "collision_rock_break": -4.0,
    "collision_machine_break": -4.0,
    "collision_flyby": -5.0,
}
QUALITY = 0
LOOP_SAMPLES = 2 * SR


def t_of(seconds):
    return np.arange(int(SR * seconds)) / SR


def tone(t, freq, tau, t0=0.0, phase=0.0):
    """A decaying sine starting at t0."""
    on = t >= t0
    out = np.zeros_like(t)
    local = t[on] - t0
    out[on] = np.sin(2 * np.pi * freq * local + phase) * np.exp(-local / tau)
    return out


def drop(t, f0, f1, tau, decay, t0=0.0):
    """A sine whose pitch falls from f0 to f1 with time constant tau, decaying with `decay`."""
    on = t >= t0
    out = np.zeros_like(t)
    local = t[on] - t0
    freq = f1 + (f0 - f1) * np.exp(-local / tau)
    out[on] = np.sin(2 * np.pi * np.cumsum(freq) / SR) * np.exp(-local / decay)
    return out


def plate(t, base, tau, t0=0.0, partials=(1.0, 2.32, 3.91, 5.4, 7.13)):
    """A struck metal plate: inharmonic partials, the higher dying faster."""
    out = np.zeros_like(t)
    for k, ratio in enumerate(partials):
        out += tone(t, base * ratio, tau / (1 + 0.7 * k), t0, phase=0.4 * k) / (1 + 0.6 * k)
    return out


def grit(rng, t, low, high, tau, t0=0.0):
    noise = combat.bandpass(rng.standard_normal(len(t)), low, high)
    return noise * np.where(t >= t0, np.exp(-(t - t0) / tau), 0.0)


def bump():
    t = t_of(0.35)
    rng = np.random.default_rng(6841)
    x = 1.2 * drop(t, 120, 55, 0.03, 0.07) + 0.35 * plate(t, 310, 0.08) + 0.4 * grit(rng, t, 300, 2500, 0.02)
    return combat.finish(x, PEAK["collision_bump"], 1, 60)


def impact_moderate():
    t = t_of(0.80)
    rng = np.random.default_rng(6842)
    x = (1.4 * drop(t, 110, 45, 0.04, 0.16) + 0.6 * plate(t, 190, 0.3) + 0.4 * plate(t, 263, 0.22, 0.01)
         + 0.7 * grit(rng, t, 800, 6000, 0.05))
    return combat.finish(x, PEAK["collision_impact_moderate"], 1, 160, limit=1.0)


def impact_heavy():
    t = t_of(1.40)
    rng = np.random.default_rng(6843)
    rattle = np.zeros_like(t)
    combat.add_pops(rattle, rng, 120, 0.25, 0.04, 1.1, (600, 3500), (0.004, 0.02), (0.05, 0.3))
    x = (1.8 * drop(t, 90, 32, 0.06, 0.35) + 0.7 * plate(t, 118, 0.6) + 0.5 * plate(t, 171, 0.5, 0.015)
         + 0.8 * grit(rng, t, 300, 4500, 0.12) + rattle)
    return combat.finish(x, PEAK["collision_impact_heavy"], 1, 300, limit=1.2)


def impact_severe():
    t = t_of(2.40)
    rng = np.random.default_rng(6844)
    debris = np.zeros_like(t)
    combat.add_pops(debris, rng, 90, 0.7, 0.1, 2.1, (300, 2800), (0.006, 0.03), (0.05, 0.35))
    rings = plate(t, 84, 1.1) + 0.7 * plate(t, 127, 0.9, 0.02) + 0.5 * plate(t, 203, 0.7, 0.05)
    x = (2.2 * drop(t, 70, 24, 0.1, 0.8) + 0.6 * rings + 1.0 * grit(rng, t, 150, 3500, 0.3)
         + 0.6 * combat.lowpass(rng.standard_normal(len(t)), 300) * np.exp(-t / 0.9) + debris)
    return combat.finish(x, PEAK["collision_impact_severe"], 2, 600, limit=1.3)


def crush():
    t = t_of(1.60)
    rng = np.random.default_rng(6845)
    bursts = np.zeros_like(t)
    for start in np.sort(rng.uniform(0.0, 1.2, 26)):
        length = rng.uniform(0.02, 0.08)
        on = (t >= start) & (t < start + length)
        local = t[on] - start
        bursts[on] += rng.standard_normal(on.sum()) * np.sin(np.pi * local / length) * rng.uniform(0.3, 1.0)
    bursts = combat.bandpass(bursts, 400, 5000)
    groans = drop(t, 210, 80, 0.5, 0.6, 0.05) * 0.7 + drop(t, 160, 60, 0.6, 0.7, 0.35) * 0.5
    x = bursts + groans + 0.8 * drop(t, 80, 35, 0.05, 0.25)
    return combat.finish(x, PEAK["collision_crush"], 2, 300, limit=1.1)


def _grind(rng, n, judder_hz):
    """Periodic banded noise over n samples with a slip-stick judder of a whole number of cycles."""
    freqs = np.fft.rfftfreq(n, 1.0 / SR)
    f = np.maximum(freqs, 1.0)
    band = (1.0 / np.sqrt(1.0 + (500.0 / f) ** 4)) / np.sqrt(1.0 + (f / 3800.0) ** 4)
    spectrum = (rng.standard_normal(len(f)) + 1j * rng.standard_normal(len(f))) * band
    spectrum[0] = 0.0
    spectrum[-1] = spectrum[-1].real
    noise = np.fft.irfft(spectrum, n)
    noise /= np.std(noise)
    t = np.arange(n) / SR
    tau = 2.0 * np.pi * t
    judder = 0.6 + 0.4 * np.abs(np.sin(tau * judder_hz / 2))
    squeal = 0.25 * np.sin(tau * 1150.0) * (0.5 + 0.5 * np.sin(tau * 3.0))
    return noise * judder + squeal


def scrape_start():
    t = t_of(0.40)
    rng = np.random.default_rng(6846)
    x = 0.8 * drop(t, 140, 70, 0.02, 0.06) + _grind(rng, len(t), 18.0) * np.clip(t / 0.05, 0.0, 1.0) * 0.6
    return combat.finish(x, PEAK["collision_scrape_start"], 1, 120)


def scrape_loop():
    """Exactly periodic over LOOP_SAMPLES: 18 Hz judder (36 cycles), 1150 Hz and 3 Hz whole cycles in 2 s."""
    rng = np.random.default_rng(6847)
    body = _grind(rng, LOOP_SAMPLES, 18.0)
    body = np.tanh(0.6 * body) / 0.6
    body *= 10.0 ** (-14.0 / 20.0) / np.sqrt(np.mean(body ** 2))
    peak = np.max(np.abs(body))
    ceiling = 10.0 ** (-4.0 / 20.0)
    if peak > ceiling:
        body *= ceiling / peak
    return body


def scrape_end():
    t = t_of(0.60)
    rng = np.random.default_rng(6848)
    fade = np.exp(-t / 0.15)
    x = _grind(rng, len(t), 14.0) * fade * 0.5 + 0.5 * drop(t, 1400, 700, 0.2, 0.25)
    return combat.finish(x, PEAK["collision_scrape_end"], 2, 200)


def shield_crackle():
    t = t_of(0.90)
    rng = np.random.default_rng(6849)
    pops = np.zeros_like(t)
    combat.add_pops(pops, rng, 160, 0.3, 0.0, 0.8, (1800, 7000), (0.0015, 0.006), (0.2, 1.0))
    buzz = np.sin(2 * np.pi * np.cumsum(220 - 120 * t) / SR)
    buzz = np.sign(buzz) * np.abs(buzz) ** 0.4 * np.exp(-t / 0.35) * 0.3
    x = pops + combat.lowpass(buzz, 3000)
    return combat.finish(x, PEAK["collision_shield_crackle"], 1, 200)


def field_thrum():
    t = t_of(1.00)
    swell = np.sin(np.pi * np.clip(t / 0.95, 0.0, 1.0)) ** 0.7
    tau = 2 * np.pi * t
    hum = np.sin(tau * 55) + 0.6 * np.sin(tau * 110 + 0.3) + 0.35 * np.sin(tau * 165 + 0.9) + 0.2 * np.sin(
        tau * 220 + 1.7)
    x = np.tanh(1.2 * hum) * swell * (0.8 + 0.2 * np.sin(tau * 9))
    return combat.finish(x, PEAK["collision_field_thrum"], 10, 150)


def rock_break():
    t = t_of(0.75)
    rng = np.random.default_rng(6431)
    x = grit(rng, t, 145, 2800, 0.036) + 1.1 * drop(t, 160, 54, 0.018, 0.11)
    combat.add_pops(x, rng, 95, 0.22, 0.02, 0.64, (130, 1300), (0.007, 0.048), (0.17, 0.62))
    return combat.finish(x, PEAK["collision_rock_break"], 1, 110, limit=1.0)


def machine_break():
    t = t_of(0.75)
    rng = np.random.default_rng(6432)
    x = drop(t, 680, 82, 0.16, 0.22) + 0.4 * drop(t, 1350, 156, 0.16, 0.2)
    for onset, frequency in ((0, 230), (0.042, 490), (0.074, 1050), (0.175, 290), (0.32, 490)):
        x += 0.7 * plate(t, frequency, 0.10, onset) + grit(rng, t, 900, 5100, 0.016, onset)
    return combat.finish(x, PEAK["collision_machine_break"], 1, 110, limit=1.0)


def flyby():
    t = t_of(0.48)
    rng = np.random.default_rng(6433)
    x = combat.bandpass(rng.standard_normal(len(t)), 580, 3800)
    x += 0.16 * np.sin(2 * np.pi * 1380 * t + 0.55 * np.sin(2 * np.pi * 43 * t))
    return combat.finish(x * np.sin(np.pi * t / 0.48) ** 2, PEAK["collision_flyby"], 2, 35)


def gear_failure():
    t = t_of(1.20)
    rng = np.random.default_rng(6851)
    x = drop(t, 340, 65, 0.095, 0.24) + 0.5 * plate(t, 145, 0.23)
    for onset, base in ((0.08, 715), (0.115, 530), (0.27, 380)):
        x += 0.6 * plate(t, base, 0.12, onset) + grit(rng, t, 800, 6800, 0.024, onset)
    x += drop(t, 115, 39, 0.055, 0.2, 0.3)
    return combat.finish(x, PEAK["collision_gear_failure"], 1, 300, limit=1.0)


def landing_thud():
    t = t_of(1.20)
    rng = np.random.default_rng(6850)
    soil = combat.lowpass(rng.standard_normal(len(t)), 900) * np.exp(-t / 0.18)
    settle = np.zeros_like(t)
    combat.add_pops(settle, rng, 40, 0.3, 0.12, 0.9, (200, 1200), (0.008, 0.03), (0.05, 0.2))
    x = 2.0 * drop(t, 75, 28, 0.05, 0.4) + 0.8 * soil + 0.25 * plate(t, 96, 0.4) + settle
    return combat.finish(x, PEAK["collision_landing_thud"], 1, 300, limit=1.0)


CUES = {
    "collision_bump": bump,
    "collision_impact_moderate": impact_moderate,
    "collision_impact_heavy": impact_heavy,
    "collision_impact_severe": impact_severe,
    "collision_crush": crush,
    "collision_scrape_start": scrape_start,
    "collision_scrape_loop": scrape_loop,
    "collision_scrape_end": scrape_end,
    "collision_shield_crackle": shield_crackle,
    "collision_field_thrum": field_thrum,
    "collision_landing_thud": landing_thud,
    "collision_gear_failure": gear_failure,
    "collision_rock_break": rock_break,
    "collision_machine_break": machine_break,
    "collision_flyby": flyby,
}


def verify():
    import soundfile as sf
    failures = 0
    for name, ceiling in CEILING.items():
        path = combat.OUTPUT_DIR / (name + ".ogg")
        data, rate = sf.read(str(path), dtype="float64")
        seconds = len(data) / rate
        peak = 20.0 * math.log10(np.max(np.abs(data)))
        ok = rate == SR and data.ndim == 1 and seconds <= ceiling + 1e-3
        failures += 0 if ok else 1
        print("%-30s %5.3f s (<= %.2f)  peak %6.1f dBFS  %s" % (name, seconds, ceiling, peak, "ok" if ok else "FAIL"))
    if failures:
        raise SystemExit(f"{failures} collision cue(s) out of bounds")


def main():
    if "--verify" in sys.argv[1:]:
        verify()
        return
    if shutil.which("ffmpeg") is None:
        raise SystemExit("ffmpeg (with libvorbis) is required on PATH")
    only = None
    if "--only" in sys.argv[1:]:
        only = set(sys.argv[sys.argv.index("--only") + 1].split(","))
    for name in CUES:
        combat.VORBIS_QUALITY[name] = QUALITY
        if name in PEAK:
            combat.PEAK_DBFS[name] = PEAK[name]
    total = 0
    with tempfile.TemporaryDirectory() as workdir:
        for name, render in CUES.items():
            if only is not None and name not in only:
                continue
            size = combat.encode(name, render(), workdir)
            total += size
            print("%-30s %6d bytes" % (name + ".ogg", size))
    print("total %d bytes" % total)


if __name__ == "__main__":
    main()
