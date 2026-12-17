"""Necessary live acceptance checks, independent of pilot timing or commanded speed."""
import argparse
import math
import re


def verify(log, mode, minimum):
    samples, measured, steps, errors = [], [], [], []
    controls = []
    ship = ground = None
    for line in log:
        if 'ASCENTTOUR KEY ' in line and ' pressed' in line and 'not pressed' not in line:
            controls.append(line.split('KEY ')[1].split()[0])
        if 'HELMSTEP ' in line:
            fields = line.split('HELMSTEP ')[1].split()
            xyz = [float(n) for n in re.findall('[xyz]=([-+0-9.E]+)', line)]
            if len(xyz) >= 9:
                steps.append((math.dist(xyz[3:6], xyz[6:9]), int(fields[0]), fields[1],
                              xyz[3:6], xyz[6:9], fields[2:5]))
        if 'HELMTRACE ' in line:
            samples.extend((s, line.split('HELMTRACE ')[1].split('ship crash')[0]) for s in steps)
            steps.clear()
            ship = re.search(r'ship crash #669: committed=(\d+).*?cellsA=(\d+) cellsB=(\d+)', line)
            ground = re.search(r'ground crash #651: committed=(\d+) joules=(\d+) cells=(\d+)', line)
        if 'HELMHIT ' in line and ' MEASURED ' in line:
            step, _, speed, *_ = line.split('HELMHIT ')[1].split()
            measured.append((int(step), float(speed)))
    if not samples or not ship or not ground:
        raise ValueError("incomplete server trace")
    if mode == 'vertical':
        if controls.count('voidcraft.helm.up') != 2:
            errors.append('missing helm ascent')
        cases = [('underside', lambda s: s[2] == '2' and s[3][1] > 0, ship),
                 ('fall', lambda s: s[2] == '1' and s[3][1] < 0, ground)]
    elif mode == 'mountain':
        cases = [('mountain', lambda s: s[3][2] > 0, ground)]
    else:
        cases = [('pair', lambda s: s[3][2] > 0, ship)]
    if mode != 'vertical' and 'voidcraft.helm.forward' not in controls:
        errors.append('missing helm approach')
    for label, eligible, receipt in cases:
        candidates = [(s, context) for s, context in samples if eligible(s)]
        if not candidates:
            errors.append(label + ' missing approach')
            continue
        sample, context = max(candidates, key=lambda pair: pair[0][0])
        delta, step, who, before, after, versions = sample
        speed = max((v for i, v in measured if i == step), default=0)
        print(label, 'callback', step, 'ship', who, 'dv', delta, before, after, 'versions', versions,
              'tick', context, 'witness', speed, 'totals', receipt.groups())
        if speed < (minimum if label != 'fall' else 10) or any(int(x) == 0 for x in receipt.groups()):
            errors.append(label + ' lacks a qualifying witness and committed work')
    if errors:
        raise SystemExit('FAIL ' + ', '.join(errors))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('file')
    parser.add_argument('mode', choices=['vertical', 'mountain', 'pair'])
    parser.add_argument('minimum', type=float)
    args = parser.parse_args()
    with open(args.file) as log:
        verify(log, args.mode, args.minimum)
