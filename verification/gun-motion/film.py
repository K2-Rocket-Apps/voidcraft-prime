"""How smoothly the handheld guns move, measured and filmed in the real client.

    python verification/gun-motion/film.py <output-dir> [--film] [--keep]

Build first: gradlew -I verification/ax07/launch.gradle axClasspath. The client runs from a disposable copy of the build, so Gradle may be used while it runs.
Writes report.txt and poses.csv, and with --film one mp4 per gun and view. Exits non-zero when the tour did not finish.
Report only: WeaponMotionTest is the gate.
"""
from pathlib import Path
import csv
import json
import math
import os
import shutil
import subprocess
import sys
import tempfile

here = Path(__file__).resolve().parent
root = here.parents[1]
build = root / 'build'
WIDTH, HEIGHT = 960, 540


def snapshot(run):
    """A private copy of every project output on the classpath, with the tour added to it."""
    classes, resources = run / 'classes-client', run / 'resources-main'
    classpath = (build / 'ax.cp').read_text()
    launch = (root / '.gradle/loom-cache/launch.cfg').read_text()
    moved = [(build / 'classes/java/client', classes), (build / 'resources/main', resources)]
    for entry in classpath.split(os.pathsep):
        old = Path(entry)
        if old.is_relative_to(build) and old.exists() and old not in [m[0] for m in moved]:
            moved.append((old, run / 'runtime' / old.relative_to(build)))
    for old, new in moved:
        new.parent.mkdir(parents=True, exist_ok=True)
        (shutil.copytree if old.is_dir() else shutil.copyfile)(old, new)
        classpath = classpath.replace(str(old), str(new))
        launch = launch.replace(str(old), str(new))
    (run / 'launch.cfg').write_text(launch)
    mod = resources / 'fabric.mod.json'
    data = json.loads(mod.read_text(encoding='utf-8'))
    data['entrypoints']['client'].append('dev.voidcraft.adapter.fabric.client.personal.GunMotionTour')
    data['mixins'].append('axbench.mixins.json')
    mod.write_text(json.dumps(data), encoding='utf-8')
    (resources / 'axbench.mixins.json').write_text(json.dumps({
        'required': True, 'minVersion': '0.8', 'package': 'dev.voidcraft.axbench',
        'compatibilityLevel': 'JAVA_17', 'client': ['BackgroundWindow'], 'injectors': {'defaultRequire': 1}}))
    sources = []
    for source in (here / 'GunMotionTour.java.txt', here.parent / 'ax07/BackgroundWindow.java.txt'):
        sources.append(run / source.name.removesuffix('.txt'))
        shutil.copyfile(source, sources[-1])
    subprocess.run(['javac', arguments(run / 'compile.args', ['-proc:none', '-nowarn', '-classpath', classpath, '-d',
                                                              classes, *sources])], check=True)
    return classpath


def arguments(path, tokens):
    path.write_text('\n'.join('"' + str(t).replace('\\', '\\\\') + '"' for t in tokens))
    return '@' + str(path)


def report(rows):
    """What a viewer would see jump: between two frames, scaled down to a 1/60 s frame where a frame took longer."""
    lines = []
    takes = {}
    for gun, view, *numbers in rows:
        if 'nan' not in numbers:
            takes.setdefault((gun, view), []).append([float(n) for n in numbers])
    for (gun, view), frames in takes.items():
        turn = jolt = 0.0
        walking = frozen = 0
        previous = None
        for a, b in zip(frames, frames[1:]):
            dt = b[0] - a[0]
            if not 0 < dt < 1.5:
                previous = None
                continue
            dot = max(-1.0, min(1.0, sum(p * q for p, q in zip(a[4:7], b[4:7]))))
            turn = max(turn, math.degrees(math.acos(dot)) * min(1, 1 / 3 / dt))
            speed = [(q - p) / dt for p, q in zip(a[1:4], b[1:4])]
            if previous:
                jolt = max(jolt, math.dist(speed, previous) * min(dt, 1 / 3))
            previous = speed
            if 16 < a[0] < 34:
                walking += 1
                frozen += math.dist(a[1:4], b[1:4]) < 1e-4
        lines.append(f'{gun:20} {view:20} {len(frames):5} frames  worst turn in 1/60 s {turn:6.2f} deg  '
                     f'worst jolt {jolt * 100:5.2f} cm  still frames while walking {100 * frozen / max(1, walking):3.0f}%')
    return '\n'.join(lines)


def encode(run, out, rows):
    import imageio_ffmpeg
    size = WIDTH * HEIGHT * 3
    takes = {}
    for index, row in enumerate(rows):
        takes.setdefault((row[0], row[1]), []).append((float(row[2]), index))
    with (run / 'client/capture.rgb').open('rb') as film:
        for (gun, view), frames in takes.items():
            target = out / f'{gun}-{view.lower()}.mp4'
            with subprocess.Popen([imageio_ffmpeg.get_ffmpeg_exe(), '-y', '-loglevel', 'error', '-f', 'rawvideo',
                                   '-pix_fmt', 'rgb24', '-s', f'{WIDTH}x{HEIGHT}', '-framerate', '60', '-i', 'pipe:0',
                                   '-vf', 'vflip', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '20', '-pix_fmt',
                                   'yuv420p', '-movflags', '+faststart', str(target)], stdin=subprocess.PIPE) as ffmpeg:
                at = 0
                for sixtieth in range(int((frames[-1][0] - frames[0][0]) * 3)):
                    stamp = frames[0][0] + sixtieth / 3
                    while at + 1 < len(frames) and frames[at + 1][0] <= stamp:
                        at += 1
                    film.seek(frames[at][1] * size)
                    ffmpeg.stdin.write(film.read(size))
                ffmpeg.stdin.close()
                assert ffmpeg.wait() == 0


def main():
    out = Path(sys.argv[1]).resolve()
    out.mkdir(parents=True, exist_ok=True)
    film = '--film' in sys.argv
    run = Path(tempfile.mkdtemp(prefix='gunfilm-', dir=build))
    print('running from', run, flush=True)
    game = run / 'client'
    game.mkdir()
    classpath = snapshot(run)
    print('copied the build', flush=True)
    (game / 'options.txt').write_text(
        'guiScale:1\nonboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:5\nsimulationDistance:5\n'
        f'maxFps:{60 if film else 240}\nenableVsync:false\nnarrator:0\ntutorialStep:none\nsoundCategory_master:0.0\n')
    with (out / 'client.log').open('w') as log:
        result = subprocess.run(['java', arguments(run / 'client.args', [
            '-Xmx4G', f'-Dgun.film={str(film).lower()}', f'-Dfabric.dli.config={run / "launch.cfg"}',
            '-Dfabric.dli.env=client', '-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient', '-cp',
            classpath, 'net.fabricmc.devlaunchinjector.Main', '--gameDir', game, '--username', 'GunTour', '--width',
            WIDTH, '--height', HEIGHT])], cwd=game, stdout=log, stderr=subprocess.STDOUT, timeout=420)
    text = (out / 'client.log').read_text(errors='replace')
    assert result.returncode == 0 and 'GUN TOUR DONE' in text, f'the tour did not finish, see {out / "client.log"}'
    shutil.copyfile(game / 'poses.csv', out / 'poses.csv')
    rows = list(csv.reader((out / 'poses.csv').open()))
    summary = report(rows)
    (out / 'report.txt').write_text(summary + '\n')
    print(summary)
    if film:
        encode(run, out, rows)
    if '--keep' not in sys.argv:
        shutil.rmtree(run, ignore_errors=True)


if __name__ == '__main__':
    main()
