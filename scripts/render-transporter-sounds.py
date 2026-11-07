#!/usr/bin/env python3
"""Renders the transporter's sound cues (ADR-0152, plan section 15.1).

Everything is synthesised here, with `scripts/render-combat-sounds.py`'s own filters, envelopes and encoder (reused,
not copied), so there are no third-party samples and the cues sit in the same family as the combat set. It needs
numpy, soundfile and an ffmpeg with libvorbis on PATH:

    python3 scripts/render-transporter-sounds.py            # write the committed files
    python3 scripts/render-transporter-sounds.py --verify   # decode each and print its length and peak

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/combat/, named transporter_<cue>.ogg, the event
`voidcraft:combat.transporter_<cue>` (CombatCue). The duration ceilings below are the plan's:

  console_activate  <= 0.30 s  a two-note glass blip (880 then 1320 Hz) over a soft relay click
  target_select     <= 0.20 s  a bright tick and a short upward chirp
  lock_acquired     <= 0.50 s  an upward major-sixth glass chirp over a sub thump
  energize          <= 0.80 s  a short sub onset, a shimmer spray and a rising overtone
  dematerialize     <= 1.00 s  a rising granular sweep with reversed metallic chimes
  transfer          <= 0.40 s  a tight chirp and a broadband wash
  materialize       <= 1.00 s  descending crystalline chimes and a warm settle
  complete          <= 0.50 s  a soft two-tone completion
  abort             <= 0.70 s  a falling pitch with a soft stutter: a de-energize, never an alarm
  interference      <= 0.60 s  narrow-band static pulses with a slight detune
  involuntary_warning  1.00 s  a pulsing dissonant tremolo, replayed once a second
  emergency_recall  <= 0.90 s  an urgent three-pulse beacon ping and a fast pre-charge
  intruder_alert    <= 1.20 s  a two-tone warning on a perfect fourth, an interval no combat alarm uses
  inhibitor_blocked <= 0.60 s  a low, gated three-note refusal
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
    "transporter_console_activate": 0.30,
    "transporter_target_select": 0.20,
    "transporter_lock_acquired": 0.50,
    "transporter_energize": 0.80,
    "transporter_dematerialize": 1.00,
    "transporter_transfer": 0.40,
    "transporter_materialize": 1.00,
    "transporter_complete": 0.50,
    "transporter_abort": 0.70,
    "transporter_interference": 0.60,
    "transporter_involuntary_warning": 1.00,
    "transporter_emergency_recall": 0.90,
    "transporter_intruder_alert": 1.20,
    "transporter_inhibitor_blocked": 0.60,
}
PEAK = {
    "transporter_console_activate": -8.0,
    "transporter_target_select": -9.0,
    "transporter_lock_acquired": -6.0,
    "transporter_energize": -4.0,
    "transporter_dematerialize": -4.0,
    "transporter_transfer": -4.5,
    "transporter_materialize": -4.0,
    "transporter_complete": -7.0,
    "transporter_abort": -6.0,
    "transporter_interference": -10.0,
    "transporter_involuntary_warning": -5.0,
    "transporter_emergency_recall": -5.0,
    "transporter_intruder_alert": -4.0,
    "transporter_inhibitor_blocked": -8.0,
}
QUALITY = 1


def t_of(seconds):
    return np.arange(int(SR * seconds)) / SR


def tone(t, freq, tau, t0=0.0, phase=0.0):
    """A decaying sine starting at t0."""
    on = t >= t0
    out = np.zeros_like(t)
    local = t[on] - t0
    out[on] = np.sin(2 * np.pi * freq * local + phase) * np.exp(-local / tau)
    return out


def chirp(t, f0, f1, dur, t0=0.0):
    """A sine gliding exponentially from f0 to f1 over dur, silent outside it."""
    out = np.zeros_like(t)
    on = (t >= t0) & (t < t0 + dur)
    local = t[on] - t0
    freq = f0 * (f1 / f0) ** (local / dur)
    phase = 2 * np.pi * np.cumsum(freq) / SR
    window = np.sin(np.pi * local / dur)
    out[on] = np.sin(phase) * window
    return out


def glass(t, freq, tau, t0=0.0):
    """A glassy partial: a tone with two inharmonic overtones."""
    return tone(t, freq, tau, t0) + 0.35 * tone(t, freq * 2.76, tau * 0.6, t0) + 0.15 * tone(t, freq * 5.4,
                                                                                               tau * 0.35, t0)


def shimmer(rng, t, low, high, tau, t0=0.0):
    noise = combat.bandpass(rng.standard_normal(len(t)), low, high)
    env = np.where(t >= t0, np.exp(-(t - t0) / tau), 0.0)
    return noise * env * (0.6 + 0.4 * np.sin(2 * np.pi * 17 * t))


def console_activate():
    t = t_of(0.30)
    rng = np.random.default_rng(1)
    click = combat.highpass(rng.standard_normal(len(t)), 2500) * np.exp(-t / 0.004) * 0.6
    x = glass(t, 880, 0.06) + glass(t, 1320, 0.09, 0.07) + click
    return combat.finish(x, PEAK["transporter_console_activate"], 1, 40)


def target_select():
    t = t_of(0.20)
    rng = np.random.default_rng(2)
    tick = combat.highpass(rng.standard_normal(len(t)), 4000) * np.exp(-t / 0.003)
    x = tick + 0.8 * chirp(t, 1400, 2600, 0.08, 0.01)
    return combat.finish(x, PEAK["transporter_target_select"], 1, 30)


def lock_acquired():
    t = t_of(0.50)
    sub = tone(t, 62, 0.09) * 0.8
    x = sub + glass(t, 660, 0.12, 0.0) + glass(t, 1100, 0.18, 0.09) + 0.5 * chirp(t, 900, 1700, 0.12, 0.02)
    return combat.finish(x, PEAK["transporter_lock_acquired"], 2, 90)


def energize():
    t = t_of(0.80)
    rng = np.random.default_rng(4)
    sub = tone(t, 48, 0.25) * 1.2
    spray = shimmer(rng, t, 3000, 11000, 0.35, 0.03) * 0.7
    rise = 0.6 * chirp(t, 400, 1800, 0.6, 0.05)
    x = sub + spray + rise
    return combat.finish(x, PEAK["transporter_energize"], 2, 120, limit=1.0)


def dematerialize():
    t = t_of(1.00)
    rng = np.random.default_rng(5)
    grains = np.zeros_like(t)
    for start in rng.uniform(0.0, 0.9, 70):
        freq = 1200 + 3800 * start
        grains += tone(t, freq, 0.012, start) * rng.uniform(0.2, 0.6)
    sweep = 0.7 * chirp(t, 300, 2400, 0.95, 0.0)
    reversed_chimes = np.zeros_like(t)
    for freq, at in ((1567, 0.25), (2093, 0.45), (2637, 0.65)):
        chime = glass(t, freq, 0.12, 0.0)[: int(SR * 0.3)][::-1]
        start = int(SR * at)
        reversed_chimes[start:start + len(chime)] += chime[: len(t) - start] * 0.5
    x = grains + sweep + reversed_chimes + shimmer(rng, t, 5000, 12000, 0.6) * 0.3
    return combat.finish(x, PEAK["transporter_dematerialize"], 15, 120, limit=0.8)


def transfer():
    t = t_of(0.40)
    rng = np.random.default_rng(6)
    snap = chirp(t, 3200, 900, 0.06, 0.0)
    wash = combat.lowpass(rng.standard_normal(len(t)), 9000) * np.exp(-t / 0.09) * 0.8
    x = snap + wash + 0.5 * tone(t, 70, 0.08)
    return combat.finish(x, PEAK["transporter_transfer"], 1, 80, limit=1.0)


def materialize():
    t = t_of(1.00)
    rng = np.random.default_rng(7)
    chimes = np.zeros_like(t)
    for freq, at in ((2637, 0.0), (2093, 0.14), (1760, 0.28), (1319, 0.42), (1047, 0.56)):
        chimes += glass(t, freq, 0.22, at) * 0.6
    settle = tone(t, 196, 0.35, 0.5) * 0.6 + tone(t, 294, 0.3, 0.55) * 0.3
    x = chimes + settle + shimmer(rng, t, 4000, 10000, 0.5) * 0.25
    return combat.finish(x, PEAK["transporter_materialize"], 4, 150)


def complete():
    t = t_of(0.50)
    x = glass(t, 784, 0.12) * 0.8 + glass(t, 1175, 0.18, 0.12) * 0.8
    return combat.finish(x, PEAK["transporter_complete"], 2, 120)


def abort():
    t = t_of(0.70)
    fall = chirp(t, 1400, 180, 0.6, 0.0)
    stutter = 0.5 + 0.5 * np.sign(np.sin(2 * np.pi * 14 * t))
    x = fall * (0.4 + 0.6 * stutter * np.exp(-t / 0.3)) + 0.4 * tone(t, 90, 0.2, 0.05)
    return combat.finish(x, PEAK["transporter_abort"], 2, 120)


def interference():
    """Narrow-band static pulses with a slight detune (plan section 15.1): a lock fighting jamming or a scrambler."""
    t = t_of(0.60)
    rng = np.random.default_rng(10)
    x = np.zeros_like(t)
    for index, at in enumerate((0.0, 0.11, 0.19, 0.31, 0.38, 0.47)):
        centre = 2400 + 160 * ((-1) ** index)
        burst = combat.bandpass(rng.standard_normal(len(t)), centre * 0.92, centre * 1.08)
        env = np.where(t >= at, np.exp(-(t - at) / 0.018), 0.0)
        x += burst * env * rng.uniform(0.5, 1.0)
    detuned = 0.25 * (tone(t, 1180, 0.35) + tone(t, 1193, 0.35))
    return combat.finish(x + detuned * np.exp(-t / 0.4), PEAK["transporter_interference"], 1, 60)


def involuntary_warning():
    """A pulsing dissonant tremolo (plan section 15.1): a minor second beating under an 8 Hz pulse, its ends faded so
    the server's once-a-second replay runs on without a click."""
    t = t_of(1.00)
    pulse = 0.5 + 0.5 * np.sign(np.sin(2 * np.pi * 8 * t))
    body = tone(t, 440, 10.0) + tone(t, 466.2, 10.0) + 0.5 * tone(t, 880, 10.0) + 0.35 * tone(t, 932.3, 10.0)
    fade = np.minimum(1.0, np.minimum(t / 0.02, (1.0 - t) / 0.02))
    return combat.finish(body * (0.35 + 0.65 * pulse) * fade, PEAK["transporter_involuntary_warning"], 2, 20)


def emergency_recall():
    """Three urgent beacon pings at 1760 Hz, 120 ms apart, then a fast pre-charge rising 200 Hz to 900 Hz (plan section
    15.1): an emergency extraction energizing."""
    t = t_of(0.90)
    pings = sum(glass(t, 1760, 0.05, at) for at in (0.0, 0.12, 0.24))
    charge = chirp(t, 200, 900, 0.5, 0.34) * np.where(t >= 0.34, np.minimum(1.0, (t - 0.34) / 0.3), 0.0)
    return combat.finish(0.7 * pings + 0.6 * charge, PEAK["transporter_emergency_recall"], 1, 60)


def intruder_alert():
    """A two-tone warning, 740 Hz and 988 Hz (a perfect fourth) alternating four times (plan section 15.1)."""
    t = t_of(1.20)
    x = np.zeros_like(t)
    for index in range(4):
        at = index * 0.3
        freq = 740 if index % 2 == 0 else 988
        gate = np.where((t >= at) & (t < at + 0.26), 1.0, 0.0)
        x += gate * (np.sin(2 * np.pi * freq * t) + 0.3 * np.sin(2 * np.pi * 2 * freq * t))
    return combat.finish(combat.lowpass(x, 4000), PEAK["transporter_intruder_alert"], 3, 40)


def inhibitor_blocked():
    """A low gated three-note refusal, 330, 277 and 220 Hz, each note gated at 24 Hz (plan section 15.1)."""
    t = t_of(0.60)
    x = np.zeros_like(t)
    gate = 0.5 + 0.5 * np.sign(np.sin(2 * np.pi * 24 * t))
    for index, freq in enumerate((330, 277, 220)):
        at = index * 0.18
        x += np.where((t >= at) & (t < at + 0.16), 1.0, 0.0) * (np.sin(2 * np.pi * freq * t)
                                                                 + 0.4 * np.sin(2 * np.pi * 2 * freq * t))
    return combat.finish(x * (0.4 + 0.6 * gate), PEAK["transporter_inhibitor_blocked"], 2, 40)


CUES = {
    "transporter_console_activate": console_activate,
    "transporter_target_select": target_select,
    "transporter_lock_acquired": lock_acquired,
    "transporter_energize": energize,
    "transporter_dematerialize": dematerialize,
    "transporter_transfer": transfer,
    "transporter_materialize": materialize,
    "transporter_complete": complete,
    "transporter_abort": abort,
    "transporter_interference": interference,
    "transporter_involuntary_warning": involuntary_warning,
    "transporter_emergency_recall": emergency_recall,
    "transporter_intruder_alert": intruder_alert,
    "transporter_inhibitor_blocked": inhibitor_blocked,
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
        print("%-32s %5.3f s (<= %.2f)  peak %6.1f dBFS  %s" % (name, seconds, ceiling, peak,
                                                               "ok" if ok else "FAIL"))
    if failures:
        raise SystemExit(f"{failures} transporter cue(s) out of bounds")


def main():
    if "--verify" in sys.argv[1:]:
        verify()
        return
    if shutil.which("ffmpeg") is None:
        raise SystemExit("ffmpeg (with libvorbis) is required on PATH")
    for name in CUES:
        combat.VORBIS_QUALITY[name] = QUALITY
        combat.PEAK_DBFS[name] = PEAK[name]
    total = 0
    with tempfile.TemporaryDirectory() as workdir:
        for name, render in CUES.items():
            size = combat.encode(name, render(), workdir)
            total += size
            print("%-32s %6d bytes" % (name + ".ogg", size))
    print("total: %d bytes" % total)


if __name__ == "__main__":
    main()
