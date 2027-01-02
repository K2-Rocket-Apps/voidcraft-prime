"""The one timing table for the shipyard show, and the easing every moving part uses.

Nothing here knows about Blender: a pose is a function of seconds, so the film (24 fps), the game clips (30 fps) and
the sound all read the same numbers. Run it to check the table and write timeline.json.
"""
import json
import sys
from pathlib import Path

FILM_FPS, GAME_FPS = 24, 30

# key, #812 part, seconds, what happens
STEPS = (
    ('outside', 'SY1', 14.0, 'Cliff hangar at night: roof strip, split doors, holo-sign with queue, lit wall slits'),
    ('gallery', 'SY8', 8.0, 'Side door opens; up to the glass gallery looking down into the bay'),
    ('dim', 'SY7', 4.0, 'Bay lights dim'),
    ('hologram', 'SY7', 7.0, 'Blue wireframe of the ship flickers up over the pad'),
    ('arms_in', 'SY7', 7.0, 'Gantries slide out and six big arms swing in, tips glowing'),
    ('frame', 'SY7', 18.0, 'Frame laid beam by beam with welding sparks'),
    ('plates', 'SY7', 36.0, 'Conveyors feed hull plates; arms grab, spin and fit them'),
    ('systems', 'SY7', 14.0, 'Small arms fit systems; panel lights blink on'),
    ('cough', 'SY7', 6.0, 'Engines give one test cough of blue flame'),
    ('finished', 'SY7', 6.0, 'Hologram fades out, arms park, bay lights come back'),
    ('clamp', 'SY9', 4.0, 'Carrier rises and clamps under the ship'),
    ('roll', 'SY9', 10.0, 'Carrier rolls the ship along the rail into her bay'),
    ('ready', 'SY4', 4.0, 'Sign flashes Ready, Bay 06'),
    ('doors', 'SY6', 8.0, 'Pilot aboard; the bay doors grind open for that pilot only'),
    ('fly_out', 'SY6', 10.0, 'Ship lifts and flies out into daylight'),
    ('shield', 'SY6', 6.0, 'Shield shimmer shows the 120 seconds of protection ticking down'),
)
KEYS = [s[0] for s in STEPS]
START = {key: sum(s[2] for s in STEPS[:i]) for i, key in enumerate(KEYS)}
LENGTH = {s[0]: s[2] for s in STEPS}
END = {key: START[key] + LENGTH[key] for key in KEYS}
TOTAL = sum(LENGTH.values())


def clamp(x):
    return max(0.0, min(1.0, x))


def at(t, begin, length):
    """How far `t` is through a span, 0 before it and 1 after it."""
    return clamp((t - begin) / length)


def smooth(x):
    """Minimum jerk: starts and stops with no speed and no acceleration, as a servo with real mass does."""
    x = clamp(x)
    return x * x * x * (x * (6 * x - 15) + 10)


def heavy(x, overshoot=0.035):
    """A heavy part arriving: smooth travel for 80% of the span, past its mark by `overshoot`, then settled back."""
    x = clamp(x)
    travel = smooth(x / 0.8)
    return travel + overshoot * smooth((x - 0.55) / 0.25) * (1 - smooth((x - 0.8) / 0.2))


def table():
    return {'film_fps': FILM_FPS, 'game_fps': GAME_FPS, 'total_seconds': TOTAL,
            'steps': [{'step': k, 'part': p, 'start': START[k], 'seconds': s, 'film_frames': round(s * FILM_FPS),
                       'game_frames': round(s * GAME_FPS) + 1, 'what': w} for k, p, s, w in STEPS]}


def check():
    assert len(set(KEYS)) == len(KEYS)
    assert {s[1] for s in STEPS} == {'SY1', 'SY4', 'SY6', 'SY7', 'SY8', 'SY9'}
    for ease in (smooth, heavy):
        assert abs(ease(0)) < 1e-9 and abs(ease(1) - 1) < 1e-9 and ease(-1) == ease(0) and ease(2) == ease(1)
    assert 1.02 < max(heavy(i / 500) for i in range(501)) < 1.05
    # The game's rig reader takes 2 to 600 frames a clip.
    assert all(2 <= s['game_frames'] <= 600 for s in table()['steps'] if s['step'] != 'plates')
    for s in table()['steps']:
        print(f"{s['start']:6.1f}s  {s['seconds']:5.1f}s  {s['part']}  {s['step']:9} game frames {s['game_frames']}")
    print(f'total {TOTAL:.0f} s, {round(TOTAL * FILM_FPS)} film frames')


if __name__ == '__main__':
    check()
    if len(sys.argv) > 1:
        Path(sys.argv[1]).write_text(json.dumps(table(), indent=1) + '\n', encoding='utf8', newline='\n')
