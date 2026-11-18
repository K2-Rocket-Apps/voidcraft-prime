#!/usr/bin/env python3
"""Builds the combat cues that are layered from CC0 recordings rather than synthesised.

The owner judged the synthesised flak, phaser, beam and Nullstar sounds by ear and asked for sounds built from real
recordings. Every source below is CC0; docs/audio-sources.md records each pack's page, author and the files used.
The recordings are not committed: download the packs listed there into one directory, laid out as

    <sources>/oga-electricity/*.wav         Electricity Game Sound Pack (faxcorp)
    <sources>/kenney-scifi/Audio/*.ogg      Sci-Fi Sounds 1.0 (Kenney)
    <sources>/rd-bang/*.ogg                 25 CC0 bang / firework SFX (rubberduck)
    <sources>/rd-scifi/*.ogg                50 CC0 Sci-Fi SFX (rubberduck)
    <sources>/rd-metal/*.ogg                100 CC0 metal and wood SFX (rubberduck)
    <sources>/rd-loops/*.ogg                30 CC0 SFX loops (rubberduck)
    <sources>/oga-mechanical/*.wav          Mechanical Sounds
    <sources>/rd-100/*.ogg                  100 CC0 SFX (rubberduck)

and run (numpy, scipy and an ffmpeg with libvorbis on PATH):

    python3 scripts/render-recorded-sounds.py <sources>            # write the committed files
    python3 scripts/render-recorded-sounds.py <sources> --only flak_fire_light,nullstar_detonation

Output: mono 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/combat/. Mono because Minecraft only attenuates and
pans a mono sample. Each cue's length is fixed here and must stay inside CombatCueProfile's duration budget, which
ClientAssetCompletenessTest checks. The mixes were balanced by measurement; the owner's listening is the acceptance.
"""
import subprocess
import sys
from pathlib import Path

import numpy as np
from scipy import signal

SR = 44100
OUT = Path(__file__).resolve().parent.parent / "modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/combat"
E, K, B, SF, M, LO, ME, X100 = ("oga-electricity/", "kenney-scifi/Audio/", "rd-bang/", "rd-scifi/", "rd-metal/",
                                "rd-loops/", "oga-mechanical/", "rd-100/")
_cache = {}
SOURCES = None


def n_of(seconds):
    return int(seconds * SR)


def S(path):
    """One source recording, mono at the output rate, peak 1."""
    if path not in _cache:
        raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(SOURCES / path), "-ac", "1", "-ar", str(SR), "-f", "f32le",
                              "-"], capture_output=True, check=True).stdout
        x = np.frombuffer(raw, "<f4").astype(float)
        _cache[path] = x / np.max(np.abs(x))
    return _cache[path]


def P(path):
    """A source trimmed to start at its loudest moment, so a bang has no run-up."""
    x = S(path)
    k = n_of(0.008)
    return x[max(0, int(np.argmax(np.convolve(x ** 2, np.ones(k) / k, "same"))) - k):]


def pitch(x, ratio):
    return np.interp(np.arange(int(len(x) / ratio)) * ratio, np.arange(len(x)), x)


def dying(x, tau, seconds=None):
    y = x[:n_of(seconds)].copy() if seconds else x.copy()
    return y * np.exp(-np.arange(len(y)) / SR / tau)


def hold(x, seconds, fin=0.05, fout=0.2):
    y = np.tile(x, int(np.ceil(n_of(seconds) / len(x))) + 1)[:n_of(seconds)].copy()
    y[:n_of(fin)] *= np.linspace(0, 1, n_of(fin))
    y[-n_of(fout):] *= np.linspace(1, 0, n_of(fout))
    return y


def spin(x, seconds, r0, r1, r2, ramp):
    """A loop played while its speed runs r0 -> r1, holds, then r1 -> r2: a motor spinning up or down."""
    n = n_of(seconds)
    t = np.arange(n) / SR
    rate = np.full(n, float(r1))
    up, down = t < ramp, t > seconds - ramp
    rate[up] = r0 + (r1 - r0) * (t[up] / ramp)
    rate[down] = r2 + (r1 - r2) * ((seconds - t[down]) / ramp)
    y = np.interp(np.cumsum(rate) % (len(x) - 1), np.arange(len(x)), x)
    edge = n_of(min(ramp, 0.12))
    y[:edge] *= np.linspace(0, 1, edge)
    y[-edge:] *= np.linspace(1, 0, edge)
    return y


def rising(x, seconds, power=2.0):
    y = x[:n_of(seconds)].copy()
    return y * np.linspace(0, 1, len(y)) ** power


def seamless(x, seconds, overlap=0.3):
    """Exactly `seconds` of a steady sound whose end runs into its start, so it loops without a click."""
    n, k = n_of(seconds), n_of(overlap)
    # Skip the source's first moments, where a filter is still settling.
    lead = min(n_of(0.1), max(0, len(x) - n - k))
    y = np.tile(x[lead:], int(np.ceil((n + k) / (len(x) - lead))) + 1)[:n + k].copy()
    fade = np.sin(np.linspace(0, np.pi / 2, k)) ** 2
    y[:k] = y[:k] * fade + y[n:n + k] * (1 - fade)
    return y[:n]


def lp(x, f, order=2):
    return signal.sosfilt(signal.butter(order, f, "lowpass", fs=SR, output="sos"), x)


def hp(x, f, order=2):
    return signal.sosfilt(signal.butter(order, f, "highpass", fs=SR, output="sos"), x)


def seq(layers):
    """Sums (signal, start seconds, gain) layers."""
    buf = np.zeros(max(n_of(at) + len(sig) for sig, at, _ in layers))
    for sig, at, gain in layers:
        i = n_of(at)
        buf[i:i + len(sig)] += sig * gain
    return buf


def room(x, rt60, wet, rng):
    """A short, dark tail so a dry layer stack sits in a space; the highs die first."""
    n = n_of(rt60 * 1.2)
    t = np.arange(n) / SR
    noise = rng.standard_normal(n)
    ir = lp(noise, 600) * np.exp(-6.9 * t / rt60) + hp(lp(noise, 4000), 600) * np.exp(-6.9 * t / (rt60 * 0.7))
    ir /= np.sqrt(np.sum(ir ** 2))
    tail = signal.fftconvolve(x, ir)
    out = np.zeros(len(tail))
    out[:len(x)] += x
    return out + tail * wet


def cues(rng):
    low_long = dying(P(K + "lowFrequency_explosion_000.ogg"), 0.7)
    low_short = dying(lp(P(K + "lowFrequency_explosion_001.ogg"), 220), 0.14)
    cue = {}

    # Flak: real gun reports. Light is one sharp shot; Standard a cannon with a low body and an action clunk;
    # Capital two cannons, a deep boom, a long tail, then the breech slamming and settling.
    cue["flak_fire_light"] = (seq([(P(B + "shot_01.ogg"), 0, 1.0), (hp(P(B + "bang_02.ogg"), 300), 0, 0.4),
                                   (low_short, 0, 0.3)]), 0.6, 0.8, 0.12)
    cue["flak_fire_standard"] = (seq([(P(B + "cannon_01.ogg"), 0, 1.0), (P(B + "bang_03.ogg"), 0, 0.7),
                                      (P(B + "shot_03.ogg"), 0, 0.3),
                                      (pitch(S(ME + "lightclunk2.wav"), 0.8), 0.22, 0.22)]), 1.0, 1.2, 0.16)
    cue["flak_fire_capital"] = (seq([(P(B + "cannon_04.ogg"), 0, 1.0), (pitch(P(B + "cannon_01.ogg"), 0.75), 0, 0.8),
                                     (pitch(P(B + "bang_03.ogg"), 0.7), 0, 0.8), (low_long, 0, 0.9),
                                     (dying(lp(P(SF + "explosion_01.ogg"), 600), 0.8), 0, 0.5),
                                     (pitch(P(M + "metal_slam_01.ogg"), 0.7), 0.45, 0.3),
                                     (pitch(S(ME + "clank1.wav"), 0.6), 0.85, 0.18)]), 2.0, 2.0, 0.22)
    shrapnel = [(pitch(P(B + "shot_02.ogg"), rng.uniform(0.8, 1.4)), rng.uniform(0.02, 0.3), rng.uniform(0.1, 0.25))
                for _ in range(7)]
    burst = seq([(P(B + "bang_04.ogg"), 0, 1.0), (dying(P(K + "explosionCrunch_001.ogg"), 0.3), 0, 0.6)] + shrapnel)
    cue["flak_burst_light"] = (pitch(burst, 1.15), 0.7, 0.9, 0.14)
    cue["flak_burst_standard"] = (burst, 1.1, 1.4, 0.18)
    cue["flak_burst_capital"] = (seq([(burst, 0, 1.0), (pitch(P(B + "bang_03.ogg"), 0.7), 0, 0.8), (low_long, 0, 0.9),
                                      (dying(P(K + "explosionCrunch_002.ogg"), 0.5), 0.02, 0.5)]), 1.9, 2.0, 0.22)

    # Phaser: one directed-energy discharge. Beam: ignition, a short held beam, release.
    cue["phaser_fire"] = (seq([(hp(S(K + "laserLarge_001.ogg"), 80), 0, 1.0),
                               (pitch(S(K + "laserSmall_002.ogg"), 0.7), 0, 0.5)]), 0.65, 0.8, 0.12)
    held = n_of(0.5)
    tremor = 1 + 0.12 * np.sin(2 * np.pi * 31 * np.arange(held) / SR)
    cue["beam_discharge"] = (seq([(S(K + "laserLarge_002.ogg"), 0, 0.6),
                                  (hold(pitch(S(E + "turbo.wav"), 0.5), 0.5, 0.03, 0.18) * tremor, 0.02, 0.7),
                                  (lp(hold(S(K + "spaceEngine_000.ogg"), 0.5, 0.04, 0.2), 400), 0.02, 0.35),
                                  (pitch(S(E + "powerdown.wav"), 1.2)[:n_of(0.3)], 0.42, 0.25)]), 0.78, 0.8, 0.1)

    # Spinal: the discharge of one enormous fixed weapon. The charge is not part of this cue: the cue plays when the
    # server resolves the shot, and a charge-up in the file would put the blast behind the tracer.
    cue["spinal_discharge"] = (seq([(pitch(P(B + "cannon_04.ogg"), 0.6), 0, 1.0), (pitch(S(K + "laserLarge_000.ogg"), 0.4), 0, 0.9),
                                    (low_long, 0, 1.0), (P(SF + "explosion_01.ogg"), 0, 0.6),
                                    (dying(lp(P(E + "deathboom.wav"), 500), 2.0), 0, 0.7)]), 2.4, 2.4, 0.26)

    # Nullstar: a clamp letting go and a slow, heavy launch; a huge layered blast and long shockwave; and the wave's
    # rolling blasts as it travels.
    cue["nullstar_launch"] = (seq([(pitch(P(M + "metal_slam_01.ogg"), 0.5), 0, 0.6), (pitch(S(SF + "rocket_01.ogg"), 0.6), 0.05, 1.0),
                                   (low_long, 0.05, 0.7), (lp(pitch(S(SF + "weird_04.ogg"), 0.35), 1800), 0.1, 0.4)]),
                              2.9, 2.2, 0.26)
    cue["nullstar_detonation"] = (seq([(P(SF + "explosion_01.ogg"), 0, 1.0), (pitch(P(SF + "explosion_02.ogg"), 0.6), 0, 0.8),
                                       (P(E + "deathboom.wav"), 0, 0.9), (low_long, 0, 1.0),
                                       (pitch(P(B + "cannon_04.ogg"), 0.4), 0, 0.8),
                                       (dying(P(K + "explosionCrunch_000.ogg"), 0.6), 0, 0.7),
                                       (dying(lp(pitch(S(K + "thrusterFire_001.ogg"), 0.5), 300), 2.2, 5.6), 0.1, 0.8)]),
                                  5.8, 3.0, 0.3)
    cue["nullstar_wave"] = (seq([(pitch(P(SF + "explosion_02.ogg"), 0.6), 0, 1.0), (low_long, 0, 0.9),
                                 (dying(lp(P(K + "explosionCrunch_002.ogg"), 900), 0.4), 0, 0.5)]), 1.2, 1.4, 0.2)

    # Hull: metal being struck. Light is a knock; heavy a slam with a low body and plating rattling.
    cue["hull_impact_light"] = (seq([(P(M + "metal_hit_03.ogg"), 0, 1.0), (P(K + "impactMetal_000.ogg"), 0, 0.8)]),
                                0.45, 0.6, 0.12)
    cue["hull_impact_heavy"] = (seq([(P(M + "metal_slam_01.ogg"), 0, 1.0), (P(K + "impactMetal_001.ogg"), 0, 1.0),
                                     (dying(lp(P(K + "explosionCrunch_002.ogg"), 900), 0.2), 0, 0.7),
                                     (pitch(S(M + "metal_sheet_06.ogg"), 0.6), 0.04, 0.4)]), 0.95, 1.0, 0.18)

    # Alerts, one per severity. The source alarms are shrill, so each is played at about half speed.
    cue["alert_caution"] = (seq([(pitch(S(SF + "beep_02.ogg"), 0.6), at, 0.8) for at in (0, 0.45)]), 1.15, 0.5, 0.08)
    cue["alert_warning"] = (hold(pitch(S(LO + "alarm_02.ogg"), 0.5), 1.36, 0.01, 0.05), 1.38, 0.5, 0.08)
    cue["alert_critical"] = (hold(pitch(S(LO + "alarm_01.ogg"), 0.45), 1.95, 0.01, 0.05), 1.98, 0.5, 0.08)

    hiss = hp(S(K + "thrusterFire_000.ogg"), 2500)
    rush = hp(S(LO + "noise_02.ogg"), 800)

    # Turrets: a motor loop per class, whose volume and pitch follow the turret's real turn rate, and the clunk of
    # it locking when it stops. A loop has no room on it and no fade: it must wrap cleanly.
    cue["turret_traverse_light"] = (seamless(S(LO + "machine_07.ogg"), 2.0) * 0.5, 2.0, None, 0)
    cue["turret_traverse_standard"] = (seamless(pitch(S(LO + "machine_11.ogg"), 0.9), 2.0) * 0.6
                                       + seamless(pitch(S(SF + "loop_machine_02.ogg"), 0.8), 2.0) * 0.25, 2.0, None, 0)
    cue["turret_traverse_capital"] = (seamless(pitch(S(LO + "machine_08.ogg"), 0.65), 3.0) * 0.8
                                      + seamless(lp(pitch(S(K + "spaceEngineLow_000.ogg"), 0.9), 300), 3.0) * 0.5
                                      + seamless(pitch(S(LO + "pump_01.ogg"), 0.5), 3.0) * 0.25, 3.0, None, 0)
    cue["turret_lock"] = (seq([(pitch(S(ME + "clank1.wav"), 0.8), 0, 0.7), (pitch(S(ME + "lightclunk2.wav"), 0.7), 0.03, 0.6),
                               (S(ME + "rattle1.wav"), 0.05, 0.2)]), 0.7, 0.6, 0.1)

    # A capacitor refilling, the click of it coming ready, and the mechanism slamming back and venting after a
    # heavy shot.
    chg = S(E + "charge.wav")
    cue["weapon_charge"] = (seq([(spin(chg, 2.0, 0.8, 1.05, 1.3, 0.9) * np.linspace(0.3, 1, n_of(2.0)), 0, 1.0),
                                 (rising(hp(S(E + "snaploop.wav"), 2000), 2.0), 0, 0.25)]), 2.0, 0.6, 0.08)
    cue["weapon_charge_capital"] = (seq([(spin(chg, 3.2, 0.45, 0.6, 0.8, 1.4) * np.linspace(0.25, 1, n_of(3.2)), 0, 1.0),
                                         (rising(lp(hold(S(K + "spaceEngineLow_001.ogg"), 3.2), 250), 3.2, 1.5), 0, 0.7),
                                         (rising(hp(S(E + "recharge.wav"), 3000), 3.2), 0, 0.2)]), 3.2, 0.8, 0.1)
    cue["weapon_ready"] = (seq([(S(ME + "lightclunk1.wav"), 0, 1.0), (pitch(S(SF + "terminal_04.ogg"), 0.8), 0.04, 0.3)]),
                           0.4, 0.4, 0.06)
    ticks = [(pitch(P(M + "metal_hit_03.ogg"), rng.uniform(1.1, 1.5)), 0.5 + 0.22 * i ** 1.5, 0.12 * 0.85 ** i)
             for i in range(7)]
    cue["weapon_vent"] = (seq([(P(M + "metal_slam_01.ogg"), 0, 0.9), (S(ME + "mechanical2.wav"), 0.05, 0.4),
                               (dying(hiss, 0.6, 2.2), 0.15, 0.5)] + ticks), 3.0, 1.0, 0.12)

    # Phaser and beam by class: Light is short and bright, Capital has lower layers, weight and a crackling tail.
    cue["phaser_fire_light"] = (seq([(S(K + "laserSmall_000.ogg"), 0, 1.0), (S(SF + "shoot_01.ogg"), 0, 0.3)]),
                                0.3, 0.5, 0.1)
    cue["phaser_fire_capital"] = (seq([(pitch(S(K + "laserLarge_000.ogg"), 0.7), 0, 1.0),
                                       (lp(pitch(S(K + "laserLarge_001.ogg"), 0.5), 2500), 0, 0.8), (low_short, 0, 0.6),
                                       (dying(hp(S(E + "snaploop.wav"), 2000), 0.5, 1.5), 0.05, 0.2)]), 1.6, 1.4, 0.2)
    held = n_of(0.75)
    tremor = 1 + 0.12 * np.sin(2 * np.pi * 31 * np.arange(held) / SR)
    cue["beam_discharge_capital"] = (seq([(pitch(S(K + "laserLarge_002.ogg"), 0.8), 0, 0.6),
                                          (hold(pitch(S(E + "turbo.wav"), 0.33), 0.75, 0.03, 0.22) * tremor, 0.02, 0.7),
                                          (lp(hold(S(K + "spaceEngine_000.ogg"), 0.75, 0.04, 0.25), 400), 0.02, 0.8),
                                          (low_short, 0, 0.5),
                                          (pitch(S(E + "powerdown.wav"), 1.0)[:n_of(0.4)], 0.62, 0.25)]), 1.1, 1.2, 0.16)

    # A Nullstar passing: a dark, slowly pulsing drone that follows the warhead.
    flight = (seamless(pitch(S(SF + "loop_ambient_01.ogg"), 0.6), 3.2) * 0.9
              + seamless(pitch(S(SF + "loop_ambient_weird.ogg"), 0.3), 3.2) * 0.35)
    cue["nullstar_flight"] = (flight * (1 + 0.3 * np.sin(2 * np.pi * (10 / 3.2) * np.arange(len(flight)) / SR)),
                              3.2, None, 0)

    # Something blowing up: a sharp crack and two explosion recordings over a deep boom, left bright and full.
    big = seq([(P(B + "bang_01.ogg"), 0, 0.8), (P(SF + "explosion_01.ogg"), 0, 1.0), (P(X100 + "explosion.ogg"), 0, 1.0),
               (P(K + "explosionCrunch_000.ogg"), 0, 0.7), (low_long, 0, 0.9)])
    cue["explosion"] = (big, 2.2, 2.2, 0.26)
    burn = seq([(big, 0, 1.0), (pitch(P(SF + "explosion_02.ogg"), 0.8), 0.55, 0.6), (pitch(P(X100 + "explosion.ogg"), 0.7), 0.6, 0.5),
                (dying(lp(P(E + "deathboom.wav"), 1500), 2.0), 0.1, 0.6),
                (dying(lp(S(K + "thrusterFire_001.ogg"), 1200), 1.5, 4.2), 0.2, 0.4)])
    # Aboard the struck ship: beside you it is the blast and what burns after it; further off it comes through the
    # structure as almost nothing but low end.
    cue["internal_explosion"] = (burn, 4.4, 1.6, 0.24)
    cue["internal_explosion_muffled"] = (lp(burn, 700, 4), 4.4, 2.6, 0.32)

    # The hull opened: a blast, plating tearing, debris, air starting to go. Then the structure complaining, and the
    # long rush of a compartment emptying.
    cue["hull_penetration"] = (seq([(P(SF + "explosion_02.ogg"), 0, 1.0), (pitch(S(M + "metal_sheet_03.ogg"), 0.5), 0, 0.8),
                                    (pitch(S(M + "metal_sheet_01.ogg"), 0.4), 0.08, 0.6), (P(K + "impactMetal_001.ogg"), 0, 0.8),
                                    (S(M + "metal_falling_01.ogg"), 0.3, 0.3), (dying(rush, 0.9, 2.6), 0.1, 0.5)]),
                               3.0, 1.8, 0.22)
    cue["structural_groan"] = (lp(seq([(pitch(S(M + "metal_sheet_06.ogg"), 0.18), 0, 1.0),
                                       (pitch(S(M + "metal_sheet_03.ogg"), 0.14), 0.9, 0.8),
                                       (pitch(S(LO + "rolling.ogg"), 0.3), 0.3, 0.5),
                                       (pitch(S(M + "metal_sheet_02.ogg"), 0.2), 2.4, 0.6)]), 2200), 5.0, 2.2, 0.3)
    air = spin(hp(S(LO + "noise_01.ogg"), 500), 5.5, 1.3, 1.1, 0.6, 2.5)
    air *= np.minimum(1, np.arange(len(air)) / n_of(0.12)) * np.exp(-np.arange(len(air)) / SR / 2.0)
    cue["decompression"] = (seq([(pitch(S(M + "metal_sheet_03.ogg"), 0.5), 0, 0.7), (P(K + "impactMetal_002.ogg"), 0, 0.6),
                                 (air, 0.05, 1.0)]), 5.6, 1.2, 0.16)

    # The ship when nothing is shooting: each is a loop placed at the machine that makes it.
    # Filter first, then close the loop: a filter run over a finished loop starts from silence and breaks the join.
    cue["reactor_hum"] = (seamless(lp(S(LO + "ambient_01.ogg"), 900), 4.0, 0.6)
                          + seamless(lp(S(K + "spaceEngineLow_000.ogg"), 350), 4.0, 0.6) * 0.5
                          + seamless(pitch(S(SF + "loop_machine_02.ogg"), 0.5), 4.0, 0.6) * 0.2, 4.0, None, 0)
    cue["machinery_loop"] = (seamless(pitch(S(LO + "pump_01.ogg"), 0.6), 3.0) + seamless(S(LO + "machine_06.ogg"), 3.0) * 0.6,
                             3.0, None, 0)
    cue["vent_loop"] = (seamless(lp(S(LO + "noise_03.ogg"), 1500), 2.4)
                        + seamless(pitch(S(LO + "pump_02.ogg"), 0.5), 2.4) * 0.12, 2.4, None, 0)
    cue["console_loop"] = (seamless(S(K + "computerNoise_000.ogg"), 4.0, 0.5), 4.0, None, 0)

    # Doors, the airlock's pump, a console waking, and a reactor coming up or going down.
    slide = hold(pitch(S(LO + "rolling.ogg"), 0.8), 0.5, 0.03, 0.08)
    cue["door_open"] = (seq([(dying(hiss, 0.08, 0.3), 0, 0.5), (S(K + "doorOpen_000.ogg"), 0.05, 0.4), (slide, 0.08, 0.6),
                             (pitch(S(ME + "lightclunk2.wav"), 0.7), 0.58, 0.5)]), 0.9, 0.5, 0.1)
    cue["door_close"] = (seq([(slide, 0, 0.6), (S(K + "doorClose_000.ogg"), 0.05, 0.4),
                              (pitch(P(M + "metal_slam_01.ogg"), 0.8), 0.5, 0.5),
                              (pitch(S(ME + "lightclunk2.wav"), 0.6), 0.52, 0.4), (dying(hiss, 0.1, 0.4), 0.55, 0.3)]),
                         0.98, 0.5, 0.1)
    cue["airlock_pump"] = (seq([(hold(pitch(S(LO + "pump_01.ogg"), 0.7), 3.2, 0.3, 0.5), 0, 0.4), (dying(rush, 1.0, 3.0), 0.1, 0.35),
                                (pitch(S(ME + "clank1.wav"), 0.6), 3.1, 0.5)]), 3.6, 0.6, 0.1)
    cue["console_open"] = (seq([(S(SF + "terminal_01.ogg"), 0, 0.8), (pitch(S(SF + "terminal_04.ogg"), 1.2), 0.12, 0.4)]),
                           0.45, 0.3, 0.05)
    motor = S(LO + "machine_08.ogg")
    cue["system_startup"] = (seq([(pitch(S(ME + "clank1.wav"), 0.6), 0, 0.5), (S(E + "powerup.wav"), 0.1, 0.8),
                                  (spin(motor, 3.5, 0.25, 0.7, 0.7, 2.2) * np.linspace(0.2, 1, n_of(3.5)), 0.2, 0.7),
                                  (rising(lp(hold(S(K + "spaceEngineLow_000.ogg"), 3.5), 300), 3.5, 1.2), 0.2, 0.5)]),
                             3.9, 1.0, 0.14)
    cue["system_shutdown"] = (seq([(S(E + "powerdown.wav"), 0, 0.8),
                                   (spin(motor, 3.5, 0.7, 0.7, 0.2, 2.4) * np.linspace(1, 0, n_of(3.5)) ** 1.5, 0, 0.7),
                                   (pitch(P(M + "metal_slam_01.ogg"), 0.6), 3.3, 0.4)]), 3.9, 1.0, 0.14)
    return cue


def write(name, dry, seconds, rt60, wet, rng):
    if rt60 is None:
        # A loop: exactly its length, with nothing added that would not wrap.
        x = dry[:n_of(seconds)].copy()
    else:
        x = hp(room(dry, rt60, wet, rng), 25)[:n_of(seconds)]
        fade = min(len(x), n_of(0.25 if seconds > 1.0 else 0.08))
        x[-fade:] *= np.linspace(1, 0, fade) ** 2
    x = (x / np.max(np.abs(x)) * 0.89).astype("<f4")
    target = OUT / f"{name}.ogg"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(SR), "-ac", "1", "-i", "-", "-map_metadata", "-1",
                    "-c:a", "libvorbis", "-q:a", "2", str(target)], input=x.tobytes(), check=True)
    print(f"{name}: {len(x) / SR:.2f} s, {target.stat().st_size} bytes")


def main():
    global SOURCES
    args = sys.argv[1:]
    only = None
    if "--only" in args:
        at = args.index("--only")
        if at + 1 >= len(args):
            sys.exit(__doc__)
        only = set(args[at + 1].split(","))
        del args[at:at + 2]
    if len(args) != 1 or args[0].startswith("--"):
        sys.exit(__doc__)
    SOURCES = Path(args[0])
    for name, (dry, seconds, rt60, wet) in cues(np.random.default_rng(716)).items():
        if only is None or name in only:
            write(name, dry, seconds, rt60, wet, np.random.default_rng(len(name) * 31 + 7))


if __name__ == "__main__":
    main()
