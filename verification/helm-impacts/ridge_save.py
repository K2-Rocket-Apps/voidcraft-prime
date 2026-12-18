"""Check the full original hull and each permitted removal in a persisted ridge census."""
from ridge_receipts import require


def verify(lines, census, terrain_bounds):
    """RockWide emits positive occupancy, every shipyard section and a half-open terrain box."""
    x0,y0,z0,x1,y1,z1 = terrain_bounds
    hull, dug, broken, permitted, ids, terrain_ids = (set() for _ in range(6))
    for line in lines:
        row = line.partition('LAND ')[2].split()
        if not row:
            continue
        if row[0] == 'HULL':
            pos = tuple(map(int, row[1:4]))
            require(len(row) >= 5 and pos not in hull, 'ambiguous hull')
            hull.add(pos)
        elif row[0] == 'PERMITTED':
            index = int(row[1])
            require(index not in permitted, 'duplicate permission')
            permitted.add(index)
        elif row[0] == 'EDIT':
            side, index = map(int, row[2:4])
            x,y,z = pos = tuple(map(int, row[5:8]))
            require(len(row) >= 9 and side in (0,1) and index not in ids, 'invalid receipt')
            ids.add(index)
            if side:
                require(x0 <= x < x1 and y0 <= y < y1 and z0 <= z < z1, 'outside terrain census')
                require(pos not in dug, 'duplicate excavation')
                terrain_ids.add(index)
                dug.add(pos)
            else:
                require(pos in hull and pos not in broken, 'unmeasured ship removal')
                broken.add(pos)
    require(hull and ids == set(range(len(ids))) and permitted == terrain_ids, 'missing receipt or permission')
    chunks, present = set(), set()
    for line in census:
        if line.startswith('chunk '):
            chunks.add(tuple(map(int, line.split()[1:])))
            continue
        coords, separator, state = line.strip().partition('=')
        require(separator and state, 'invalid census block')
        pos = tuple(map(int, coords.split(',')))
        require(pos not in dug and pos not in broken, 'edited position occupied after save')
        if pos in hull:
            present.add(pos)
    require(all((x//16, z//16) in chunks for x,y,z in hull | dug), 'missing chunk in save')
    require(hull - present == broken, 'missing uncharged hull cell')
    return len(broken), len(dug)
