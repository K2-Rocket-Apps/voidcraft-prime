"""Observe one commissioned Bastion from two real clients while the carrier maneuvers and repairs."""
import argparse
import re
import time
from exercise import Console
from pathlib import Path


def station(server, names):
    tiles = server.samples('panels.csv')[-6:]
    if len(tiles) != 6:
        raise RuntimeError('Missing live carrier panel transform')
    center = [sum(float(p['world'+axis]) for p in tiles)/6 for axis in 'XYZ']
    x,y,z = center
    for index, name in enumerate(names):
        direction = 1 if index == 0 else -1
        server.send(f'tp {name} {x+20*direction:.2f} {y+14:.2f} {z+13:.2f} facing {x:.2f} {y+2:.2f} {z:.2f}')


def wait_ticks(server, names, count):
    start = int(server.samples('panels.csv')[-1]['tick'])
    previous = start
    deadline = time.monotonic()+180
    while time.monotonic() < deadline:
        current = int(server.samples('panels.csv')[-1]['tick'])
        if current-start >= count:
            return
        if current-previous >= 40:
            station(server,names)
            previous = current
        time.sleep(.4)
    raise RuntimeError('Carrier frame stopped ticking')


def run(args):
    server = Console(args.run)
    names=(args.player_a, args.player_b)
    for name in names:
        server.expect(re.escape(name) + ' joined the game', timeout=900)
        server.ask(f'gamemode spectator {name}', 'game mode|gamemode', 30)
    server.send('time set noon')
    server.send('weather clear')
    station(server,names)
    wait_ticks(server,names,60)
    if not args.in_progress:
        tiles = server.samples('panels.csv')[-6:]
        if any(p['material'] != 'voidcraft:ablative_plate' for p in tiles):
            raise RuntimeError('Dorsal panels are still damaged after the first exercise')
        for p in tiles:
            xyz = ' '.join(p['world'+axis] for axis in 'XYZ')
            server.ask(f'voidcraftdev damage inject {args.ship} {xyz} {args.energy}',r'damage hit at .*: queued ')
    try:
        for mode, ticks in [('up',60),('yawleft',60),('forward',80)]:
            server.ask(f'voidcraftdev helm {args.ship} {mode}', f'ok, holding {mode}')
            wait_ticks(server,names,ticks)
    finally:
        server.send(f'voidcraftdev helm {args.ship} idle')
    station(server,names)
    wait_ticks(server,names,180)


if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('run', type=Path)
    p.add_argument('ship', type=int)
    p.add_argument('--in-progress', action='store_true', help='Observe repairs already in progress')
    p.add_argument('--player-a',default='BastionA')
    p.add_argument('--player-b',default='BastionB')
    p.add_argument('--energy',type=int,default=96)
    run(p.parse_args())
