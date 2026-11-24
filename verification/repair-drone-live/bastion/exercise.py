"""Run the Bastion workload against a disposable, already-running dedicated server's console FIFO."""
import argparse
import csv
import json
from pathlib import Path
import re
import time


class Console:
    def __init__(self, run, seconds=900):
        self.run = run
        self.log = run.parent / 'server.log'
        self.pipe = run.parent / 'console'
        self.timeout = seconds

    def expect(self, pattern, offset=0, timeout=None):
        deadline = time.monotonic() + (timeout or self.timeout)
        while time.monotonic() < deadline:
            with self.log.open() as log:
                log.seek(offset)
                chunk = log.read()
            found = re.search(pattern, chunk)
            if found:
                return found
            if 'Encountered an unexpected exception' in chunk or 'Failed to start the minecraft server' in chunk:
                raise RuntimeError(chunk[-2500:])
            time.sleep(0.3)
        raise TimeoutError(f'No {pattern!r} in {self.log} after byte {offset}')

    def send(self, command):
        print(command, flush=True)
        with self.pipe.open('w') as console:
            print(command, file=console, flush=True)

    def ask(self, command, pattern, timeout=None):
        offset = self.log.stat().st_size
        self.send(command)
        return self.expect(pattern, offset, timeout)

    def samples(self, filename):
        path = self.run / filename
        if not path.exists():
            return []
        with path.open() as source:
            return list(csv.DictReader(source))


def run(options):
    server = Console(options.run)
    server.expect(r'Done \(.*\)!')
    if options.spawn:
        server.ask('forceload add -48 -16 47 223', 'Marked|already|No chunks were marked', 120)
        ship = server.ask('voidcraftdev ship spawn bastion 0 -60 0', r'spawned as ship#(\d+) at cell\(', 1800)[1]
    else:
        ship = options.ship
    fleet = server.ask(f'voidcraftdev drones {ship}', r'fleet ship#\d+ drones=(\d+) active=(\d+) docked=(\d+)')
    if tuple(map(int, fleet.groups())) != (6, 0, 6):
        raise RuntimeError(f'Expected six idle capital drones. Got {fleet[0]}')
    claims = options.run / 'bastion-live/voidcraft/damage-claims.txt'
    claims.write_text(f'ship.{ship}=actor:1\n')
    server.ask('voidcraft protection reload', r'Damage claims applied from ')
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        timings = server.samples('fleet-ticks.csv')
        if len(timings) >= 160:
            break
        time.sleep(0.5)
    if len(timings) < 160:
        raise RuntimeError('Server did not publish baseline fleet timing')
    panels = server.samples('panels.csv')[-6:]
    if len(panels) != 6 or any(row['material'] != 'voidcraft:ablative_plate' for row in panels):
        raise RuntimeError(f'Unexpected materials on dorsal test panels: {panels}')
    summary = {'ship': ship, 'panels': panels, 'startTick': int(timings[-1]['tick'])}
    for panel in panels:
        x, y, z = (panel['world'+axis] for axis in 'XYZ')
        server.ask(f'voidcraftdev damage inject {ship} {x} {y} {z} {options.energy}', r'damage hit at .*: queued ')
    deadline = time.monotonic() + options.seconds
    max_away = last_printed = 0
    initial_commits = int(timings[-1]['commits'])
    while time.monotonic() < deadline:
        timings = server.samples('fleet-ticks.csv')
        recent = [r for r in timings if int(r['tick']) >= summary['startTick']]
        max_away = max((int(r['away']) for r in recent), default=0)
        commits = int(timings[-1]['commits']) - initial_commits
        if max_away > last_printed or not last_printed:
            print(f"tick={timings[-1]['tick']} peak away={max_away} repairs={commits}", flush=True)
            last_printed = max_away
        if commits >= 6 and int(timings[-1]['away']) == 0:
            break
        time.sleep(3)
    summary.update(lastTick=int(timings[-1]['tick']), maxAway=max_away, repairCommits=commits)
    (options.run / 'exercise.json').write_text(json.dumps(summary, indent=2)+'\n')
    server.send(f'voidcraftdev drones {ship}')
    print(json.dumps(summary), flush=True)
    if max_away != 6 or commits < 6:
        raise RuntimeError('Requested six-roster repair workload did not finish')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('run', type=Path)
    p.add_argument('--spawn', action='store_true')
    p.add_argument('--ship', default='1')
    p.add_argument('--energy', type=int, default=96)
    p.add_argument('--seconds', type=int, default=600)
    run(p.parse_args())
