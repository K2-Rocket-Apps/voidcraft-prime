#!/usr/bin/env python3
"""Renders ADR-0149's handheld phaser sound set: fourteen short, original, synthesised cues.

Everything is synthesised here, so there are no third-party samples, no recordings and nothing to license. It reuses
the DSP and encoding of scripts/render-combat-sounds.py (numpy, soundfile, ffmpeg with libvorbis, Ogg stream serials
pinned so the bytes are reproducible on one machine); the same requirements apply. Regenerate with

    python3 scripts/render-personal-weapon-sounds.py

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/combat/. Each file's duration must stay inside its
CombatCueProfile budget at its lowest pitch; ClientAssetCompletenessTest reads the real length from the Ogg framing.

  phaser_pistol_discharge  0.35 s  a bright descending phaser "zip": a 2.6 kHz -> 0.9 kHz sweep with a 70 Hz warble,
                                   a 4 kHz+ noise click, and a short 220 Hz body. Played at pitch 1.18 (low), 1.0
                                   (standard) and 0.82 (maximum), so output is heard as well as seen.
  phaser_rifle_discharge   0.50 s  deeper and heavier: a 1.7 kHz -> 0.42 kHz sweep doubled a few cents apart, a 55 Hz
                                   warble, a 110 Hz thump and a longer tail.
  phaser_stun_discharge    0.40 s  electric, not explosive: stacked 880/1320/1760 Hz partials chopped at 120 Hz with a
                                   crackle of high pops and a rising tail.
  phaser_cutting           0.55 s  one torch pulse: band-passed sizzle with a 330 Hz hum at 33 Hz; soft edges so two
                                   pulses a second overlap into a continuous cut.
  phaser_impact_body       0.25 s  a dull 140 -> 70 Hz thump under a short sizzle.
  phaser_impact_stun       0.35 s  a crackle of pops round a fading 1.8 kHz ring.
  phaser_impact_surface    0.30 s  a metallic ping (inharmonic 1.2/2.9/4.7 kHz) with a hiss of molten spatter.
  phaser_equip             0.40 s  a mechanical click, then a power-up whine rising 400 -> 1400 Hz.
  phaser_setting           0.12 s  a detent tick and a short 1.6 kHz confirmation blip.
  phaser_cell_swap         0.80 s  a release clack, a slide, a seating clunk at 0.45 s and a rising charge chirp.
  phaser_empty             0.15 s  a dry click and a low fizzle.
  phaser_overheat          1.00 s  two 2.2 kHz alarm blips over a decaying vent hiss.
  phaser_low_energy        0.30 s  two short descending blips.
  armory_dock              0.50 s  a magnetic clamp clunk and a charging hum chirp.

Nobody has listened to these in this environment (it has no sound card); their lengths, levels and mono-ness are
measured, and an owner listening pass is the outstanding check, as for the ship cues.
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


def pistol():
    n = cs.n_of(0.35)
    t = cs.times(n)
    freq = 900.0 + 1700.0 * np.exp(-t / 0.06)
    zap = np.sin(cs.sweep_phase(freq) + 1.2 * sine(70.0, t)) * cs.exp_env(t, 0.09)
    click = cs.highpass(noise(n, 1), 4000.0) * cs.exp_env(t, 0.012)
    body = sine(220.0, t) * cs.exp_env(t, 0.035)
    return cs.finish(zap + 0.35 * click + 0.5 * body, -2.0, 1.5, 40.0)


def rifle():
    n = cs.n_of(0.50)
    t = cs.times(n)
    freq = 420.0 + 1280.0 * np.exp(-t / 0.09)
    a = np.sin(cs.sweep_phase(freq) + 1.4 * sine(55.0, t))
    b = np.sin(cs.sweep_phase(freq * 1.006) + 1.4 * sine(57.0, t))
    zap = (a + b) * 0.5 * cs.exp_env(t, 0.14)
    thump = np.sin(cs.sweep_phase(110.0 * (1.0 + 0.6 * np.exp(-t / 0.03)))) * cs.exp_env(t, 0.07)
    click = cs.highpass(noise(n, 2), 3000.0) * cs.exp_env(t, 0.02)
    return cs.finish(zap + 0.8 * thump + 0.3 * click, -1.5, 1.5, 60.0)


def stun():
    n = cs.n_of(0.40)
    t = cs.times(n)
    chop = 0.5 + 0.5 * np.sign(sine(120.0, t))
    tone = (sine(880.0, t) + 0.6 * sine(1320.0, t) + 0.4 * sine(1760.0, t)) * chop
    rise = np.sin(cs.sweep_phase(1200.0 + 1600.0 * t / 0.4)) * cs.ramp(t, 0.1, 0.2) * cs.exp_env(t, 0.08, 0.25)
    buf = np.zeros(n)
    cs.add_pops(buf, np.random.default_rng(3), 260.0, 0.15, 0.0, 0.38, (2500.0, 9000.0), (0.0006, 0.002),
                (0.2, 0.6))
    return cs.finish(tone * cs.exp_env(t, 0.12) + 0.5 * rise + buf, -3.0, 2.0, 50.0)


def cutting():
    n = cs.n_of(0.55)
    t = cs.times(n)
    sizzle = cs.bandpass(noise(n, 4), 1500.0, 7000.0) * (0.7 + 0.3 * sine(17.0, t))
    hum = sine(330.0, t) * (0.6 + 0.4 * sine(33.0, t)) + 0.4 * sine(660.0, t)
    env = cs.ramp(t, 0.06) * (1.0 - cs.ramp(t, 0.12, 0.43))
    return cs.finish((0.8 * sizzle + 0.6 * hum) * env, -4.0, 5.0, 30.0, limit=1.0)


def impact_body():
    n = cs.n_of(0.25)
    t = cs.times(n)
    thump = np.sin(cs.sweep_phase(70.0 + 70.0 * np.exp(-t / 0.03))) * cs.exp_env(t, 0.06)
    sizzle = cs.bandpass(noise(n, 5), 2000.0, 8000.0) * cs.exp_env(t, 0.05)
    return cs.finish(thump + 0.35 * sizzle, -3.0, 1.0, 40.0)


def impact_stun():
    n = cs.n_of(0.35)
    t = cs.times(n)
    ring = sine(1800.0, t) * cs.exp_env(t, 0.08)
    buf = np.zeros(n)
    cs.add_pops(buf, np.random.default_rng(6), 400.0, 0.08, 0.0, 0.3, (2000.0, 10000.0), (0.0005, 0.0018),
                (0.2, 0.7))
    return cs.finish(0.6 * ring + buf, -4.0, 1.0, 50.0)


def impact_surface():
    n = cs.n_of(0.30)
    t = cs.times(n)
    ping = (sine(1200.0, t) * cs.exp_env(t, 0.06) + 0.6 * sine(2900.0, t) * cs.exp_env(t, 0.04)
            + 0.4 * sine(4700.0, t) * cs.exp_env(t, 0.03))
    hiss = cs.bandpass(noise(n, 7), 3000.0, 11000.0) * cs.exp_env(t, 0.09)
    buf = np.zeros(n)
    cs.add_pops(buf, np.random.default_rng(8), 120.0, 0.1, 0.02, 0.25, (3000.0, 9000.0), (0.0005, 0.0015),
                (0.1, 0.4))
    return cs.finish(ping + 0.4 * hiss + buf, -4.0, 1.0, 40.0)


def equip():
    n = cs.n_of(0.40)
    t = cs.times(n)
    click = cs.highpass(noise(n, 9), 2500.0) * cs.exp_env(t, 0.006)
    whine = np.sin(cs.sweep_phase(400.0 + 1000.0 * cs.ramp(t, 0.3, 0.05))) * cs.ramp(t, 0.05, 0.04) \
        * (1.0 - cs.ramp(t, 0.1, 0.28))
    return cs.finish(0.8 * click + 0.35 * whine, -6.0, 0.5, 40.0)


def setting():
    n = cs.n_of(0.12)
    t = cs.times(n)
    tick = cs.highpass(noise(n, 10), 3000.0) * cs.exp_env(t, 0.003)
    blip = sine(1600.0, t) * cs.ramp(t, 0.005, 0.03) * cs.exp_env(t, 0.03, 0.03)
    return cs.finish(tick + 0.5 * blip, -8.0, 0.5, 20.0)


def cell_swap():
    n = cs.n_of(0.80)
    t = cs.times(n)
    release = cs.bandpass(noise(n, 11), 800.0, 6000.0) * cs.exp_env(t, 0.01)
    slide = cs.bandpass(noise(n, 12), 1500.0, 5000.0) * cs.ramp(t, 0.05, 0.1) * (1.0 - cs.ramp(t, 0.05, 0.35))
    seat = (np.sin(cs.sweep_phase(160.0 + 120.0 * np.exp(-np.maximum(t - 0.45, 0) / 0.02)))
            * cs.exp_env(t, 0.05, 0.45))
    seat_click = cs.highpass(noise(n, 13), 2000.0) * cs.exp_env(t, 0.008, 0.45)
    chirp = np.sin(cs.sweep_phase(600.0 + 1800.0 * cs.ramp(t, 0.2, 0.55))) * cs.ramp(t, 0.03, 0.55) \
        * (1.0 - cs.ramp(t, 0.06, 0.72))
    return cs.finish(0.7 * release + 0.25 * slide + 0.8 * seat + 0.6 * seat_click + 0.3 * chirp, -5.0, 0.5, 30.0)


def empty():
    n = cs.n_of(0.15)
    t = cs.times(n)
    click = cs.highpass(noise(n, 14), 2000.0) * cs.exp_env(t, 0.004)
    fizzle = cs.lowpass(noise(n, 15), 600.0) * cs.exp_env(t, 0.03, 0.01)
    return cs.finish(click + 0.4 * fizzle, -7.0, 0.5, 20.0)


def overheat():
    n = cs.n_of(1.00)
    t = cs.times(n)
    beeps = sine(2200.0, t) * ((cs.ramp(t, 0.005) - cs.ramp(t, 0.005, 0.09))
                               + (cs.ramp(t, 0.005, 0.16) - cs.ramp(t, 0.005, 0.25)))
    hiss = cs.bandpass(noise(n, 16), 2500.0, 12000.0) * cs.ramp(t, 0.05, 0.1) * cs.exp_env(t, 0.3, 0.15)
    return cs.finish(0.5 * beeps + hiss, -5.0, 1.0, 80.0, limit=0.8)


def low_energy():
    n = cs.n_of(0.30)
    t = cs.times(n)
    first = sine(1500.0, t) * (cs.ramp(t, 0.005) - cs.ramp(t, 0.005, 0.08))
    second = sine(1100.0, t) * (cs.ramp(t, 0.005, 0.13) - cs.ramp(t, 0.005, 0.22))
    return cs.finish(first + second, -9.0, 0.5, 30.0)


def armory_dock():
    n = cs.n_of(0.50)
    t = cs.times(n)
    clunk = np.sin(cs.sweep_phase(90.0 + 90.0 * np.exp(-t / 0.02))) * cs.exp_env(t, 0.05)
    clamp = cs.bandpass(noise(n, 17), 600.0, 4000.0) * cs.exp_env(t, 0.015)
    hum = (sine(240.0, t) + 0.5 * sine(480.0, t)) * cs.ramp(t, 0.04, 0.08) * (1.0 - cs.ramp(t, 0.15, 0.3))
    chirp = np.sin(cs.sweep_phase(700.0 + 900.0 * cs.ramp(t, 0.15, 0.2))) * cs.ramp(t, 0.02, 0.2) \
        * (1.0 - cs.ramp(t, 0.06, 0.38))
    return cs.finish(clunk + 0.5 * clamp + 0.3 * hum + 0.25 * chirp, -5.0, 0.5, 40.0)


CUES = {
    "phaser_pistol_discharge": pistol,
    "phaser_rifle_discharge": rifle,
    "phaser_stun_discharge": stun,
    "phaser_cutting": cutting,
    "phaser_impact_body": impact_body,
    "phaser_impact_stun": impact_stun,
    "phaser_impact_surface": impact_surface,
    "phaser_equip": equip,
    "phaser_setting": setting,
    "phaser_cell_swap": cell_swap,
    "phaser_empty": empty,
    "phaser_overheat": overheat,
    "phaser_low_energy": low_energy,
    "armory_dock": armory_dock,
}


def main():
    total = 0
    with tempfile.TemporaryDirectory() as workdir:
        for name, render in CUES.items():
            cs.VORBIS_QUALITY[name] = 1
            pcm = render()
            total += cs.encode(name, pcm, workdir)
            print("%-26s %5.2f s" % (name, len(pcm) / SR))
    print("wrote %d bytes of ADR-0149 cues to %s" % (total, OUTPUT))


if __name__ == "__main__":
    main()
