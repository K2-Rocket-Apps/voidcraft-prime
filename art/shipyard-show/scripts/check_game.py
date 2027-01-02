"""Check every exported rig against the limits of the game's AX-07 rig reader. Exits 1 when one is broken."""
import json
import sys
from pathlib import Path


def faults(rig, meshes):
    bind, bad = rig['bind'], []
    if rig['fps'] != 30 or len(bind) > 96 or len(rig['clips']) > 64:
        bad.append('fps, node count or clip count')
    if sum(v.get('parent') is None for v in bind.values()) != 1:
        bad.append('not exactly one root')
    for name, v in bind.items():
        seen, parent = {name}, v.get('parent')
        while parent is not None:
            if parent in seen or parent not in bind or len(seen) > 16:
                bad.append(f'{name}: broken parents')
                break
            seen.add(parent)
            parent = bind[parent].get('parent')
        if max(map(abs, v['translation'] + v['scale'])) > 8 or min(v['scale']) <= 0:
            bad.append(f'{name}: bind out of range')
        if 'mesh' in v and not (meshes / v['mesh']).is_file():
            bad.append(f"{name}: no mesh {v['mesh']}")
    for name, clip in rig['clips'].items():
        if not 2 <= clip['frames'] <= 600:
            bad.append(f"{name}: {clip['frames']} frames")
        for track in clip['tracks']:
            rows = track['values']
            if track['node'] not in bind or len(rows) not in (2, clip['frames']):
                bad.append(f"{name}: track {track['node']}")
            if max(abs(x) for r in rows for x in r) > 8:
                bad.append(f"{name}: {track['node']} moves out of range")
            if track['path'] == 'rotation' and any(abs(sum(x * x for x in r) - 1) > 1e-3 for r in rows):
                bad.append(f"{name}: {track['node']} has a bad rotation")
    return bad


if __name__ == '__main__':
    game, broken = Path(sys.argv[1]), False
    for path in sorted((game / 'rigs').glob('*.json')):
        found = faults(json.loads(path.read_text(encoding='utf8')), game / 'meshes')
        broken |= bool(found)
        print(path.stem, 'OK' if not found else found[:8])
    sys.exit(broken)
