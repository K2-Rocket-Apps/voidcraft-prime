"""Summarize raw server/observer CSVs. All costs and rates are measured from observed ticks."""
import argparse
import csv
import json
import math
from pathlib import Path


def rows(path):
    with path.open() as f:
        return list(csv.DictReader(f))


def percentile(numbers, p):
    if not numbers:
        return None
    ordered = sorted(numbers)
    return round(ordered[max(0, math.ceil(p*len(ordered))-1)], 4)


def timing(samples):
    millis = [int(r['nanos'])/1e6 for r in samples]
    return {'ticks': len(samples), 'p50ms': percentile(millis, .5), 'p95ms': percentile(millis, .95),
            'p99ms': percentile(millis, .99),
            'p50AllocatedBytes': percentile([int(r['allocatedBytes']) for r in samples if 'allocatedBytes' in r], .5), 'maxMs': max(millis, default=None)}


def positions(row):
    result = {}
    for unit in row['localStates'].rstrip('|').split('|'):
        if unit:
            key, state, x, y, z = unit.split(':')
            result[key] = (state, (float(x), float(y), float(z)))
    return result


def observer(data):
    full = [r for r in data if int(r['units']) == 6]
    if not full:
        return {'sixDroneTicks': 0}
    observed = frame_ms = frames = packet_bytes = 0
    movement, rotation = [], []
    for before, after in zip(full, full[1:]):
        if int(after['tick'])-int(before['tick']) != 1:
            continue
        observed += int(after['timeNs'])-int(before['timeNs'])
        packet_bytes += int(after['dronePacketBytes'])
        frames += int(after['frames'])
        frame_ms += int(after['frameNs']) / 1e6
        if any(float(before['anchor'+axis]) != 0 for axis in 'XYZ') and any(float(after['anchor'+axis]) != 0 for axis in 'XYZ'):
            movement.append(math.dist([float(before['anchor'+a]) for a in 'XYZ'], [float(after['anchor'+a]) for a in 'XYZ']))
            dyaw = float(after['yaw']) - float(before['yaw'])
            rotation.append(abs(math.remainder(dyaw, 2*math.pi)))
    return {'sixDroneTicks': len(full), 'elapsedObservedSeconds': round(observed/1e9,3),
            'trackedUpdateBytesPerSecond': round(packet_bytes*1e9/observed,2) if observed else None,
            'rendererMeanFrameMs': round(frame_ms/frames,2) if frames else None,
            'carrierAnchorTravelBlocks': round(sum(movement),3), 'accumulatedAbsoluteYawDegrees':round(math.degrees(sum(rotation)),3)}


def compare(left, right):
    # Match server game time and exact UUIDs before comparing independent interpolation and state.
    right = {int(r['tick']): r for r in right if int(r['units']) == 6}
    errors, agree, ticks = [], 0, 0
    for row in left:
        tick = int(row['tick'])
        if int(row['units']) != 6 or tick not in right:
            continue
        a,b = positions(row),positions(right[tick])
        if a.keys() != b.keys():
            continue
        ticks += 1
        for uid in a:
            agree += a[uid][0] == b[uid][0]
            errors.append(math.dist(a[uid][1], b[uid][1]))
    return {'sharedSixDroneTicks': ticks, 'matchedUnitSamples': len(errors),
            'sameStatePercent': round(100*agree/len(errors),2) if errors else None,
            'distanceP95Blocks': percentile(errors,.95), 'maxDistanceBlocks':max(errors,default=None)}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('run', type=Path)
    parser.add_argument('clients', type=Path, nargs='*')
    args = parser.parse_args()
    server = rows(args.run/'fleet-ticks.csv')
    counts = {str(n):timing([r for r in server if int(r['away'])==n]) for n in range(7)}
    result = {'fleetTickByDeployedCount':counts, 'peakDeployed':max(int(r['away']) for r in server),
              'repairs':max(int(r['commits']) for r in server), 'launches':max(int(r['launches']) for r in server)}
    clients = [rows(p/'observer.csv') for p in args.clients]
    if clients:
        result['clients'] = [observer(c) for c in clients]
    if len(clients) == 2:
        result['replication'] = compare(*clients)
    print(json.dumps(result,indent=2))
