#!/usr/bin/env python3
"""Renders the flak cannon's sound set (Issue #716, Stage 6): seven short, original, synthesised cues.

Everything is synthesised here, so there are no third-party samples, no recordings and nothing to license. It reuses
the DSP and encoding of scripts/render-combat-sounds.py (numpy, soundfile, ffmpeg with libvorbis, Ogg stream serials
pinned so the bytes are reproducible on one machine); the same requirements apply. Regenerate with

    python3 scripts/render-flak-sounds.py

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/combat/. Each file's duration must stay inside its
CombatCueProfile budget at its lowest pitch (0.9); ClientAssetCompletenessTest reads the real length from the framing.

  flak_fire_light      0.35 s  a sharp, dry autocannon crack: a 1.5 ms broadband snap, a 160 -> 70 Hz thump and a
                               short 1-5 kHz bark, with a brass ring (2.3/3.7 kHz) for the ejected case.
  flak_fire_standard   0.50 s  heavier: the same crack, a 110 -> 48 Hz thump, a longer mid bark and a breech clack
                               at 0.18 s.
  flak_fire_capital    0.90 s  a deep cannon: a 3 ms crack, a 70 -> 32 Hz saturated thump, a low-passed blast roar
                               and a heavy breech slam with a hydraulic hiss at 0.42 s.
  flak_flight          0.60 s  a shell passing: band-passed noise whose centre falls 2.4 kHz -> 700 Hz (Doppler) with
                               a faint 850 -> 500 Hz whistle, swelling to the pass at 0.25 s and fading.
  flak_burst_light     0.60 s  a hard, close pop: a 2 ms crack, a 90 -> 45 Hz punch and a shower of 2-8 kHz fragment
                               ticks.
  flak_burst_standard  0.90 s  a fuller burst: crack, a 70 -> 35 Hz boom, a short low-passed roar and the fragment
                               shower, with two delay taps for space.
  flak_burst_capital   1.50 s  a big airburst: crack, a 55 -> 28 Hz boom with a long decay, a roar whose low-pass sweeps
                               down, a dense fragment shower and three delay taps.

Nobody has listened to these in this environment (it has no sound card); their lengths, levels and mono-ness are
measured, and an owner listening pass is the outstanding check, as for the other ship cues.
"""

import importlib.util
import pathlib
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
_SPEC = importlib.util.spec_from_file_location("combat_sounds", ROOT / "scripts/render-combat-sounds.py")
cs = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(cs)

np = cs.np
SR = cs.SR
OUTPUT = cs.OUTPUT_DIR


def sine(freq, t):
    return np.sin(2.0 * np.pi * freq * t)


def noise(n, seed):
    return np.random.default_rng(seed).standard_normal(n)


def sat(x, drive):
    """tanh saturation, scaled so the loudest sample maps to tanh(drive): weight without clipping."""
    return np.tanh(drive * x / np.max(np.abs(x)))


def thump(t, f_hi, f_lo, tau_f, tau_a):
    return np.sin(cs.sweep_phase(f_lo + (f_hi - f_lo) * np.exp(-t / tau_f))) * cs.exp_env(t, tau_a)


def crack(n, t, seed, tau):
    return cs.highpass(noise(n, seed), 2500.0) * cs.exp_env(t, tau)


def fragments(n, seed, rate, start, end, f_lo, f_hi):
    buf = np.zeros(n)
    rng = np.random.default_rng(seed)
    cs.add_pops(buf, rng, rate, 0.25, start, end, (f_lo, f_hi), (0.002, 0.008), (0.15, 0.6))
    return buf


def fire_light():
    n = cs.n_of(0.35)
    t = cs.times(n)
    bark = cs.bandpass(noise(n, 11), 1000.0, 5000.0) * cs.exp_env(t, 0.03)
    ring = (sine(2300.0, t) + 0.6 * sine(3700.0, t)) * cs.exp_env(t, 0.05, 0.04) * cs.ramp(t, 0.002, 0.04)
    x = 0.6 * crack(n, t, 12, 0.0015) + thump(t, 160.0, 70.0, 0.02, 0.05) + 0.6 * bark + 0.08 * ring
    return cs.finish(sat(x, 1.6), -2.0, 0.3, 40.0)


def fire_standard():
    n = cs.n_of(0.50)
    t = cs.times(n)
    bark = cs.bandpass(noise(n, 21), 600.0, 3500.0) * cs.exp_env(t, 0.06)
    clack = cs.bandpass(noise(n, 22), 800.0, 4500.0) * cs.exp_env(t, 0.01, 0.18) * cs.ramp(t, 0.001, 0.18)
    x = 0.5 * crack(n, t, 23, 0.002) + 1.1 * thump(t, 110.0, 48.0, 0.03, 0.09) + 0.6 * bark + 0.25 * clack
    return cs.finish(sat(x, 1.8), -1.5, 0.3, 60.0)


def fire_capital():
    n = cs.n_of(0.90)
    t = cs.times(n)
    roar = cs.lowpass(noise(n, 31), 900.0) * cs.exp_env(t, 0.16) * cs.ramp(t, 0.004)
    slam = (thump(t - 0.42, 180.0, 90.0, 0.01, 0.05) * cs.ramp(t, 0.001, 0.42))
    hiss = cs.bandpass(noise(n, 32), 3000.0, 9000.0) * cs.ramp(t, 0.01, 0.44) * cs.exp_env(t, 0.12, 0.44)
    x = 0.45 * crack(n, t, 33, 0.003) + 1.4 * thump(t, 70.0, 32.0, 0.05, 0.2) + 0.7 * roar + 0.4 * slam \
        + 0.12 * hiss
    return cs.finish(sat(x, 2.2), -1.0, 0.3, 120.0)


def flight():
    n = cs.n_of(0.60)
    t = cs.times(n)
    swell = np.exp(-((t - 0.25) / 0.12) ** 2)
    centre = 700.0 + 1700.0 / (1.0 + np.exp((t - 0.25) / 0.05))
    air = cs.sweep_filter(noise(n, 41), centre, "bandpass")
    whistle = np.sin(cs.sweep_phase(500.0 + 350.0 / (1.0 + np.exp((t - 0.25) / 0.05))))
    return cs.finish((air + 0.12 * whistle) * swell, -6.0, 5.0, 60.0)


def burst(seed, dur, f_hi, f_lo, tau_boom, roar_tau, roar_cut, frag_rate, taps, peak):
    n = cs.n_of(dur)
    t = cs.times(n)
    roar = cs.lowpass(noise(n, seed), roar_cut) * cs.exp_env(t, roar_tau) * cs.ramp(t, 0.003)
    x = 0.6 * crack(n, t, seed + 1, 0.002) + 1.3 * thump(t, f_hi, f_lo, 0.04, tau_boom) + 0.7 * roar \
        + 0.5 * fragments(n, seed + 2, frag_rate, 0.01, dur * 0.6, 2000.0, 8000.0)
    x = sat(x, 2.0)
    if taps:
        x = cs.add_taps(x, taps, [0.35, 0.22, 0.12][:len(taps)], 1200.0)
    return cs.finish(x, peak, 0.3, dur * 1000.0 * 0.25)


CUES = {
    "flak_fire_light": fire_light,
    "flak_fire_standard": fire_standard,
    "flak_fire_capital": fire_capital,
    "flak_flight": flight,
    "flak_burst_light": lambda: burst(51, 0.60, 90.0, 45.0, 0.07, 0.06, 1500.0, 140.0, [], -2.0),
    "flak_burst_standard": lambda: burst(61, 0.90, 70.0, 35.0, 0.12, 0.12, 1100.0, 180.0, [90.0, 170.0], -1.5),
    "flak_burst_capital": lambda: burst(71, 1.50, 55.0, 28.0, 0.25, 0.25, 800.0, 220.0, [110.0, 230.0, 380.0],
                                        -1.0),
}


def main():
    total = 0
    with tempfile.TemporaryDirectory() as workdir:
        for name, render in CUES.items():
            cs.VORBIS_QUALITY[name] = 0
            pcm = render()
            total += cs.encode(name, pcm, workdir)
            print("%-22s %5.2f s" % (name, len(pcm) / SR))
    print("wrote %d bytes of Issue #716 flak cues to %s" % (total, OUTPUT))


if __name__ == "__main__":
    main()
