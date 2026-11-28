# Planets epic #856: live evidence for ADR-0176's first slice (Luna and Mars)

Run on 2026-11-28 on a dedicated server from this branch, with `scripts/planet-surface-smoke.py` and the full-size
terrain sets built by `tools/planet-terrain` (Mars `mola-meg064`, Luna `lola-ldem64`, 4,096 samples a face). The
summary the rig wrote is [`summary.json`](summary.json). `mars-faces.png` and `luna-faces.png` are hill-shaded renders
of the six faces of each set (512 samples a face), laid out +X, −X, +Y / −Y, +Z, −Z.

Run it again:

```sh
cd tools/planet-terrain && python3 planet_terrain.py fetch manifests/mars.json --dataset mola-meg064 && ...
python3 scripts/planet-surface-smoke.py --terrain <dir with mars/ and luna/>
```

Gradle must run on Java 17, as CI does. On Java 21, Loom swaps LWJGL to 3.3.2 and the locked 3.3.1 then fails to
resolve.

## Binding

- `autobind: mars bound: revision 1, half-extent 77143 m, atmosphere 2314 m, gravity 0.379 g, in voidcraft:mars`.
- `autobind: luna bound: revision 1, half-extent 39542 m, atmosphere 0 m, gravity 0.165 g, in voidcraft:luna`. Luna is
  drawn 1 km in space and mapped onto her full 1:44 surface (ADR-0176 D5a, the owner's option 1); her frame follows
  Earth's orbit.

## Real terrain, read back from the generated world

Each landmark's chunk was forced and generated, a marker summoned at `positioned over world_surface`, and its Y read
back. "Surface" is the first air block above the ground; "predicted" is `64 + metres / 43.94` from the terrain set's
nearest sample. Procedural detail moves the ground by a few blocks by design.

| Body | Landmark | Real height | Predicted Y | Surface Y (air above top) |
|---|---|---|---|---|
| Mars | Olympus Mons summit | 20,013 m | 519.5 | 521 |
| Mars | Hellas floor | −6,030 m | −73.2 | −72 |
| Mars | Valles Marineris, Coprates Chasma | −5,066 m | −51.3 | −50 |
| Mars | Gale crater floor | −4,441 m | −37.1 | −37 |
| Mars | North polar cap | −2,925 m | −2.6 | −1 |
| Luna | Tycho floor | −1,415 m | 31.8 | 31 |
| Luna | Copernicus floor | −3,308 m | −11.3 | −11 |
| Luna | Mare Imbrium | −3,610 m | −18.2 | −18 |
| Luna | Far-side highlands | 8,463 m | 256.6 | 257 |

Every landmark is within two blocks of its prediction. Olympus Mons stands 593 blocks above the Hellas floor, the real
26 km difference at Earth's 1:44 scale.

## An Endeavour to Mars

1. Spawned in `voidcraft:space` (a developer fixture) and parked 20 km above Gale crater, inside Mars's upper-orbit
   band (24,686 m at Mars's scale).
2. `planet request 1 enter-orbit body=mars`, submitted through her Helm from a server seat:
   `ACCEPTED voidcraft:nav.planet_transition ... (enter-orbit sol/mars)`. The production transfer then ran:
   `ARRIVED ... region=UPPER_ORBIT`. She was `in voidcraft:mars` at y 16,601.
3. Set down 12 blocks above Gale's floor (a developer fixture on the surface leg). Under Mars gravity she fell and came
   to rest at y −31.634, and stayed there to the hundredth of a millimetre for the following minute.

## An Endeavour to the Moon

1. A second Endeavour, spawned in space and parked over Mare Imbrium 10,000 m above Luna's surface face. In space
   that is about 253 m above Luna's 1 km drawn cube: positions are scaled by 39.542 (surface over drawn).
2. `planet request 2 enter-orbit body=luna`: `accepted`, then `ARRIVED ... region=UPPER_ORBIT`, `in voidcraft:luna`.
3. Set down 12 blocks above the Imbrium floor (y −6.2). Under the Moon's 0.165 g she fell slowly, about 7 blocks over
   ten seconds, and came to rest at y −13.170, unchanged for the rest of the minute.

The first attempt was refused, and the refusal found a real bug: `OUT_OF_RANGE (122 km above the face; the rendezvous
range is 100 km)`. The range had been 100 km of Luna's *surface*, only 2.5 km of space, and in the five seconds
between parking and asking, the Moon's orbital motion carried her out of it. The range is now measured in space
(100 km or 2R, whichever is larger) for every body; Earth's and Mars's are unchanged.

## Not shown here

- The descent was not flown from orbit to the ground; the surface set-down is a fixture. A flown descent with real
  clients aboard, as `scripts/endeavour-planet-smoke.py` does for Earth, is PG6 #870's live acceptance.
- No player walked on either surface, so the player gravity mixin (jump caps, fall damage) is proven by
  `PlanetGravityTest` and the mixin's `defaultRequire` injection, not live.
- Generation cost on the R710 is PG14 #894's measurement.
