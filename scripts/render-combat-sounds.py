#!/usr/bin/env python3
"""Renders the combat sound set that the client plays for ship weapons and impacts (Issue #168).

Everything is synthesised here, so there are no third-party samples and no licensing to track. It
needs numpy and soundfile (`pip install numpy soundfile`; no other script in this repository uses
them, and neither this script nor its `--verify` mode runs in CI) plus an ffmpeg with libvorbis on
PATH. Regenerate the committed files with `python3 scripts/render-combat-sounds.py`; check the
result with `python3 scripts/render-combat-sounds.py --verify`, which decodes every file and prints
duration, level, spectral centroid and band split, and (for the loop) the wrap-around seam.

Output: mono, 44.1 kHz Ogg Vorbis under assets/voidcraft/sounds/combat/. Mono because Minecraft only
attenuates and positions mono sounds in 3D. The hard duration ceilings below are pinned by the
combat-audio gate (it reads each file's Ogg granule position), so change them together:

  beam_discharge_1/2  <= 0.50 s  energy-weapon zap. Two variants (different seed, sweep, body and
                                 grit frequencies) so rapid fire does not machine-gun. Recipe: a
                                 sharp high-passed noise click; an exponential pitch sweep
                                 (~3 kHz down to ~350 Hz) with decaying FM and a partial ring-mod
                                 for grit, plus its sub-octave for weight; and a 160-200 Hz body
                                 with a quick downward chirp and tanh warmth. The client plays it
                                 at pitch 1.1 (bright beam) and 0.6 (heavy spinal cannon: sweep
                                 ~1.8 kHz down to ~210 Hz, body ~105 Hz, 1.7x longer), so both the
                                 top and the bottom of the spectrum carry energy.
  beam_impact_1/2     <= 0.40 s  beam on hull: bright sizzle. Band-passed noise (~2.5-10 kHz) with
                                 stochastic amplitude modulation, a Poisson shower of 2-9 kHz
                                 crackle pops, and a short descending resonant tone
                                 (~2.6 kHz down to ~900 Hz). Nothing below ~700 Hz, so it sits
                                 well above the discharge and is nothing like a thud.
  shield_impact_1/2   <= 0.70 s  a charged field absorbing a hit. Inharmonic bell partials at
                                 220/347/521/803 Hz (+ a faint 1.3 kHz glint) with fast attack and
                                 different decays, each a slightly detuned pair for an electric
                                 beat, a quick upward charge chirp, a soft band-passed shimmer
                                 modulated at ~17 Hz, a glassy tick, and a tiny 58 Hz sub swell.
                                 The second variant is scaled ~6 % up with different beat rates.
  shield_collapse     <= 1.80 s  unmistakably not shield_impact: a glassy shatter (a 3 ms crack,
                                 a dense decaying shower of 2.5-11 kHz shards, inharmonic
                                 tinkles) then a long power-down sweep (700 Hz down to 35 Hz,
                                 with a 2nd/3rd harmonic) under a tremolo that slows from ~24 Hz
                                 to ~3 Hz, ending in a low rumble that fades to silence.
  torpedo_launch      <= 1.40 s  a metallic clunk (inharmonic 410/1130/1870 Hz) and click, a
                                 60-90 Hz launch thump with a fast pitch drop, and a rocket motor
                                 igniting: band-passed noise whose centre climbs 350 Hz to 2.4 kHz
                                 while its level swells then fades, over a crackling low rumble.
  projectile_impact   <= 0.60 s  warhead on hull: a heavy short thud (sine dropping 110 to 45 Hz)
                                 with a low-passed noise transient, a brief metallic ring
                                 (310/520/843 Hz), a 0.8-3 kHz clang and a handful of debris ticks.
                                 It is down 30 dB by ~0.35 s, so it never overlaps the explosion
                                 (~2 s) in character.
  explosion           <= 2.40 s  a sharp crack, a deep saturated boom (~55 down to ~40 Hz, long
                                 decay), a fireball roar and a low-passed rumble whose low-pass
                                 sweeps down, a 120-800 Hz mid body, and decaying low-passed delay
                                 taps for a reverberant, open-space tail (about 2 s to -30 dB).
  thruster_loop        = 2.000 s exactly 88200 samples, and it must loop seamlessly. The noise is
                                 synthesised in the frequency domain (random phases on a shaped
                                 spectrum, so the IFFT is exactly periodic over the buffer); the
                                 55 Hz-ish hum and its harmonics have an integer number of cycles
                                 in 2 s; the slow 0.5/1.5/2.5 Hz wobble and a faint 11 Hz flutter
                                 have whole cycles too. Everything is either periodic or a
                                 memoryless function of periodic signals, so the wrap is continuous.
                                 The level is held constant (no fades). Measured on the decoded
                                 Ogg (--verify), the wrap step |first - last| is a fraction of the
                                 typical sample-to-sample step and the codec error at the edges
                                 matches the middle, so no click. Steady, but not flat: the
                                 wobble and the noise itself move 100 ms RMS by about 2 dB.
  tractor_engage      <= 0.80 s  a tractor beam latching on (ADR-0072). A rising charge (a tone
                                 with its 2nd/3rd harmonics climbing 140 Hz to 620 Hz over 0.3 s
                                 under a swelling 1.5-5 kHz shimmer that flutters at 9 Hz), then
                                 the clamp at 0.3 s: a click, a 95-to-60 Hz thunk, a 1.3/2.0 kHz
                                 ping, and a held fifth (311 + 466 Hz, slow vibrato) that decays.
                                 Tonal and rising, so it is nothing like a discharge or a hit.
  tractor_loop         = 2.000 s exactly 88200 samples and seamless, built like thruster_loop:
                                 every component has a whole number of cycles in 2 s. An 80 Hz
                                 electric hum (with 160/240/400 Hz and a 81.5 Hz beating partner),
                                 a periodic 1.5-5 kHz shimmer synthesised in the frequency domain,
                                 and a 4 Hz throb plus a 6 Hz shimmer tremolo. Higher and more
                                 tonal than the engine roar (centroid well above it), level held
                                 constant at about -14 dBFS RMS. Its shimmer makes every step
                                 larger than the engine's, so --verify's seam ratio reads ~1.5;
                                 measured on the decoded Ogg, the wrap step is an ordinary step
                                 (86th percentile of the loop's own steps, half its 99th).
  tractor_break       <= 1.00 s  the beam snapping. A 3 ms crack, a descending whine (1.4 kHz down
                                 to 160 Hz, with decaying FM), a sagging 220-to-110 Hz twang with a
                                 detuned partner, a band-passed noise whoosh falling 4 kHz to 500
                                 Hz, and a few crackle pops. The hum's 80 Hz fundamental decays
                                 out underneath, so a break reads as the loop being cut.

  phaser_fire         <= 0.70 s  a phaser array's discharge (Issue #272): a sustained, warbling beam
                                 (a 620 Hz carrier with 2nd/3rd partials, FM at 38 Hz, a 23 Hz
                                 flutter, a band-passed sizzle and a bright attack click), held near
                                 full level and released over its last 180 ms. Render it alone with
                                 --only=phaser_fire so the other committed files are not re-encoded.

Every one-shot gets a 3-5 ms linear fade-in and a raised-cosine fade-out that lands on exact zero
(the first and last PCM sample are 0). One-shots are peak-normalised to between -1.5 dBFS
(explosion, collapse), -2 dBFS (torpedo, projectile, tractor break) and -3.5 dBFS (beam, shield and
tractor latch cues) so the loud events are loudest. The noise-heavy cues are soft-limited first (see
finish) because a lone noise spike would otherwise set the level; the peak is then calibrated against the DECODED Vorbis output.
The loop is soft-limited to an RMS of -11 dBFS with its peak held near -3.5 dBFS. The trims are in
PEAK_DBFS below.

Reproducibility: each cue draws from its own fixed-seed numpy Generator, and the PCM is quantised
to 16 bit before encoding, so the PCM is identical on every run on a given machine and library
build (float results of FFTs may differ in the last bit between platforms). libvorbis is
deterministic, but ffmpeg's Ogg muxer stamps a RANDOM stream serial number into every page even
with -fflags +bitexact (-serial_offset only shifts that random value). So after encoding this
script rewrites the serial in every page to a constant and recomputes each page CRC; with that
step two consecutive runs produce byte-identical files (checked with sha256sum).
"""

import math
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np
import soundfile as sf

SR = 44100
OUTPUT_DIR = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src"
              / "main" / "resources" / "assets" / "voidcraft" / "sounds" / "combat")

LOOP_SAMPLES = 88200
OGG_SERIAL = 0x56434D42  # "VCMB"; any constant works, it only has to be the same every run

# name -> (duration ceiling in seconds, or None for the exact-length loop)
CEILING = {
    "beam_discharge_1": 0.50, "beam_discharge_2": 0.50,
    "beam_impact_1": 0.40, "beam_impact_2": 0.40,
    "shield_impact_1": 0.70, "shield_impact_2": 0.70,
    "shield_collapse": 1.80,
    "torpedo_launch": 1.40,
    "projectile_impact": 0.60,
    "explosion": 2.40,
    "thruster_loop": None,
    "phaser_fire": 0.70,
    "tractor_engage": 0.80,
    "tractor_loop": None,
    "tractor_break": 1.00,
}

# Peak level each cue is normalised to before encoding (the loop is limited, not normalised).
PEAK_DBFS = {
    "explosion": -1.5, "shield_collapse": -1.5,
    "torpedo_launch": -2.0, "projectile_impact": -2.0,
    "beam_discharge_1": -3.5, "beam_discharge_2": -3.5,
    "beam_impact_1": -3.5, "beam_impact_2": -3.5,
    "phaser_fire": -3.5,
    "shield_impact_1": -3.5, "shield_impact_2": -3.5,
    "tractor_engage": -3.5, "tractor_break": -2.0,
}

# libvorbis quality per cue: lower for noisy / low-frequency material, higher for tonal or bright.
VORBIS_QUALITY = {
    "beam_discharge_1": 2, "beam_discharge_2": 2,
    "beam_impact_1": 2, "beam_impact_2": 2,
    "shield_impact_1": 3, "shield_impact_2": 3,
    "shield_collapse": 2,
    "torpedo_launch": 1,
    "projectile_impact": 2,
    "explosion": 1,
    "thruster_loop": 1,
    "phaser_fire": 2,
    "tractor_engage": 2,
    "tractor_loop": 1,
    "tractor_break": 2,
}


# --- DSP helpers (numpy only) -------------------------------------------------------------------

def n_of(seconds):
    return int(round(seconds * SR))


def times(n):
    return np.arange(n) / SR


def exp_env(t, tau, t0=0.0):
    """exp(-(t - t0) / tau) after t0, zero before."""
    env = np.exp(-np.maximum(t - t0, 0.0) / tau)
    env[t < t0] = 0.0
    return env


def ramp(t, seconds, t0=0.0):
    """Linear 0 -> 1 over `seconds` starting at t0."""
    return np.clip((t - t0) / seconds, 0.0, 1.0)


def sweep_phase(freq):
    """Phase (radians) of a sine whose instantaneous frequency is the array `freq` (Hz)."""
    return 2.0 * np.pi * np.cumsum(freq) / SR


def shape(x, gain):
    """Zero-phase spectral shaping: multiply the spectrum of x by gain(freqs)."""
    spectrum = np.fft.rfft(x)
    freqs = np.fft.rfftfreq(len(x), 1.0 / SR)
    return np.fft.irfft(spectrum * gain(freqs), len(x))


def lowpass(x, cutoff, order=2):
    return shape(x, lambda f: 1.0 / np.sqrt(1.0 + (f / cutoff) ** (2 * order)))


def highpass(x, cutoff, order=2):
    return shape(x, lambda f: 1.0 / np.sqrt(1.0 + (cutoff / np.maximum(f, 1e-3)) ** (2 * order)))


def bandpass(x, low, high, order=2):
    return highpass(lowpass(x, high, order), low, order)


def sweep_filter(x, cutoff_t, kind, spread=1.6, bands=14):
    """Time-varying filter: a bank of static filters crossfaded along the log-frequency path.

    kind 'lowpass' uses cutoff_t as the cutoff; 'bandpass' uses it as the centre with edges at
    centre / spread and centre * spread.
    """
    low, high = float(cutoff_t.min()), float(cutoff_t.max())
    if high / low < 1.01:
        high = low * 1.01
    centres = np.geomspace(low, high, bands)
    if kind == "lowpass":
        bank = np.stack([lowpass(x, c) for c in centres])
    else:
        bank = np.stack([bandpass(x, c / spread, c * spread) for c in centres])
    pos = (np.log(cutoff_t) - math.log(low)) / (math.log(high) - math.log(low)) * (bands - 1)
    i0 = np.clip(np.floor(pos).astype(int), 0, bands - 2)
    frac = np.clip(pos - i0, 0.0, 1.0)
    cols = np.arange(len(x))
    return bank[i0, cols] * (1.0 - frac) + bank[i0 + 1, cols] * frac


def add_pops(buf, rng, count_rate, rate_tau, t_start, t_end, f_range, tau_range, amp_range):
    """Adds a Poisson shower of damped-sine pops whose rate decays as count_rate * exp(-t/rate_tau)."""
    span = t_end - t_start
    total = count_rate * rate_tau * (1.0 - math.exp(-span / rate_tau))
    count = rng.poisson(total)
    u = rng.random(count)
    starts = t_start - rate_tau * np.log(1.0 - u * (1.0 - math.exp(-span / rate_tau)))
    for start in starts:
        freq = math.exp(rng.uniform(math.log(f_range[0]), math.log(f_range[1])))
        tau = rng.uniform(*tau_range)
        amp = math.exp(rng.uniform(math.log(amp_range[0]), math.log(amp_range[1])))
        phase = rng.uniform(0.0, 2.0 * math.pi)
        i0 = int(start * SR)
        length = min(int(7.0 * tau * SR), len(buf) - i0)
        if length <= 1:
            continue
        tt = np.arange(length) / SR
        buf[i0:i0 + length] += amp * np.sin(2.0 * np.pi * freq * tt + phase) * np.exp(-tt / tau)


def add_taps(x, delays_ms, gains, tone_hz):
    """Decaying low-passed delay taps (alternating sign so the echoes do not comb-filter)."""
    dark = lowpass(x, tone_hz)
    out = x.copy()
    for k, (delay, gain) in enumerate(zip(delays_ms, gains)):
        shift = int(delay * SR / 1000.0)
        sign = 1.0 if k % 2 == 0 else -1.0
        out[shift:] += sign * gain * dark[:len(x) - shift]
    return out


def finish(x, peak_dbfs, fade_in_ms, fade_out_ms, limit=0.0):
    """Removes DC, soft-limits noise spikes (optional), applies the edge fades and normalises.

    Noise-heavy cues have a crest factor near 20 dB, so a lone noise excursion would set the
    normalisation and leave the cue quiet. `limit` (a drive, 1.0 typical) first tanh-squashes the
    signal, scaled so its 99.5th-percentile magnitude maps to tanh(drive), which pulls those spikes
    in; a higher drive also thickens the body of a long cue.
    """
    x = x - x.mean()
    if limit:
        x = np.tanh(limit * x / np.percentile(np.abs(x), 99.5))
    n_in = int(SR * fade_in_ms / 1000.0)
    x[:n_in] *= np.linspace(0.0, 1.0, n_in, endpoint=False)
    n_out = int(SR * fade_out_ms / 1000.0)
    x[-n_out:] *= 0.5 * (1.0 + np.cos(np.pi * np.linspace(0.0, 1.0, n_out)))
    x[0] = 0.0
    x[-1] = 0.0
    return x * (10.0 ** (peak_dbfs / 20.0) / np.max(np.abs(x)))


# --- Cues ---------------------------------------------------------------------------------------

def beam_discharge(seed, dur, f_hi, f_lo, sweep_tau, body_hz, fm_hz, ring_hz, click_hz, peak_dbfs):
    rng = np.random.default_rng(seed)
    n = n_of(dur)
    t = times(n)
    # Pitch sweep with decaying FM and a partial ring-mod, plus its sub-octave for weight.
    freq = f_lo + (f_hi - f_lo) * np.exp(-t / sweep_tau)
    phase = sweep_phase(freq)
    fm_index = 0.6 + 3.0 * np.exp(-t / 0.05)
    zap = np.sin(phase + fm_index * np.sin(2.0 * np.pi * fm_hz * t))
    zap *= 0.55 + 0.45 * np.sin(2.0 * np.pi * ring_hz * t)
    zap *= ramp(t, 0.002) * np.exp(-t / 0.085)
    sub = np.sin(0.5 * phase + 0.4 * np.sin(2.0 * np.pi * fm_hz * 0.5 * t)) \
        * ramp(t, 0.003) * np.exp(-t / 0.13)
    # Low-mid body: quick downward chirp, saturated a little for warmth.
    body_f = body_hz * (1.0 + 0.4 * np.exp(-t / 0.06))
    body_phase = sweep_phase(body_f)
    body = np.tanh(1.6 * (np.sin(body_phase) + 0.3 * np.sin(2.0 * body_phase))) \
        * ramp(t, 0.003) * np.exp(-t / 0.15)
    # Sharp noise transient plus a short crackly bed.
    click = highpass(rng.standard_normal(n), click_hz) * np.exp(-t / 0.010)
    bed = bandpass(rng.standard_normal(n), 1400.0, 7000.0) * exp_env(t, 0.05) * 0.22
    mix = 0.75 * zap + 0.55 * sub + 0.85 * body + 0.9 * click + bed
    return finish(mix, peak_dbfs, 3.0, 60.0, limit=1.0)


def beam_impact(seed, dur, res_hi, res_lo, band_lo, band_hi, pop_rate, peak_dbfs):
    rng = np.random.default_rng(seed)
    n = n_of(dur)
    t = times(n)
    # Sizzle: band-passed noise with stochastic amplitude modulation.
    hiss = bandpass(rng.standard_normal(n), band_lo, band_hi)
    flicker = lowpass(rng.standard_normal(n), 700.0)
    flicker = 0.55 + 0.45 * flicker / np.max(np.abs(flicker))
    sizzle = hiss * flicker * ramp(t, 0.002) * (0.35 * np.exp(-t / 0.02) + np.exp(-t / 0.075))
    # Crackle: a decaying Poisson shower of bright pops.
    pops = np.zeros(n)
    add_pops(pops, rng, pop_rate, 0.11, 0.0, dur - 0.05, (2000.0, 9000.0), (0.0004, 0.0012),
             (0.25, 1.0))
    # Short descending resonant tone.
    freq = res_lo + (res_hi - res_lo) * np.exp(-t / 0.05)
    phase = sweep_phase(freq)
    tone = (np.sin(phase) + 0.35 * np.sin(1.5 * phase + 0.7)) * ramp(t, 0.002) * np.exp(-t / 0.055)
    mix = highpass(0.9 * sizzle + 0.55 * pops + 0.45 * tone, 700.0)
    return finish(mix, peak_dbfs, 3.0, 60.0, limit=1.0)


def shield_impact(seed, dur, scale, beat_lo, beat_hi, peak_dbfs):
    rng = np.random.default_rng(seed)
    n = n_of(dur)
    t = times(n)
    # (frequency Hz, amplitude, decay tau s): inharmonic, so glassy rather than metallic.
    partials = [(220.0, 1.00, 0.30), (347.0, 0.72, 0.20), (521.0, 0.52, 0.13),
                (803.0, 0.34, 0.075), (1310.0, 0.14, 0.04)]
    bell = np.zeros(n)
    for hz, amp, tau in partials:
        hz *= scale
        chirp = hz * (1.0 + 0.05 * np.exp(-t / 0.025))
        beat = rng.uniform(beat_lo, beat_hi)
        tone = np.sin(sweep_phase(chirp) + rng.uniform(0, 2 * np.pi)) \
            + 0.6 * np.sin(sweep_phase(chirp + beat) + rng.uniform(0, 2 * np.pi))
        bell += amp * tone * ramp(t, 0.004) * np.exp(-t / tau)
    shimmer = bandpass(rng.standard_normal(n), 2500.0, 7000.0)
    shimmer *= (0.6 + 0.4 * np.sin(2.0 * np.pi * 17.0 * t)) * ramp(t, 0.02) * exp_env(t, 0.17, 0.02)
    tick = bandpass(rng.standard_normal(n), 4000.0, 9000.0) * np.exp(-t / 0.006)
    peak_at = 0.08
    sub = np.sin(2.0 * np.pi * 58.0 * t) * (t / peak_at) * np.exp(1.0 - t / peak_at)
    mix = 0.55 * bell + 0.32 * shimmer + 0.28 * tick + 0.22 * sub
    return finish(mix, peak_dbfs, 5.0, 100.0)


def shield_collapse():
    rng = np.random.default_rng(3168)
    dur = 1.70
    n = n_of(dur)
    t = times(n)
    # Glassy shatter: crack, shard shower, inharmonic tinkles.
    crack = highpass(rng.standard_normal(n), 2000.0) * (np.exp(-t / 0.004) + 0.35 * np.exp(-t / 0.03))
    shards = np.zeros(n)
    add_pops(shards, rng, 900.0, 0.09, 0.0, 0.5, (2500.0, 11000.0), (0.0006, 0.003), (0.15, 0.7))
    tinkle = np.zeros(n)
    for hz in (2900.0, 4130.0, 5310.0, 6720.0):
        onset = rng.uniform(0.0, 0.06)
        tinkle += 0.12 * np.sin(2.0 * np.pi * hz * t + rng.uniform(0, 6.28)) \
            * ramp(t, 0.002, onset) * exp_env(t, rng.uniform(0.05, 0.1), onset)
    # Power-down sweep 700 -> 35 Hz under a slowing tremolo.
    freq = np.where(t < 1.4, 700.0 * (35.0 / 700.0) ** (t / 1.4), 35.0)
    phase = sweep_phase(freq)
    tone = np.sin(phase) + 0.4 * np.sin(2.0 * phase) + 0.2 * np.sin(3.0 * phase)
    trem_rate = 3.0 + 21.0 * np.exp(-t / 0.5)
    depth = 0.3 + 0.25 * np.exp(-t / 0.7)
    trem = 1.0 - depth * (0.5 + 0.5 * np.sin(sweep_phase(trem_rate)))
    sweep_env = ramp(t, 0.03, 0.02) * np.clip(1.0 - t / 1.5, 0.0, 1.0) ** 1.4
    sweep = np.tanh(1.3 * tone) * trem * sweep_env
    # Low rumble tail that swells under the sweep and fades to nothing.
    rumble = lowpass(rng.standard_normal(n), 100.0, 3)
    rumble /= np.max(np.abs(rumble))
    swell = ramp(t, 0.35, 0.05) * np.exp(-np.maximum(t - 0.6, 0.0) / 0.8)
    mix = 1.5 * crack + 1.3 * shards + 0.9 * tinkle + 0.85 * sweep + 1.4 * rumble * swell
    return finish(mix, PEAK_DBFS["shield_collapse"], 3.0, 220.0, limit=1.0)


def torpedo_launch():
    rng = np.random.default_rng(4168)
    dur = 1.30
    n = n_of(dur)
    t = times(n)
    # Metallic clunk: inharmonic ring plus a click.
    clunk = np.zeros(n)
    for hz, amp in ((410.0, 1.0), (1130.0, 0.6), (1870.0, 0.35)):
        clunk += amp * np.sin(2.0 * np.pi * hz * t + rng.uniform(0, 6.28)) * exp_env(t, 0.03)
    clunk += 0.8 * highpass(rng.standard_normal(n), 1500.0) * np.exp(-t / 0.004)
    # Launch thump: ~90 -> 60 Hz with a fast pitch drop.
    thump_phase = sweep_phase(60.0 + 40.0 * np.exp(-t / 0.05))
    thump = np.tanh(1.4 * np.sin(thump_phase)) * ramp(t, 0.003) * np.exp(-t / 0.17)
    thud_noise = lowpass(rng.standard_normal(n), 320.0) * np.exp(-t / 0.06)
    # Rocket motor igniting: band-passed noise, centre climbing while level swells then fades.
    centre = 350.0 * (2400.0 / 350.0) ** np.clip((t - 0.05) / 0.8, 0.0, 1.0)
    motor = sweep_filter(rng.standard_normal(n), centre, "bandpass", spread=2.0)
    motor_env = ramp(t, 0.35, 0.05) * np.exp(-np.maximum(t - 0.45, 0.0) / 0.4)
    # A crackling low rumble under it.
    rumble = lowpass(rng.standard_normal(n), 260.0)
    wander = lowpass(rng.standard_normal(n), 60.0)
    crackle = 0.7 + 0.35 * wander / np.std(wander)
    rumble = rumble * np.clip(crackle, 0.0, 1.5) * ramp(t, 0.25, 0.04) * exp_env(t, 0.5, 0.2)
    mix = 0.45 * clunk + 1.0 * thump + 0.5 * thud_noise + 0.7 * motor * motor_env + 0.5 * rumble
    return finish(mix, PEAK_DBFS["torpedo_launch"], 3.0, 250.0, limit=1.0)


def projectile_impact():
    rng = np.random.default_rng(5168)
    dur = 0.48
    n = n_of(dur)
    t = times(n)
    thud = np.tanh(1.5 * np.sin(sweep_phase(45.0 + 65.0 * np.exp(-t / 0.04)))) \
        * ramp(t, 0.002) * np.exp(-t / 0.085)
    body = lowpass(rng.standard_normal(n), 3000.0, 3) * np.exp(-t / 0.025)
    clang = bandpass(rng.standard_normal(n), 800.0, 3200.0) * np.exp(-t / 0.03)
    ring = np.zeros(n)
    for hz, amp, tau in ((310.0, 0.8, 0.12), (314.0, 0.55, 0.10), (520.0, 0.65, 0.09),
                         (843.0, 0.25, 0.05)):
        ring += amp * np.sin(2.0 * np.pi * hz * t + rng.uniform(0, 6.28)) * ramp(t, 0.002) \
            * np.exp(-t / tau)
    ticks = np.zeros(n)
    add_pops(ticks, rng, 55.0, 0.12, 0.05, 0.34, (1500.0, 5000.0), (0.001, 0.002), (0.15, 0.5))
    mix = 1.0 * thud + 0.8 * body + 0.5 * clang + 0.5 * ring + 0.9 * ticks
    return finish(mix, PEAK_DBFS["projectile_impact"], 3.0, 90.0)


def explosion():
    rng = np.random.default_rng(6168)
    dur = 2.30
    n = n_of(dur)
    t = times(n)
    crack = highpass(rng.standard_normal(n), 500.0) * np.exp(-t / 0.008)
    snap = bandpass(rng.standard_normal(n), 1000.0, 4000.0) * np.exp(-t / 0.04)
    boom = np.tanh(2.0 * np.sin(sweep_phase(40.0 + 15.0 * np.exp(-t / 0.25)))) \
        * ramp(t, 0.004) * np.exp(-t / 0.45)
    roar = sweep_filter(rng.standard_normal(n), 1800.0 * (150.0 / 1800.0) ** np.clip(t / 1.0, 0, 1),
                        "lowpass") * ramp(t, 0.01) * np.exp(-t / 0.35)
    rumble = sweep_filter(rng.standard_normal(n), 900.0 * (70.0 / 900.0) ** np.clip(t / 2.2, 0, 1),
                          "lowpass") * ramp(t, 0.08) * np.exp(-t / 0.9)
    body = bandpass(rng.standard_normal(n), 120.0, 800.0) * ramp(t, 0.01) * np.exp(-t / 0.35)
    bed = 0.9 * boom + 1.5 * roar + 1.2 * rumble + 0.95 * body
    bed = add_taps(bed, (83, 131, 197, 271, 353), (0.42, 0.32, 0.24, 0.17, 0.1), 700.0)
    mix = bed + 0.9 * crack + 0.5 * snap
    return finish(mix, PEAK_DBFS["explosion"], 3.0, 400.0, limit=2.0)


def thruster_loop():
    """Exactly periodic over LOOP_SAMPLES (2.000 s): see the module docstring."""
    rng = np.random.default_rng(7168)
    n = LOOP_SAMPLES
    t = times(n)
    freqs = np.fft.rfftfreq(n, 1.0 / SR)  # 0.5 Hz bins, so 55 Hz is exactly bin 110
    f = np.maximum(freqs, 1.0)
    roar = (1.0 / np.sqrt(1.0 + (90.0 / f) ** 4)) / np.sqrt(1.0 + (f / 1000.0) ** 4) \
        * (f / 200.0) ** -0.5
    hiss = 0.06 * (1.0 / np.sqrt(1.0 + (1500.0 / f) ** 2)) / np.sqrt(1.0 + (f / 4500.0) ** 4)
    mag = roar + hiss
    spectrum = (rng.standard_normal(len(f)) + 1j * rng.standard_normal(len(f))) * mag
    spectrum[0] = 0.0
    spectrum[-1] = spectrum[-1].real
    noise = np.fft.irfft(spectrum, n)
    noise /= np.std(noise)
    # Hum: integer cycles in 2 s (55 Hz = 110, 56.5 Hz = 113 -> a 1.5 Hz beat, 3 whole cycles).
    tau = 2.0 * np.pi * t
    hum = (np.sin(tau * 55.0) + 0.6 * np.sin(tau * 56.5 + 1.1) + 0.5 * np.sin(tau * 110.0 + 0.4)
           + 0.25 * np.sin(tau * 165.0 + 2.0))
    hum = np.tanh(0.9 * hum) / 1.2
    wobble = (1.0 + 0.04 * np.sin(tau * 0.5 + 0.3) + 0.03 * np.sin(tau * 1.5 + 1.7)
              + 0.025 * np.sin(tau * 2.5 + 4.1) + 0.02 * np.sin(tau * 11.0 + 2.6))
    body = (0.85 * noise + 0.55 * hum) * wobble
    # Memoryless soft limiter (periodic in, periodic out), then set the level.
    body = np.tanh(0.55 * body) / 0.55
    body *= 10.0 ** (-11.0 / 20.0) / np.sqrt(np.mean(body ** 2))
    peak = np.max(np.abs(body))
    ceiling = 10.0 ** (-3.5 / 20.0)
    if peak > ceiling:
        body *= ceiling / peak
    return body


def phaser_fire():
    """A phaser array's discharge (Issue #272): a sustained, warbling beam rather than a zap.

    A 620 Hz carrier and its 2nd/3rd partials, frequency-modulated at 38 Hz (the warble a sweeping
    emitter strip makes) and slowly rising a few percent over the shot, under an amplitude flutter
    at 23 Hz; a band-passed 1.8-6 kHz sizzle bed at a fifth of the level; a short bright attack
    click. Held near full level for most of its length, then released over the last 180 ms, so it
    reads as a beam that burns for a moment rather than one that fires and is gone.
    """
    rng = np.random.default_rng(1272)
    dur = 0.66
    n = n_of(dur)
    t = times(n)
    carrier = 620.0 * (1.0 + 0.06 * t / dur)
    phase = sweep_phase(carrier) + 2.2 * np.sin(2.0 * np.pi * 38.0 * t)
    tone = np.sin(phase) + 0.45 * np.sin(2.0 * phase + 0.4) + 0.22 * np.sin(3.0 * phase + 1.1)
    flutter = 0.78 + 0.22 * np.sin(2.0 * np.pi * 23.0 * t)
    hold = ramp(t, 0.012) * np.clip((dur - t) / 0.18, 0.0, 1.0)
    beam = np.tanh(1.3 * tone) * flutter * hold
    sizzle = bandpass(rng.standard_normal(n), 1800.0, 6000.0) * hold * 0.2
    click = highpass(rng.standard_normal(n), 2500.0) * np.exp(-t / 0.008) * 0.8
    return finish(beam + sizzle + click, PEAK_DBFS["phaser_fire"], 4.0, 60.0, limit=1.0)


def tractor_engage():
    rng = np.random.default_rng(8168)
    dur = 0.76
    n = n_of(dur)
    t = times(n)
    latch = 0.30
    charge_f = 140.0 * (620.0 / 140.0) ** np.clip(t / latch, 0.0, 1.0)
    phase = sweep_phase(charge_f)
    charge = (np.sin(phase) + 0.45 * np.sin(2.0 * phase + 0.6) + 0.25 * np.sin(3.0 * phase + 1.9)) \
        * ramp(t, latch * 0.9) ** 1.5 * np.where(t < latch, 1.0, np.exp(-(t - latch) / 0.08))
    shimmer = bandpass(rng.standard_normal(n), 1500.0, 5000.0) \
        * (0.6 + 0.4 * np.sin(2.0 * np.pi * 9.0 * t)) \
        * ramp(t, latch) * np.where(t < latch, 1.0, np.exp(-(t - latch) / 0.12))
    click = highpass(rng.standard_normal(n), 2500.0) * exp_env(t, 0.004, latch)
    thunk = np.sin(sweep_phase(60.0 + 35.0 * np.exp(-np.maximum(t - latch, 0.0) / 0.03))) \
        * ramp(t, 0.003, latch) * exp_env(t, 0.06, latch)
    ping = np.zeros(n)
    for hz, amp, tau in ((1320.0, 0.8, 0.12), (1985.0, 0.45, 0.08), (1327.0, 0.4, 0.10)):
        ping += amp * np.sin(2.0 * np.pi * hz * t + rng.uniform(0, 6.28)) * ramp(t, 0.002, latch) \
            * exp_env(t, tau, latch)
    vibrato = 0.004 * np.sin(2.0 * np.pi * 6.0 * t)
    held = (np.sin(2.0 * np.pi * 311.0 * t * (1.0 + vibrato))
            + 0.7 * np.sin(2.0 * np.pi * 466.0 * t * (1.0 + vibrato) + 0.9)) \
        * ramp(t, 0.02, latch) * exp_env(t, 0.2, latch)
    mix = 0.55 * charge + 0.3 * shimmer + 0.5 * click + 0.9 * thunk + 0.4 * ping + 0.45 * held
    return finish(mix, PEAK_DBFS["tractor_engage"], 4.0, 120.0)


def tractor_loop():
    """Exactly periodic over LOOP_SAMPLES (2.000 s), by the same construction as thruster_loop."""
    rng = np.random.default_rng(9168)
    n = LOOP_SAMPLES
    t = times(n)
    freqs = np.fft.rfftfreq(n, 1.0 / SR)
    f = np.maximum(freqs, 1.0)
    band = (1.0 / np.sqrt(1.0 + (1500.0 / f) ** 4)) / np.sqrt(1.0 + (f / 5000.0) ** 4)
    spectrum = (rng.standard_normal(len(f)) + 1j * rng.standard_normal(len(f))) * band
    spectrum[0] = 0.0
    spectrum[-1] = spectrum[-1].real
    shimmer = np.fft.irfft(spectrum, n)
    shimmer /= np.std(shimmer)
    # Hum: integer cycles in 2 s (80 Hz = 160, 81.5 Hz = 163 -> a 1.5 Hz beat, 3 whole cycles).
    tau = 2.0 * np.pi * t
    hum = (np.sin(tau * 80.0) + 0.5 * np.sin(tau * 81.5 + 0.8) + 0.55 * np.sin(tau * 160.0 + 0.3)
           + 0.3 * np.sin(tau * 240.0 + 1.4) + 0.2 * np.sin(tau * 400.0 + 2.2))
    hum = np.tanh(0.8 * hum) / 1.1
    throb = 1.0 + 0.12 * np.sin(tau * 4.0 + 0.5)
    tremolo = 0.7 + 0.3 * np.sin(tau * 6.0 + 1.3)
    body = 0.8 * hum * throb + 0.35 * shimmer * tremolo
    body = np.tanh(0.6 * body) / 0.6
    body *= 10.0 ** (-14.0 / 20.0) / np.sqrt(np.mean(body ** 2))
    peak = np.max(np.abs(body))
    ceiling = 10.0 ** (-4.0 / 20.0)
    if peak > ceiling:
        body *= ceiling / peak
    return body


def tractor_break():
    rng = np.random.default_rng(10168)
    dur = 0.94
    n = n_of(dur)
    t = times(n)
    crack = highpass(rng.standard_normal(n), 1800.0) * (np.exp(-t / 0.003) + 0.3 * np.exp(-t / 0.025))
    whine_f = 160.0 + (1400.0 - 160.0) * np.exp(-t / 0.16)
    whine_phase = sweep_phase(whine_f)
    whine = np.sin(whine_phase + (0.3 + 2.5 * np.exp(-t / 0.08)) * np.sin(2.0 * np.pi * 57.0 * t)) \
        * ramp(t, 0.004) * np.exp(-t / 0.22)
    twang_f = 110.0 + 110.0 * np.exp(-t / 0.25)
    twang_phase = sweep_phase(twang_f)
    twang = (np.tanh(1.4 * np.sin(twang_phase)) + 0.6 * np.sin(1.012 * twang_phase + 0.7)) \
        * ramp(t, 0.003) * np.exp(-t / 0.3)
    whoosh = sweep_filter(rng.standard_normal(n), 4000.0 * (500.0 / 4000.0) ** np.clip(t / 0.6, 0, 1),
                          "bandpass") * ramp(t, 0.01) * np.exp(-t / 0.18)
    hum = np.sin(2.0 * np.pi * 80.0 * t) * np.exp(-t / 0.12)
    pops = np.zeros(n)
    add_pops(pops, rng, 60.0, 0.15, 0.01, 0.5, (1500.0, 6000.0), (0.001, 0.003), (0.15, 0.5))
    mix = 0.9 * crack + 0.6 * whine + 0.7 * twang + 0.8 * whoosh + 0.4 * hum + 0.7 * pops
    return finish(mix, PEAK_DBFS["tractor_break"], 3.0, 200.0, limit=1.0)


def build_cues():
    """Returns {name: float64 mono PCM at SR} for every cue."""
    return {
        "beam_discharge_1": beam_discharge(1168, 0.46, 3000.0, 350.0, 0.060, 180.0, 230.0, 137.0,
                                           1200.0, PEAK_DBFS["beam_discharge_1"]),
        "beam_discharge_2": beam_discharge(2168, 0.44, 2700.0, 320.0, 0.070, 160.0, 187.0, 151.0,
                                           1000.0, PEAK_DBFS["beam_discharge_2"]),
        "beam_impact_1": beam_impact(1268, 0.34, 2600.0, 900.0, 2500.0, 10000.0, 380.0,
                                     PEAK_DBFS["beam_impact_1"]),
        "beam_impact_2": beam_impact(2268, 0.30, 2900.0, 1000.0, 3000.0, 11000.0, 330.0,
                                     PEAK_DBFS["beam_impact_2"]),
        "shield_impact_1": shield_impact(1368, 0.64, 1.00, 2.0, 5.0, PEAK_DBFS["shield_impact_1"]),
        "shield_impact_2": shield_impact(2368, 0.60, 1.06, 3.5, 7.0, PEAK_DBFS["shield_impact_2"]),
        "shield_collapse": shield_collapse(),
        "torpedo_launch": torpedo_launch(),
        "projectile_impact": projectile_impact(),
        "explosion": explosion(),
        "thruster_loop": thruster_loop(),
        "phaser_fire": phaser_fire(),
        "tractor_engage": tractor_engage(),
        "tractor_loop": tractor_loop(),
        "tractor_break": tractor_break(),
    }


# --- Encoding -----------------------------------------------------------------------------------

def _ogg_crc_table():
    table = []
    for i in range(256):
        r = i << 24
        for _ in range(8):
            r = ((r << 1) ^ 0x04C11DB7) & 0xFFFFFFFF if r & 0x80000000 else (r << 1) & 0xFFFFFFFF
        table.append(r)
    return table


_CRC_TABLE = _ogg_crc_table()


def _ogg_crc(page):
    crc = 0
    for byte in page:
        crc = ((crc << 8) & 0xFFFFFFFF) ^ _CRC_TABLE[((crc >> 24) & 0xFF) ^ byte]
    return crc


def pin_ogg_serial(data, serial=OGG_SERIAL):
    """Rewrites every page's stream serial number to a constant and recomputes the page CRCs."""
    out = bytearray()
    pos = 0
    while pos < len(data):
        if data[pos:pos + 4] != b"OggS":
            raise ValueError("not an Ogg stream at byte %d" % pos)
        segments = data[pos + 26]
        size = 27 + segments + sum(data[pos + 27:pos + 27 + segments])
        page = bytearray(data[pos:pos + size])
        page[14:18] = serial.to_bytes(4, "little")
        page[22:26] = b"\0\0\0\0"
        page[22:26] = _ogg_crc(page).to_bytes(4, "little")
        out += page
        pos += size
    return bytes(out)


def encode(name, pcm, workdir):
    """Quantises to 16 bit, encodes with ffmpeg/libvorbis, and pins the Ogg serial.

    Vorbis reshapes transients, so the decoded peak can sit a dB or so off the normalised one.
    One-shots therefore get up to three calibration passes: decode, compare the decoded peak with
    the PEAK_DBFS target, rescale and re-encode, and keep the pass that landed closest. Everything
    is deterministic, so the result is too.
    """
    wav = Path(workdir) / (name + ".wav")
    raw = Path(workdir) / (name + ".ogg")
    best, best_error = None, None
    for attempt in range(4):
        sf.write(str(wav), pcm, SR, subtype="PCM_16")
        subprocess.run(
            ["ffmpeg", "-v", "error", "-y", "-fflags", "+bitexact", "-flags:a", "+bitexact",
             "-i", str(wav), "-c:a", "libvorbis", "-q:a", str(VORBIS_QUALITY[name]), "-ac", "1",
             "-ar", str(SR), str(raw)], check=True)
        data = pin_ogg_serial(raw.read_bytes())
        if name not in PEAK_DBFS:
            best = data
            break
        raw.write_bytes(data)
        decoded, _ = sf.read(str(raw), dtype="float64")
        error_db = PEAK_DBFS[name] - 20.0 * np.log10(np.max(np.abs(decoded)))
        if best is None or abs(error_db) < best_error:
            best, best_error = data, abs(error_db)
        if abs(error_db) <= 0.3 or np.max(np.abs(pcm)) * 10.0 ** (error_db / 20.0) > 0.95:
            break
        pcm = pcm * 10.0 ** (error_db / 20.0)
    (OUTPUT_DIR / (name + ".ogg")).write_bytes(best)
    return len(best)


# --- Verification -------------------------------------------------------------------------------

def ogg_granule(path):
    """Granule position (total decoded samples) of the last Ogg page."""
    data = Path(path).read_bytes()
    pos, granule = 0, 0
    while pos < len(data):
        segments = data[pos + 26]
        granule = int.from_bytes(data[pos + 6:pos + 14], "little", signed=True)
        pos += 27 + segments + sum(data[pos + 27:pos + 27 + segments])
    return granule


def verify():
    total = 0
    print("%-19s %7s %6s %6s %6s %5s %7s %s" % (
        "file", "bytes", "sec", "peak", "rms", "cent", "t-30dB", "band % (<200 .8k 2.5k 6k >6k)"))
    for name, ceiling in CEILING.items():
        path = OUTPUT_DIR / (name + ".ogg")
        size = path.stat().st_size
        total += size
        pcm, rate = sf.read(str(path), dtype="float64")
        assert rate == SR and pcm.ndim == 1, name + ": expected mono 44.1 kHz"
        granule = ogg_granule(path)
        assert granule == len(pcm), "%s granule %d != decoded %d" % (name, granule, len(pcm))
        seconds = len(pcm) / SR
        if ceiling is None:
            assert len(pcm) == LOOP_SAMPLES, "%s: %d samples, want %d" % (name, len(pcm), LOOP_SAMPLES)
        else:
            assert seconds <= ceiling, "%s: %.3f s over the %.2f s ceiling" % (name, seconds, ceiling)
        assert np.max(np.abs(pcm)) < 1.0, name + " clips"
        spectrum = np.abs(np.fft.rfft(pcm)) ** 2
        freqs = np.fft.rfftfreq(len(pcm), 1.0 / SR)
        centroid = float(np.sum(freqs * spectrum) / np.sum(spectrum))
        edges = [0, 200, 800, 2500, 6000, SR]
        bands = [100.0 * spectrum[(freqs >= a) & (freqs < b)].sum() / spectrum.sum()
                 for a, b in zip(edges[:-1], edges[1:])]
        window = n_of(0.005)
        env = np.sqrt(np.convolve(pcm ** 2, np.ones(window) / window, mode="same"))
        above = np.nonzero(env > env.max() * 10.0 ** (-30.0 / 20.0))[0]
        t30 = above[-1] / SR
        print("%-19s %7d %6.3f %6.1f %6.1f %5.0f %7.3f %s" % (
            name, size, seconds, 20 * np.log10(np.max(np.abs(pcm))),
            20 * np.log10(np.sqrt(np.mean(pcm ** 2))), centroid, t30,
            " ".join("%5.1f" % b for b in bands)))
        if ceiling is None:
            step = np.sqrt(np.mean(np.diff(pcm) ** 2))
            seam = abs(pcm[0] - pcm[-1])
            print("  loop seam: |first-last| = %.5f, rms step = %.5f, ratio = %.2f" % (
                seam, step, seam / step))
    print("total: %d bytes (%.1f KB)" % (total, total / 1024.0))


def main():
    if "--verify" in sys.argv[1:]:
        verify()
        return
    if shutil.which("ffmpeg") is None:
        raise SystemExit("ffmpeg (with libvorbis) is required on PATH")
    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    total = 0
    with tempfile.TemporaryDirectory() as workdir:
        only = [arg.split("=", 1)[1] for arg in sys.argv[1:] if arg.startswith("--only=")]
        for name, pcm in build_cues().items():
            # --only=NAME re-renders one cue and leaves every other committed file untouched: a
            # different numpy or libvorbis build re-renders the others to different bytes, and a new
            # cue (Issue #272's phaser_fire) should not churn files nobody changed.
            if only and name not in only:
                continue
            size = encode(name, pcm, workdir)
            total += size
            print("%-19s %7d bytes" % (name + ".ogg", size))
    print("total: %d bytes (%.1f KB)" % (total, total / 1024.0))


if __name__ == "__main__":
    main()
