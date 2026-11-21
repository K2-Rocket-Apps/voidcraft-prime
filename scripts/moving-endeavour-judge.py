"""Judge the real client/server trace. Missing actions and diagnostic gaps fail acceptance."""
import argparse
import json
from pathlib import Path
import re
import sys


def judge(server, client, speeds, placement_only=False, route_only=False, vertical=False):
    findings = []
    rows = []
    fullpower = None
    if vertical:
        # ADR-0064 Amendment 1: the full-power climb with the crew aboard, far past the old 10 m/s.
        peak = re.search(r'CREWSPEED FULLPOWER peak=([\d.]+)', server)
        fullpower = float(peak[1]) if peak else None
        if fullpower is None or fullpower < 40.0:
            findings.append(f'Full-power climb peaked at {fullpower} m/s, not past 40')
        if 'CREWSPEED FULLPOWER stopped' not in server:
            findings.append('The full-power climb was not braked to rest')
        if not re.search(r'CREWSPEED REVERSED', server):
            findings.append('No Up/Down reversal was flown during a vertical phase')
        # She must stay a deck crew can stand on: every sampled pose from the full-power climb to the end of travel.
        start = server.find('CREWSPEED MARK endeavour-fullpower-climb')
        stop = server.find('CREWSPEED MARK endeavour-control')
        flown = server[start:stop if stop >= 0 else None] if start >= 0 else ''
        tilts = [max(abs(float(p)), abs(float(r))) for p, r in
                 re.findall(r'9 pose: .*? pitch ([-+\d.]+) roll ([-+\d.]+) deg', flown)]
        fullpower = dict(peak=fullpower, max_tilt_degrees=max(tilts) if tilts else None, samples=len(tilts))
        if not tilts or max(tilts) > 10.0:
            findings.append(f"Hull tilted {fullpower['max_tilt_degrees']} degrees in vertical flight, over 10")
    control = server.find('CREWSPEED MARK endeavour-exit-controls')
    if control < 0:
        control = server.find('CREWSPEED MARK endeavour-control')
    travel = server[:control] if control >= 0 else server
    if 'gravity released' in travel:
        findings.append('Unexpected gravity release during travel')
    client_control = client.find('CREWSPEED MARK endeavour-exit-controls')
    if client_control < 0:
        client_control = client.find('CREWSPEED MARK endeavour-control')
    client_travel = client[:client_control] if client_control >= 0 else client
    if 'the local player was let go:' in client_travel:
        findings.append('Unexpected client release during travel')
    if control < 0 or 'NO_FIELD' not in server[control:]:
        findings.append('Missing verified gravity-generator removal control')
    for target in speeds:
        marker = 'CREWSPEED MARK endeavour-cruise-' + str(target)
        start = server.find(marker)
        next_phase = re.search(r'CREWSPEED MARK endeavour-cruise-(?!' + str(target)
                               + r'\b)\d+', server[start + len(marker):]) if start >= 0 else None
        end = start + len(marker) + next_phase.start() if next_phase else -1
        segment = server[start:end if end >= 0 else None] if start >= 0 else ''
        measured = re.search(r'CREWSPEED SPEED endeavour ' + str(target) + r' ([\d.]+)', segment)
        placements = set(re.findall(r'MOVING SERVER PLACE PASS (\d+)', segment))
        inventory = set(re.findall(r'MOVING SERVER INVENTORY PASS (\d+)', segment))
        consoles = set(re.findall(r'MOVING CONSOLES RESULT index=(\d+).*opened=true', segment))
        if vertical and not route_only and 'MOVING SEAT PASS' not in segment:
            findings.append(f'{target} m/s missing a passed command-chair sit and stand')
        discovered = re.search(r'MOVING CONSOLES discovered=(\d+)', segment)
        row = dict(target=target, measured=float(measured[1]) if measured else None,
                   placements=len(placements), inventory=len(inventory), consoles=len(consoles),
                   discovered=int(discovered[1]) if discovered else None)
        rows.append(row)
        if (measured is None or (target and float(measured[1]) < target * .98)
                or (not target and float(measured[1]) > .1)):
            findings.append(f'{target} m/s missing measured speed')
        if not route_only and (len(placements) != 10 or len(inventory) != 10):
            findings.append(f'{target} m/s incomplete exact-cell placement or inventory proof')
        if not placement_only and not route_only and (discovered is None or int(discovered[1]) != 13 or len(consoles) != 13):
            findings.append(f'{target} m/s missing an installed Endeavour console')
        if not placement_only and not route_only:
            persisted = set(re.findall(r'MOVING CONSOLES PERSISTED index=(\d+).*screen=(?!NONE)\w+', segment))
            exercised = set(re.findall(r'MOVING CONSOLES (?:UI_CONTROL|UI_REACTOR|READ_ONLY) index=(\d+)', segment))
            departed = set(re.findall(r'MOVING CONSOLES OUT_OF_RANGE index=(\d+) screen=NONE', segment))
            if len(persisted) != 13 or len(exercised) != 13 or len(departed) != 13:
                findings.append(f'{target} m/s incomplete console renewal, control or departure proof')
    if re.search(r'MOVING .*\b(?:FAIL|GAP)\b', server + client):
        findings.append('Action trace contains an explicit failure or unverified UI/path gap')
    if re.search(r'MOVING CONSOLES UI_(?:REACTOR|SCIENCE|DEFENSE).*changed=false', server + client):
        findings.append('A requested console change did not appear in the authoritative readout')
    results = [line for line in client.splitlines()
               if '(moving-endeavour)' in line and 'MOVING PLACE RESULT ' in line]
    if not route_only and (len(results) != len(speeds) * 10 or any(
            'neighbors=true consumedOne=true aimed=true' not in line for line in results)):
        findings.append('Client aim, neighbors or single-item consumption not verified for every placement')
    turn = None
    if 35 in speeds and not vertical:
        at = server.find('CREWSPEED MARK endeavour-turn-35')
        samples = re.findall(r'9 pose: .*heading ([-+\d.]+).*\| v \(([-+\d.]+), ([-+\d.]+), ([-+\d.]+)\)'
                             r'.*omega ship \(pitch [-+\d.]+, yaw ([-+\d.]+)', server[at:] if at >= 0 else '')
        for sample in samples:
            measured = sum(float(v) ** 2 for v in sample[1:4]) ** .5
            if measured >= 35 * .98 and abs(float(sample[4])) > .005:
                turn = dict(heading=float(sample[0]), speed=measured, yaw_rate=float(sample[4]))
                break
        if turn is None:
            findings.append('Missing measured moving turn')
    if not placement_only and not route_only:
        for action in ['WALKOFF', 'FLOOR']:
            if 'MOVING ' + action + ' PASS' not in client:
                findings.append('Missing verified ' + action.lower() + ' control')
        for last, edge in re.findall(r'MOVING WALKOFF PASS lastX=([-+\d.eE]+) edge=([-+\d.eE]+)', client):
            if float(last) < float(edge) - .05:
                findings.append('Walk-off release preceded the footprint clearing the edge')
    if route_only:
        legs = re.findall(r'\(moving-endeavour\) MOVING ROUTE LEG index=(\d+) dx=([-\d.]+) dz=([-\d.]+)', client)
        loops = re.findall(r'\(moving-endeavour\) MOVING ROUTE PASS drift=([\d.eE+-]+)', client)
        if len(loops) != len(speeds) or len(legs) != 4 * len(speeds) or 0 not in speeds:
            findings.append('Missing complete walking loops and stationary reference')
        else:
            reference = legs[speeds.index(0) * 4:speeds.index(0) * 4 + 4]
            if not (float(reference[0][2]) > 1.5 and float(reference[1][2]) < -1.5
                    and float(reference[2][1]) > 1.5 and float(reference[3][1]) < -1.5):
                findings.append('Walking reference did not cross cells in all four directions')
            for number, row in enumerate(rows):
                actual = legs[number * 4:number * 4 + 4]
                error = max(abs(float(a[k]) - float(b[k])) for a, b in zip(actual, reference) for k in [1, 2])
                row.update(route_error=error, return_drift=float(loops[number]))
                if error > .05:
                    findings.append(f"{row['target']} m/s walking differs from stationary by {error:.3f} m")
    return dict(passed=not findings, speeds=rows, turn=turn, fullpower_peak=fullpower, findings=findings)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('directory', type=Path)
    parser.add_argument('--speeds', default='0 35 50 100')
    parser.add_argument('--placement-only', action='store_true')
    parser.add_argument('--route-only', action='store_true')
    parser.add_argument('--vertical', action='store_true')
    args = parser.parse_args()
    server = (args.directory / 'server.log').read_text(encoding='utf-8', errors='replace')
    client = (args.directory / 'client.log').read_text(encoding='utf-8', errors='replace')
    if not client.strip():
        client = server
    result = judge(server, client, list(map(int, args.speeds.split())), args.placement_only, args.route_only,
                   args.vertical)
    output = json.dumps(result, indent=2)
    (args.directory / 'acceptance.json').write_text(output + '\n', encoding='utf-8')
    print(output)
    sys.exit(0 if result['passed'] else 1)
