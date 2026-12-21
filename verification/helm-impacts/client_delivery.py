"""Compare paid losses with the replicated hull occupancy at the first outward client tick.

Only for the two fixed stock surveys. A client tick does not prove a mesh was drawn.
"""
import base64
import json
import math
import sys
from pathlib import Path
from typing import NamedTuple

import delivery


def instrument(source):
    watch = '    private static void watch(Minecraft client) {'
    tick = '        watchTicks++;'
    if source.count(watch) != 1 or source.count(tick) != 1 or 'HELMHULL ' in source:
        raise ValueError('expected an uninstrumented pair tour')
    probe = Path(__file__).with_name('ClientHulls.java.txt').read_text()
    return source.replace(watch, probe + '\n' + watch).replace(
        tick, tick + '\n        if (pair() && second) replicatedHulls(client);')


class Observation(NamedTuple):
    at_turn: int
    visible: int
    pending: int
    final: int


def position(side, x, y, z):
    if side not in (0, 1):
        raise ValueError('bad side')
    x -= (-28669965, -28665869)[side]
    y -= 128
    z -= 12290026
    if not (0 <= x < 27 and 0 <= y < 10 and 0 <= z < 48):
        raise ValueError('outside the hull survey')
    return side * 12960 + (x * 10 + y) * 48 + z


def survey(lines, compressed, stock=2436):
    frames, losses = [], []
    paid = primary = 0
    for line in lines:
        if 'VCERODE LOSS ' in line:
            _, index, side, x, y, z = map(int, line.partition('VCERODE LOSS ')[2].split())
            bit = 1 << position(side, x, y, z)
            if index != len(losses) or paid & bit:
                raise ValueError('missing or repeated failure')
            losses.append(index)
            paid |= bit
            if index < compressed:
                primary |= bit
        if 'HELMHULL ' in line:
            fields = line.partition('HELMHULL ')[2].split()
            if len(fields) != 4 or 'null' in fields[2:]:
                raise ValueError('incomplete client sample')
            tick, closing = int(fields[0]), float(fields[1])
            if not math.isfinite(closing) or (frames and tick != frames[-1][0] + 1):
                raise ValueError('invalid client sequence')
            a, b = (int.from_bytes(base64.b64decode(v, validate=True), 'little') for v in fields[2:])
            if max(a,b).bit_length() > 12960:
                raise ValueError('oversize hull mask')
            if not frames and (closing < 0 or a.bit_count() != stock or b.bit_count() != stock):
                raise ValueError('missing intact, approaching hulls')
            frames.append((tick, closing, a | (b << 12960)))
    if not frames or not 0 < compressed <= len(losses):
        raise ValueError('missing observations')
    turn = None
    previous = baseline = frames[0][2]
    # A short approach can start inside the sampling volume at rest.
    # Keep every tick and require an unchanged, intact positive approach
    # before giving any credit for visible damage or outward movement.
    approaching = False
    for tick, closing, hull in frames:
        if not approaching:
            if closing < 0 or hull != baseline:
                raise ValueError('missing intact, approaching hulls')
            approaching = closing > 0
        if hull & ~previous or (baseline ^ hull) & ~paid:
            raise ValueError('unexpected client geometry')
        if closing < 0 and turn is None:
            turn = tick, (primary & ~hull).bit_count()
        previous = hull
    if turn is None or baseline ^ previous != paid:
        raise ValueError('missing reversal or incomplete replicated losses')
    return Observation(turn[0], turn[1], compressed - turn[1], len(losses))


def require_timely(result):
    if result.pending:
        raise ValueError(f'{result.pending} initial losses absent from client at reversal')


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        lines = source.read().splitlines()
    server = delivery.measure(lines)
    client = survey(lines, server.compressed)
    if client.final != server.total:
        raise ValueError('different server and client counts')
    print(json.dumps(dict(server=server._asdict(), client=client._asdict())))
    delivery.require_delivery(server)
    require_timely(client)
