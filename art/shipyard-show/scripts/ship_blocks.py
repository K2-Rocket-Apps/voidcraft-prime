"""Turn a dumped Voidcraft hull into quads, using the game's own block models and textures.

Input is one file of HullBlockDump (`x y z namespace:block FACING|-`). Output is an .npz of quads in ship
coordinates (+Z bow, +X port, +Y up, one unit a block) and a .json naming its blocks and textures.

A face that a neighbouring block covers is kept and names that neighbour in `hidden`, because the build show places
blocks one group at a time and the face is in plain view until the neighbour arrives. Vanilla textures are unpacked to
a cache folder outside the repository and must never be committed.
"""
import argparse
import json
import math
import zipfile
from pathlib import Path

import numpy as np
from PIL import Image

SIDES = {'down': (0, -1, 0), 'up': (0, 1, 0), 'north': (0, 0, -1),
         'south': (0, 0, 1), 'west': (-1, 0, 0), 'east': (1, 0, 0)}
# Corner order of Minecraft's FaceInfo: 0 picks the element's `from`, 1 its `to`.
CORNERS = {'down': ((0, 0, 1), (0, 0, 0), (1, 0, 0), (1, 0, 1)), 'up': ((0, 1, 0), (0, 1, 1), (1, 1, 1), (1, 1, 0)),
           'north': ((1, 1, 0), (1, 0, 0), (0, 0, 0), (0, 1, 0)), 'south': ((0, 1, 1), (0, 0, 1), (1, 0, 1), (1, 1, 1)),
           'west': ((0, 1, 0), (0, 0, 0), (0, 0, 1), (0, 1, 1)), 'east': ((1, 1, 1), (1, 0, 1), (1, 0, 0), (1, 1, 0))}
DEFAULTS = {'open': 'false', 'charge': '0', 'glow': 'idle', 'load': '0', 'alert_level': '0', 'lit': 'true',
            'powered': 'false', 'damaged': 'false', 'active': 'false'}


def turn(axis, degrees):
    c, s = math.cos(math.radians(degrees)), math.sin(math.radians(degrees))
    return np.array({'x': ((1, 0, 0), (0, c, -s), (0, s, c)), 'y': ((c, 0, s), (0, 1, 0), (-s, 0, c)),
                     'z': ((c, -s, 0), (s, c, 0), (0, 0, 1))}[axis])


class Assets:
    def __init__(self, repo, jar, cache):
        self.repo = Path(repo) / 'modules/voidcraft-client/src/main/resources/assets'
        self.jar, self.cache = zipfile.ZipFile(jar), Path(cache)
        self.models, self.textures, self.order = {}, {}, []

    def path(self, kind, name, ext):
        space, _, rest = name.rpartition(':')
        space = space or 'minecraft'
        ours = self.repo / space / kind / (rest + ext)
        if ours.exists():
            return ours
        kept = self.cache / space / kind / (rest + ext)
        if not kept.exists():
            kept.parent.mkdir(parents=True, exist_ok=True)
            kept.write_bytes(self.jar.read(f'assets/{space}/{kind}/{rest}{ext}'))
        return kept

    def model(self, name):
        if name not in self.models:
            own = json.loads(self.path('models', name, '.json').read_text(encoding='utf8'))
            parent = own.get('parent')
            base = {} if parent is None or 'builtin' in parent else self.model(parent)
            merged = {**base, **own, 'textures': {**base.get('textures', {}), **own.get('textures', {})}}
            self.models[name] = merged
        return self.models[name]

    def texture(self, model, ref):
        seen = 0
        while ref.startswith('#'):
            ref, seen = model['textures'][ref[1:]], seen + 1
            if seen > 16:
                raise ValueError('texture loop at ' + ref)
        if ref not in self.textures:
            path = self.path('textures', ref, '.png')
            with Image.open(path) as image:
                wide, high = image.size
                alpha = np.asarray(image.convert('RGBA'))[:wide, :, 3]
            self.textures[ref] = len(self.order)
            self.order.append({'id': ref, 'path': str(path), 'frames': max(1, high // wide), 'size': wide,
                               'alpha': float(alpha.mean() / 255)})
        return self.textures[ref]


def chosen(state, facing):
    """The model entries of a blockstate for this facing, with every other property at rest."""
    want = {**DEFAULTS, **({'facing': facing.lower()} if facing != '-' else {})}

    def score(when):
        points = 0
        for key, value in when.items():
            if key in want:
                points += 4 if want[key] in str(value).split('|') else -100
        return points

    def first(entry):
        return entry[0] if isinstance(entry, list) else entry

    if 'variants' in state:
        keys = {k: dict(p.split('=') for p in k.split(',') if p) for k in state['variants']}
        return [first(state['variants'][max(keys, key=lambda k: score(keys[k]))])]
    return [first(part['apply']) for part in state['multipart']
            if 'when' not in part or ('OR' not in part['when'] and score(part['when']) >= 0)]


def default_uv(side, a, b):
    return {'down': (a[0], 16 - b[2], b[0], 16 - a[2]), 'up': (a[0], a[2], b[0], b[2]),
            'north': (16 - b[0], 16 - b[1], 16 - a[0], 16 - a[1]), 'south': (a[0], 16 - b[1], b[0], 16 - a[1]),
            'west': (a[2], 16 - b[1], b[2], 16 - a[1]), 'east': (16 - b[2], 16 - b[1], 16 - a[2], 16 - a[1])}[side]


def faces(assets, entry):
    """Yield (corners in 0..1, uv in 0..16, texture index, side it can be covered from or None)."""
    model = assets.model(entry['model'])
    spin = turn('y', -entry.get('y', 0)) @ turn('x', -entry.get('x', 0))

    def placed(points):
        return (np.asarray(points, float) / 16 - 0.5) @ spin.T + 0.5

    def covered(side):
        return None if side is None else tuple(int(v) for v in np.rint(spin @ np.array(SIDES[side])))

    for element in model.get('elements', []):
        a, b = np.array(element['from'], float), np.array(element['to'], float)
        tilt = element.get('rotation')
        for side, face in element['faces'].items():
            points = np.array([[(a, b)[pick][axis] for axis, pick in enumerate(c)] for c in CORNERS[side]])
            if tilt and tilt['angle']:
                origin = np.array(tilt['origin'], float)
                points = (points - origin) @ turn(tilt['axis'], tilt['angle']).T
                if tilt.get('rescale'):
                    grow = np.full(3, 1 / math.cos(math.radians(tilt['angle'])))
                    grow['xyz'.index(tilt['axis'])] = 1
                    points = points * grow
                points = points + origin
            u1, v1, u2, v2 = face.get('uv') or default_uv(side, a, b)
            ring = ((u1, v1), (u1, v2), (u2, v2), (u2, v1))
            shift = face.get('rotation', 0) // 90
            yield (placed(points), np.array([ring[(i + shift) % 4] for i in range(4)], float),
                   assets.texture(model, face['texture']), covered(face.get('cullface')))
    mesh = model.get('voidcraft_mesh_v1')
    for face in (mesh or {}).get('faces', []):
        points = [mesh['vertices'][v] if isinstance(v, int) else v for v in face['vertices']]
        uv = np.array(face['uv'], float).reshape(-1, 2)
        while len(points) < 4:
            points, uv = points + [points[-1]], np.vstack([uv, uv[-1]])
        yield placed(points), uv, assets.texture(model, face['texture']), covered(face.get('cullface'))


def build(hull, assets):
    blocks = []
    for line in Path(hull).read_text(encoding='utf8').split('\n'):
        if line.strip():
            x, y, z, name, facing = line.split()
            blocks.append({'cell': (int(x), int(y), int(z)), 'id': name, 'facing': facing})
    at = {b['cell']: i for i, b in enumerate(blocks)}
    shapes, solid, failed = {}, {}, {}
    for b in blocks:
        key = (b['id'], b['facing'])
        if key in shapes:
            continue
        try:
            state = json.loads(assets.path('blockstates', b['id'], '.json').read_text(encoding='utf8'))
            shapes[key] = [f for entry in chosen(state, b['facing']) for f in faces(assets, entry)]
        except (KeyError, ValueError, FileNotFoundError) as problem:
            shapes[key], failed[key] = [], repr(problem)
        whole = {f[3] for f in shapes[key] if f[3] and np.ptp(f[0], axis=0).sum() > 1.999
                 and assets.order[f[2]]['alpha'] > 0.999}
        solid[key] = len(whole) == 6
    out = {k: [] for k in ('quads', 'uv', 'texture', 'block', 'hidden')}
    for i, b in enumerate(blocks):
        for points, uv, texture, side in shapes[(b['id'], b['facing'])]:
            other = at.get(tuple(np.add(b['cell'], side))) if side else None
            same_glass = other is not None and blocks[other]['id'] == b['id'] and 'glass' in b['id']
            covers = other is not None and (same_glass or solid[(blocks[other]['id'], blocks[other]['facing'])])
            out['quads'].append(points + np.array(b['cell']) - 0.5)
            out['uv'].append(np.stack([uv[:, 0] / 16, 1 - uv[:, 1] / 16 / assets.order[texture]['frames']], 1))
            out['texture'].append(texture)
            out['block'].append(i)
            out['hidden'].append(other if covers else -1)
    arrays = {k: np.array(v, np.float32 if k in ('quads', 'uv') else np.int32) for k, v in out.items()}
    return blocks, arrays, solid, failed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('hull', 'repo', 'jar', 'cache', 'out'):
        parser.add_argument(name)
    args = parser.parse_args()
    assets = Assets(args.repo, args.jar, args.cache)
    blocks, arrays, solid, failed = build(args.hull, assets)
    np.savez_compressed(args.out + '.npz', **arrays)
    Path(args.out + '.json').write_text(json.dumps({'blocks': blocks, 'textures': assets.order}) + '\n',
                                        encoding='utf8', newline='\n')
    shown = int((arrays['hidden'] < 0).sum())
    print(f"{Path(args.hull).stem}: {len(blocks)} blocks, {len(arrays['quads'])} quads, {shown} in view when whole, "
          f"{len(assets.order)} textures, {sum(solid.values())}/{len(solid)} block kinds solid")
    lo, hi = arrays['quads'].min((0, 1)), arrays['quads'].max((0, 1))
    print('  box', lo.round(2).tolist(), hi.round(2).tolist())
    empty = sorted({k for k in solid if k not in failed} - {(blocks[i]['id'], blocks[i]['facing'])
                                                            for i in set(arrays['block'].tolist())})
    print('  no faces:', empty or 'none')
    for key, why in failed.items():
        print('  FAILED', key, why)


if __name__ == '__main__':
    main()
