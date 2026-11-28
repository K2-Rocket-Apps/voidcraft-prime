# Planet terrain sets (ADR-0176)

This tool turns NASA altimetry into a terrain set the server's planet generator reads. Only the server needs a terrain
set: players receive generated chunks. Without one, Luna and Mars still generate, but from procedural detail on a flat
datum, and the server logs which set it looked for.

## Build the Mars and Moon sets

```sh
cd tools/planet-terrain
export VOIDCRAFT_TERRAIN_CACHE=/somewhere/with/2GB/free

python3 planet_terrain.py fetch manifests/mars.json --dataset mola-meg064   # 4 files, 531 MB, SHA-256 checked
python3 planet_terrain.py fetch manifests/luna.json --dataset lola-ldem64   # 1 file, 531 MB, SHA-256 checked

python3 planet_terrain.py build manifests/mars.json --dataset mola-meg064 --out <world>/voidcraft/terrain/mars
python3 planet_terrain.py build manifests/luna.json --dataset lola-ldem64 --out <world>/voidcraft/terrain/luna
```

Each build takes about 20 seconds and writes 289 MB (six 4,096 × 4,096 faces of heights and materials). The server
looks in `<world>/voidcraft/terrain/<body>/`, then `config/voidcraft/terrain/<body>/`. Smaller test datasets are in
the manifests too: `mola-meg032` (133 MB) and `lola-ldem16` (33 MB).

## Sources and licences

| Body | Dataset | Source | Licence |
|---|---|---|---|
| Mars | `mola-meg032`, `mola-meg064` | MGS MOLA MEGDR (PDS `MGS-M-MOLA-5-MEGDR-L3-V1.0`), heights above the MOLA areoid | NASA PDS: no copyright, no use restriction. Credit NASA/GSFC MOLA Science Team |
| Moon | `lola-ldem16`, `lola-ldem64` | LRO LOLA LDEM (PDS `LRO-L-LOLA-4-GDR-V1.0`), heights above a 1,737.4 km sphere | NASA PDS: no copyright, no use restriction. Credit NASA/GSFC LRO LOLA Science Team |

Every file's URL, size and SHA-256 is pinned in `manifests/*.json`; `fetch` refuses a mismatch.

## Format

`terrain.json` (human record) and `terrain.properties` (what the server reads), plus six `heights/<FACE>.bin` files of
big-endian signed 16-bit metres and six `materials/<FACE>.bin` files of one byte a sample. Rows run along chart v
(world +Z), columns along chart u (world +X), sample centres at `(k + 0.5) / N`. Faces use `CubeFace`'s bases: body +Y
is north, body longitude is `atan2(-z, x)` east positive, and the manifest's longitude offset rotates landmarks onto
face centres (Mars: Olympus Mons's meridian on +X).

Material classes are version 1's heuristic from height, slope and latitude (lowland basalt, highland, steep rock,
polar ice, volcanic, basin floor). Replacing it with the USGS geologic maps is a follow-up in the Planets epic.

## Tests

```sh
python3 -m unittest discover -s tools/planet-terrain
```

The synthetic tests need nothing. With `VOIDCRAFT_TERRAIN_CACHE` holding the 16 and 32 px/° datasets, the landmark
tests also check real places: Copernicus and Tycho are deep craters, Mare Imbrium lies far below the far-side
highlands, Olympus Mons is over 20 km high on +X's centre meridian, and Hellas, Argyre, Valles Marineris, Elysium
Mons, the north polar cap and Gale's floor are where Mars's geometry says. The Java side
(`TerrainSetReaderTest`) reads a fixture this tool wrote and checks every sample of every face matches
`FaceProjection`, so the tool and the server agree on axes, orientation and longitude.
