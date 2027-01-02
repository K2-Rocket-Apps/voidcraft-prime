"""Sound for the shipyard show: every cue layered from real CC0 recordings or Voidcraft's own sounds, then mixed.

Cue times come from timeline.py and the build plan, so sound and picture cannot drift apart. Writes one mono .ogg a
cue (ready for the game), SOURCES.md naming every recording used, and show.wav for the film.

    python sound.py <folder of CC0 packs> <repo> <plan.json> <out folder>
"""
import json
import sys
from pathlib import Path

import numpy as np
import soundfile as sf
from scipy.signal import butter, fftconvolve, resample_poly, sosfilt

import timeline as tl

HZ = 48000
S, E = tl.START, tl.END
PACKS = {'rd-metal': '100 CC0 metal and wood SFX, rubberduck', 'rd-loops': '30 CC0 SFX loops, rubberduck',
         'rd-100': '100 CC0 SFX, rubberduck', 'rd-scifi': '50 CC0 sci-fi SFX, rubberduck',
         'kenney-scifi': 'Sci-Fi Sounds, Kenney', 'oga-mechanical': 'Mechanical Sounds, OpenGameArt',
         'oga-electricity': 'Electricity, faxcorp', 'game': "Voidcraft's own sounds"}


class Sources:
    def __init__(self, packs, repo):
        self.where = {}
        for pack in PACKS:
            root = (Path(repo) / 'modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds' if pack == 'game'
                    else Path(packs) / pack)
            for f in root.rglob('*'):
                if f.suffix.lower() in ('.ogg', '.wav', '.flac') and 'prev' not in f.name:
                    key = f.relative_to(root).with_suffix('').as_posix() if pack == 'game' else f.stem
                    self.where[pack, key] = f
        self.used, self.kept = {}, {}

    def get(self, cue, pack, name):
        self.used.setdefault(cue, []).append((pack, name))
        if (pack, name) not in self.kept:
            x, rate = sf.read(self.where[pack, name], dtype='float64', always_2d=True)
            x = resample_poly(x.mean(1), HZ, rate) if rate != HZ else x.mean(1)
            self.kept[pack, name] = x / max(1e-6, np.abs(x).max())
        return self.kept[pack, name]


def passed(x, kind, hz):
    return sosfilt(butter(2, hz, kind, fs=HZ, output='sos'), x)


def layer(src, cue, pack, name, pitch=1.0, gain=1.0, start=0.0, length=None, low=None, high=None, fade=0.03, rise=0.003):
    """One recording: pitched by resampling, looped with a crossfade when `length` is longer than it, filtered, faded."""
    x = src.get(cue, pack, name)
    x = np.interp(np.arange(0, len(x) - 1, pitch), np.arange(len(x)), x)
    if length:
        need, lap = int(length * HZ), min(len(x) // 4, int(0.12 * HZ))
        out = x.copy()
        while len(out) < need:
            ramp = np.linspace(0, 1, lap)
            out = np.concatenate([out[:-lap], out[-lap:] * np.sqrt(1 - ramp) + x[:lap] * np.sqrt(ramp), x[lap:]])
        x = out[:need]
    if low:
        x = passed(x, 'lowpass', low)
    if high:
        x = passed(x, 'highpass', high)
    x = x.copy()
    a, b = min(len(x), int(rise * HZ)), min(len(x), int(fade * HZ))
    x[:a] *= np.linspace(0, 1, a)
    x[len(x) - b:] *= np.linspace(1, 0, b) ** 1.5
    return np.concatenate([np.zeros(int(start * HZ)), x * gain])


def stack(*layers):
    out = np.zeros(max(len(x) for x in layers))
    for x in layers:
        out[:len(x)] += x
    return out / max(1e-6, np.abs(out).max()) * 0.89


def cues(src):
    """Every cue by name. Layers are (pack, recording, options)."""
    made = {}

    def cue(name, *parts):
        made[name] = stack(*(layer(src, name, pack, rec, **opts) for pack, rec, opts in parts))
    cue('yard_hum_loop', ('kenney-scifi', 'spaceEngineLow_000', dict(pitch=0.55, length=12, low=420, rise=0.5, fade=0.5)),
        ('game', 'combat/reactor_hum', dict(pitch=0.7, gain=0.45, length=12, low=700, rise=0.5, fade=0.5)))
    cue('room_tone_loop', ('rd-loops', 'ambient_01', dict(pitch=0.6, length=14, low=900, rise=0.8, fade=0.8)),
        ('game', 'combat/vent_loop', dict(pitch=0.6, gain=0.35, length=14, low=1200, rise=0.8, fade=0.8)))
    cue('side_door', ('game', 'combat/door_open', dict(pitch=0.85)), ('rd-metal', 'metal_open_01', dict(pitch=0.7, gain=0.4, start=0.1)))
    cue('lights_down', ('game', 'combat/system_shutdown', dict(pitch=0.8, fade=0.5)), ('rd-100', 'slam_04', dict(pitch=0.5, gain=0.7)),
        ('rd-100', 'slam_04', dict(pitch=0.47, gain=0.6, start=0.55)), ('rd-100', 'slam_04', dict(pitch=0.44, gain=0.5, start=1.1)))
    cue('hologram_rise', ('game', 'combat/transporter_sensor_scan', dict(pitch=0.8, gain=0.7, fade=0.4)),
        ('kenney-scifi', 'forceField_002', dict(pitch=0.5, gain=0.6)), ('game', 'combat/console_open', dict(gain=0.6, start=0.2)))
    cue('hologram_loop', ('game', 'combat/console_loop', dict(pitch=1.2, length=8, high=250, rise=0.3, fade=0.3)))
    cue('hologram_fade', ('game', 'combat/transporter_dematerialize', dict(pitch=0.9, gain=0.8, fade=0.6)))
    cue('gantry_move', ('game', 'combat/turret_traverse_capital', dict(pitch=0.72, length=2.6, rise=0.25, fade=0.6)),
        ('rd-loops', 'rolling', dict(pitch=0.5, gain=0.5, length=2.6, low=1500, rise=0.25, fade=0.6)))
    for i, pitch in enumerate((0.92, 1.05, 1.18)):
        cue(f'arm_servo_{i + 1}', ('game', 'combat/turret_traverse_standard', dict(pitch=pitch, length=1.1, rise=0.06, fade=0.3)),
            ('kenney-scifi', f'engineCircular_00{i}', dict(pitch=1.5 * pitch, gain=0.25, length=1.1, high=500, rise=0.1, fade=0.4)),
            ('oga-mechanical', 'lightclunk1', dict(pitch=pitch, gain=0.5, start=1.0)))
        cue(f'small_servo_{i + 1}', ('game', 'combat/turret_traverse_light', dict(pitch=1.25 * pitch, length=0.55, rise=0.04, fade=0.2)))
        cue(f'weld_{i + 1}', ('oga-electricity', 'snaploop', dict(pitch=1.1 * pitch, length=0.85, high=900, fade=0.12)),
            ('oga-electricity', 'crackleelectricityloop', dict(pitch=0.9 * pitch, gain=0.8, length=0.85, high=400, fade=0.12)),
            ('rd-loops', 'noise_02', dict(pitch=1.2, gain=0.25, length=0.85, high=2500, fade=0.2)))
        cue(f'weld_cool_{i + 1}', ('game', 'combat/weapon_vent', dict(pitch=1.15 * pitch, gain=0.9, length=1.2, high=1500, fade=1.0)),
            ('rd-loops', 'water_boiling', dict(pitch=1.6, gain=0.3, length=1.2, high=2500, fade=1.0)))
        cue(f'plate_clunk_{i + 1}', ('rd-metal', 'metal_slam_01', dict(pitch=0.55 * pitch)), ('kenney-scifi', f'impactMetal_00{i}', dict(pitch=0.5 * pitch, gain=0.8)),
            ('game', 'combat/collision_landing_thud', dict(pitch=1.0 * pitch, gain=0.75, low=400)), ('rd-metal', 'metal_falling_01', dict(pitch=0.6, gain=0.2, start=0.05)))
        cue(f'beam_clank_{i + 1}', ('oga-mechanical', 'clank1', dict(pitch=0.7 * pitch)), ('rd-metal', f'metal_hit_0{i + 2}', dict(pitch=0.6 * pitch, gain=0.7)),
            ('rd-100', 'metal_12', dict(pitch=0.7 * pitch, gain=0.35)))
        cue(f'system_fit_{i + 1}', ('oga-mechanical', 'lightclunk2', dict(pitch=0.9 * pitch)), ('rd-metal', f'tools_0{i + 4}', dict(pitch=0.9, gain=0.6, start=0.06)))
    for i in range(4):
        cue(f'panel_on_{i + 1}', ('rd-scifi', f'terminal_0{i + 1}', dict(pitch=1.0)), ('rd-100', 'switch_01', dict(gain=0.5)))
    cue('conveyor_loop', ('rd-loops', 'machine_08', dict(pitch=0.7, length=9, low=2600, rise=0.4, fade=0.4)),
        ('game', 'combat/machinery_loop', dict(pitch=0.8, gain=0.6, length=9, rise=0.4, fade=0.4)), ('rd-loops', 'rolling', dict(pitch=0.8, gain=0.35, length=9, rise=0.4, fade=0.4)))
    cue('engine_cough', ('game', 'engine/cough_1', dict(pitch=0.9)), ('game', 'engine/cough_2', dict(pitch=0.85, gain=0.8, start=0.55)),
        ('kenney-scifi', 'thrusterFire_002', dict(pitch=0.65, gain=1.0, start=1.2, length=1.5, rise=0.05, fade=1.0)),
        ('rd-scifi', 'explosion_01', dict(pitch=0.6, gain=0.55, start=1.2)), ('game', 'combat/vent_loop', dict(gain=0.3, start=2.2, length=1.6, high=900, fade=1.5)))
    cue('carrier_roll_loop', ('rd-loops', 'rolling', dict(pitch=0.42, length=10, low=900, rise=0.6, fade=0.8)),
        ('game', 'combat/turret_traverse_capital', dict(pitch=0.5, gain=0.6, length=10, low=1600, rise=0.8, fade=0.9)))
    cue('carrier_clamp', ('game', 'combat/tractor_dock_clamp', dict(pitch=0.8)), ('rd-metal', 'metal_close_01', dict(pitch=0.5, gain=0.7)),
        ('game', 'combat/collision_landing_thud', dict(pitch=0.9, gain=0.7, low=300)))
    cue('bay_ready', ('game', 'combat/transporter_complete', dict(pitch=0.9)), ('rd-100', 'bell_02', dict(pitch=0.75, gain=0.35)))
    cue('chamber_doors', ('game', 'combat/door_open', dict(pitch=0.5, length=3.2, fade=0.5)), ('rd-loops', 'machine_11', dict(pitch=0.6, gain=0.5, length=3.2, low=1500, rise=0.1, fade=0.4)),
        ('rd-metal', 'metal_slam_01', dict(pitch=0.4, gain=0.7, start=3.0)))
    cue('bay_doors', ('rd-metal', 'metal_slam_01', dict(pitch=0.32, gain=1.0)), ('game', 'combat/structural_groan', dict(pitch=0.7, gain=0.6, start=0.3)),
        ('game', 'combat/collision_scrape_loop', dict(pitch=0.5, gain=0.6, start=0.9, length=6.0, low=1400, rise=0.4, fade=0.5)),
        ('rd-loops', 'machine_06', dict(pitch=0.5, gain=0.7, start=0.5, length=6.4, low=1200, rise=0.3, fade=0.4)),
        ('kenney-scifi', 'lowFrequency_explosion_000', dict(pitch=0.6, gain=0.8, start=6.8)))
    cue('lift_off', ('kenney-scifi', 'spaceEngineLarge_001', dict(pitch=0.8, length=5, rise=1.2, fade=0.8)), ('game', 'combat/system_startup', dict(pitch=0.8, gain=0.5)))
    cue('fly_out', ('kenney-scifi', 'thrusterFire_001', dict(pitch=0.7, length=9, rise=2.5, fade=3.5)), ('kenney-scifi', 'spaceEngineLarge_003', dict(pitch=0.75, gain=0.8, length=9, rise=1.0, fade=4.0)),
        ('kenney-scifi', 'lowFrequency_explosion_001', dict(pitch=0.4, gain=0.5, start=0.2)))
    cue('shield_on', ('kenney-scifi', 'forceField_003', dict(pitch=0.55)), ('oga-electricity', 'shieldhit', dict(pitch=0.8, gain=0.5)))
    cue('shield_loop', ('oga-electricity', 'shieldloop', dict(pitch=0.6, length=7, low=2200, rise=0.5, fade=0.8)), ('game', 'combat/collision_field_thrum', dict(gain=0.6, length=7, rise=0.5, fade=0.8)))
    cue('shield_tick', ('rd-scifi', 'terminal_07', dict(pitch=0.9)))
    return made


def events(pieces):
    """(seconds, cue, gain in dB, pan -1..1) for the whole film."""
    out = [(0.0, 'yard_hum_loop', -13, 0), (5.2, 'yard_hum_loop', -11, 0)]
    out += [(t, 'room_tone_loop', -20, 0) for t in np.arange(S['gallery'] + 3, S['fly_out'] + 4, 13.2)]
    out += [(S['gallery'] + 0.5, 'side_door', -7, -0.2), (S['dim'] + 0.5, 'lights_down', -6, 0), (S['hologram'] + 0.5, 'hologram_rise', -7, 0)]
    out += [(t, 'hologram_loop', -25, 0) for t in np.arange(S['hologram'] + 2, S['finished'] - 1, 7.5)]
    out += [(S['arms_in'] + d, 'gantry_move', -8, p) for d, p in ((0.2, 0.4), (1.5, -0.3), (2.9, 0.2), (4.1, -0.5))]
    out += [(t, 'conveyor_loop', -19, p) for t in np.arange(S['frame'] - 1, S['systems'] - 4, 8.4) for p in (0,)]
    for n, q in enumerate(pieces):
        v, side = n % 3 + 1, 0.55 if q['arm'] % 2 == 0 else -0.55
        small = q['stage'] == 'systems'
        out.append((q['pick'] + 0.05, f'small_servo_{v}' if small else f'arm_servo_{v}', -20 if small else -17, side))
        hit = {'frame': 'beam_clank', 'systems': 'system_fit'}.get(q['stage'], 'plate_clunk')
        out.append((q['fit'], f'{hit}_{v}', {'beam_clank': -11, 'system_fit': -12, 'plate_clunk': -8}[hit], side * 0.6))
        out.append((q['fit'] + 0.03, f'weld_{v}', -20 if small else -13, side * 0.6))
        if not small:
            out.append((q['fit'] + 0.8, f'weld_cool_{v}', -23, side * 0.6))
    for n in range(0, len(pieces), 4):
        out.append((S['systems'] + 2.0 + 10.5 * ((n * 0.618) % 1), f'panel_on_{n // 4 % 4 + 1}', -18, ((n * 0.37) % 1) * 1.2 - 0.6))
    out += [(S['cough'] + 0.78, 'engine_cough', -3, 0.1), (S['finished'] - 0.2, 'chamber_doors', -11, -0.2), (S['finished'] + 0.5, 'hologram_fade', -10, 0),
            (S['finished'] + 1.2, 'gantry_move', -15, 0.3), (S['clamp'] + 2.6, 'carrier_clamp', -5, 0.1), (S['roll'], 'carrier_roll_loop', -9, 0),
            (S['roll'] + 9.5, 'carrier_clamp', -11, 0.2), (S['ready'] + 0.4, 'bay_ready', -8, 0), (S['doors'] + 0.5, 'bay_doors', -4, 0),
            (S['fly_out'], 'lift_off', -7, 0.2), (S['fly_out'] + 4, 'fly_out', -3, 0), (S['shield'] - 1.5, 'shield_on', -8, 0), (S['shield'] - 1, 'shield_loop', -17, 0)]
    return out + [(S['shield'] + i, 'shield_tick', -21, 0) for i in range(6)]


def mix(made, plays):
    n = int((tl.TOTAL + 0.5) * HZ)
    dry = np.zeros((n, 2))
    for when, name, db, pan in plays:
        x, i = made[name] * 10 ** (db / 20), int(when * HZ)
        x = x[:max(0, n - i)]
        dry[i:i + len(x), 0] += x * np.cos((pan + 1) * np.pi / 4)
        dry[i:i + len(x), 1] += x * np.sin((pan + 1) * np.pi / 4)
    # The hangar's echo: 2.4 s of decaying filtered noise, nearly gone for the shots outside.
    rng, t = np.random.default_rng(812), np.arange(int(2.4 * HZ)) / HZ
    wet = np.zeros_like(dry)
    for c in (0, 1):
        room = passed(rng.normal(0, 1, len(t)) * np.exp(-t * 2.9), 'lowpass', 3200)
        room[:int(0.02 * HZ)] = 0
        wet[:, c] = fftconvolve(dry[:, c], room / np.sqrt((room ** 2).sum()))[:n]
    time = np.arange(n) / HZ
    inside = np.interp(time, [0, S['gallery'] + 2.9, S['gallery'] + 3.1, S['fly_out'] + 3.9, S['fly_out'] + 4.1, tl.TOTAL], [0.06, 0.06, 0.30, 0.30, 0.10, 0.06])
    out = dry + wet * inside[:, None]
    out *= 0.9 / np.percentile(np.abs(out), 99.95)
    out = np.tanh(out * 0.95)
    tail = int(1.2 * HZ)
    out[-tail:] *= np.linspace(1, 0, tail)[:, None]
    return out


def main():
    packs, repo, plan, out = sys.argv[1:5]
    out = Path(out)
    (out / 'cues').mkdir(parents=True, exist_ok=True)
    src = Sources(packs, repo)
    made = cues(src)
    plays = events(json.loads(Path(plan).read_text(encoding='utf8'))['pieces'])
    assert {p[1] for p in plays} == set(made), set(made) ^ {p[1] for p in plays}
    for name, x in made.items():
        assert np.isfinite(x).all() and np.sqrt((x ** 2).mean()) > 0.005, name + ' is silent'
        # In pieces: libsndfile overflows its stack on Windows when a long Ogg is written in one call.
        with sf.SoundFile(out / 'cues' / f'{name}.ogg', 'w', HZ, 1, format='OGG', subtype='VORBIS') as f:
            for i in range(0, len(x), 8192):
                f.write(x[i:i + 8192])
    lines = ['# Where the shipyard sounds come from', '', 'Every cue is layered from these recordings. All packs are CC0.', '',
             '| Cue | Recordings |', '| --- | --- |']
    lines += [f"| `{k}` | {', '.join(sorted({f'{PACKS[p]}: `{n}`' for p, n in v}))} |" for k, v in src.used.items()]
    (out / 'SOURCES.md').write_text('\n'.join(lines) + '\n', encoding='utf8', newline='\n')
    film = mix(made, plays)
    sf.write(out / 'show.wav', film, HZ, subtype='PCM_16')
    print(f'{len(made)} cues, {len(plays)} plays')
    for key in tl.KEYS:
        part = film[int(S[key] * HZ):int(E[key] * HZ)]
        print(f"{key:9} rms {20 * np.log10(np.sqrt((part ** 2).mean())):6.1f} dB  peak {20 * np.log10(np.abs(part).max()):5.1f} dB")


if __name__ == '__main__':
    main()
