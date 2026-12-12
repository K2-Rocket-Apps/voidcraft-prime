# USS Strake

An original hand-authored STANDARD-class **blade escort** between the *Endeavour* (~2.3k blocks) and the
capital *USS Tempest* (~244k). She is **not** a Cosco/Tempest `HullProfile` sibling and **not** an Endeavour
saucer/nacelle copy. Record: [ADR-0122](decisions/0122-uss-strake-redesign.md).

| | |
|---|---|
| Id | `strake` |
| Blocks | **10,729** (`StrakeHullTest`; 10,782 before the Lumen computer fit-out, 10,784 before the Automation Console, 10,785 before the Defense Console, 10,786 before the transporter fit-out, 10,791 before the twin drone bays) |
| Class | STANDARD systems (Issue #271): no capital block, no light combat fit |
| Shape | Spear bow, swept delta wings ending in blade nacelles, sculpted white command blister, dorsal fin |
| Extent (ship-local) | x -20..20, y 0..14, z -47..52 (about 99 m long, 41 m across the nacelles) |
| Mass (block-weighed, 1,000 kg a block) | 10,729 t (10,729,000 kg) |
| Crew consoles | 8 seats: Captain, Helm, Tactical, Operations, Science, Damage Control, Engineering (bridge and aft); with the viewscreen console and the Computer Station, 10 bridge and engineering consoles in all; and the Transporter Operations console in the main hall |

## What she looks like

`StrakeShape` lofts her from a table: a primary hull whose cross-section is a rounded lozenge (a superellipse),
tapering to a needle bow at z = 52 and a narrow stern at z = -46; a command blister that swells over the bridge;
two delta wings swept back from the hull; a blade nacelle on each wingtip, radius 2.8 swelling aft and running out
to a point forward; and a dorsal fin that rises to a tip aft. Her skin is three ordinary hull materials
(`StrakeSkin`): flat off-white `hull_marking_light` paint on the upper surfaces, grey `hull_plating` on the flanks
and nacelles, dark `belt_armor` on the belly, leading edges and nose, with near-black `hull_marking` trim and her
name, **STRAKE**, painted along both wings. Corridor lamps and the nacelle "warp strips" are vanilla `sea_lantern`
(as the Endeavour's collectors are vanilla blocks). Red and green navigation glass marks the wing tips.

## Systems

- **Bridge** (z = 22..34): Helm and Tactical on the front row facing a seven-by-four main viewscreen set into the
  forward bulkhead (z = 35) with a lit lintel; Captain, Operations and the viewscreen console behind them; Science
  and Damage Control to starboard; Engineering, the Computer Station (4, 2, 29) and an instrument viewport to port. The corridor from the doorway to
  the screen is air above deck height; `StrakeHullTest` fails if anything stands at eye height in it.
  Side glazing and a clerestory under the blister look out to port and starboard.
- **Main hall** (z = -14..20): life support, gravity, the starboard airlock with its keeper, ribs and lamps and
  skylights.
- **Engineering** (z = -38..-16): six STANDARD reactor cores in two three-high towers either side of the aisle
  (sandbox/spawn capped at 450 W each, a 2.7 kW plant), a three-block storage bank, a **breaker in series on the main
  bus**, the second Engineering console, and the ship computer's core.
- **Power**: real conduit, routed by `StrakePower` (see below).
- **Weapons**: bow beam mount in the needle tip; an exposed torpedo launcher beside it, with two magazines inside
  the nose core; three STANDARD `phaser_array` (port and starboard nacelle, stern); a STANDARD
  `tractor_emitter` under the keel; point defense on the command blister.
- **Sensors and eyes**: search and survey arrays on the blister brow; six hull cameras (bow, stern, both nacelles,
  dorsal, ventral).
- **Shields**: six face emitters (forward, aft, port, starboard, dorsal, ventral).
- **Propulsion**: four main engines on each nacelle (drive), four retro engines on the wing edges (brake), 50 lift
  engines in the keel centred on her centre of mass, sixteen maneuvering thrusters (twelve lateral, four dorsal).
- **Life support**: four units in the hull and one in the airlock's wall; two gravity generators.
- **Ship computer** ([ADR-0136](decisions/0136-lumen-ship-computer.md), [`lumen.md`](lumen.md)): one
  `voidcraft:computer_core` (8 W) in engineering's aft row at (1, 2, −36), beside the middle storage block and on the
  plant's own deck conduit aft of the breaker, so it needs no routed run (a first site against the starboard wall
  needed one, and that run bypassed the breaker); and the Computer Station on the bridge. One core is the whole
  computer: losing it silences Lumen and leaves every console working by hand.
- **Airlock**: starboard housing at z = 17..19 with a pressure door at each end.

## Transporter (ADR-0157)

Two pads set into the main hall's deck at `(5, 1, 8)` and `(5, 1, 10)`, each with an emitter six cells above it at
`y = 7`; the Transporter Operations console at `(3, 2, 9)` facing starboard, its operator at `(2, 2, 9)`; a STANDARD
core at `(6, 2, 9)` and a STANDARD pattern buffer at `(6, 2, 10)` against the port wall, both fed by the hidden-conduit
router (`StrakePower`). The plan placed the buffer at `(6, 2, 11)`; no hidden structure touches that cell, so the router
could not reach it, and it stands one cell forward, beside the core. Pad to pad works on her from T3; see
[`transporters.md`](transporters.md).

## Power: how it is made, and what proves it

The old Strake spawned with degraded systems because eight passes had each assumed the last had not undone them.
Now:

1. Equipment is placed; every cell that holds equipment is recorded (`Builder.place`).
2. The main bus, the reactor towers' conduit columns, the deck rows and the lock's feeds are laid explicitly.
3. `StrakePower` floods the generating network from the reactors, then for every load with no face-adjacent powered
   node lays the cheapest unbroken run of conduit through *hidden* structure (hull liner, wing and nacelle core, nose
   core, never interior air, never a reserved cell, and no outer skin cell but one row of keel-corner cells under a wing root; the airlock's own feed is laid explicitly beside its housing). If no run exists it **throws** and names
   the load.
4. `Builder.verify` throws if any equipment cell was overwritten by a later pass.

Tests: `StrakeHullTest` (every load has a face-adjacent node *on the network that reaches a reactor*, no conduit is an
island, the breaker is in series, no mount faces a wall, the crew hull and crew airlock retain life support while either drone launch chamber vents, every
console and the airlock can be walked to, the sightline is clear, she is not a filled box and fits her arena),
`StrakeReadinessIntegrationTest` (production discovery: shields charge, no load isolated, condition NOMINAL, the beam
charges) and `StrakeSystemsIntegrationTest` (she lifts off, hovers, flies, stops, turns and strafes under gravity; her
beam hits a drone, her exposed tube fires through Tactical's guarded torpedo salvo, each STANDARD
phaser strikes a target, her STANDARD tractor refuses shields then captures, pulls and releases;
each of six shield faces absorbs a hit and an overload collapses one face only; the
breaker splits the network; her lift bank is centred on her centre of mass and out-pushes her weight).

## Commands

```
/voidcraftdev scenario sandbox ship strake
/voidcraftdev scenario fleet ship strake
/voidcraftdev ship spawn strake
```

Live checks: `scripts/strake-live-smoke.sh` (dedicated server). Real-client tour:
`verification/strake-tour/capture.sh [dir]` writes 19 frames (bow quarter, both beams, stern, dorsal, front, rear, a low
cinematic, the nacelle engines, the bridge from above, bridge entry, captain and helm viewscreen, bridge consoles,
bridge looking aft, main hall, airlock, engineering, the reactor towers). `STRAKE_FILM=1` also films a flythrough to
`strake-tour.mp4`; `STRAKE_PASS=off` runs with the viewscreen's hull-camera pass off; `STRAKE_REMESH=1` rebuilds every
render section first (a diagnostic).

## Honest remaining lint and limits

See `docs/decisions/0122-uss-strake-redesign.md` and the pull request's report for the verification record. Known:

- `/voidcraftdev lint` reports the airlock as invalid while her controller is parked: the lint reads the airlock's
  published rows, which for a parked controller carry no layout (`ShipLintAtmosphere`, `ShipLintAccessibility`). It is a
  lint gap, not a hull defect: run the lint while a cycle is in progress.
- Her bridge, main hall and engineering are one pressure room joined by open doorways; the survivability checks
  (`reactors_one_room`, `life_support_one_room`) therefore fail, as they do for the Endeavour. Splitting them with
  automatic blast doors needs the scripted Damage Control step the Cosco's sandbox runs.
- She is a heavy hull: 8 main engines give her about 1.9 m/s^2 forward, her turns are slow (STANDARD 250 kN thrusters
  on a 10,729,000 kg body), and she carries no hangar, jammer, decoy or spinal mount.

## Real-client evidence and the large-hull rendering fix

`verification/strake-tour/captures/` holds the 20 stills and the 85 s flythrough (`strake-tour.mp4`) of the final hull,
taken by `verification/strake-tour/capture.sh` from a real development client under Xvfb (software rendering).

Those older tour images used a distance reload to hide missing 16x16 sections. Issue #494 reproduces
the defect without that workaround: all 10,782 blocks reached the client, but its VS active set held
only 40 of the server's 42 columns, so two solid sections never entered VS's render list.

[ADR-0127](decisions/0127-canonical-vs-active-chunk-serialization.md) records the root cause and fix:
VS's positional deltas started from differently ordered hash-set arrays after the create packet.
The adapter now canonically sorts the existing active-column representation before any baseline
is created, on both server and client. It changes neither the block models nor the safety interlock.
`python scripts/large-hull-visibility-smoke.py --prepare` checks a fresh Strake, Tempest and Cosco,
with Endeavour as the control. The witness compares the authoritative ship ID, expected full block
count, coordinate/state SHA-256 and exact active membership, then photographs four angles without
a reload or remesh. See [`verification/issue-494-large-hulls/`](../verification/issue-494-large-hulls/).

The old tube also lay behind the nose. It now sits beside the bow beam, with its own connected
feed; crew salvos use the unchanged own-hull interlock. Both Strake and Endeavour have STANDARD bow
beams, torpedo tubes and shields. Strake's larger structure and STANDARD flank phasers do not make
every frontal engagement an automatic victory; the controlled comparison uses equal initial
charge and the same production crew policy, and reports the outcome rather than prescribing one.

The corrected tube is authored on newly spawned/template-built Strakes. A persistent older hull
keeps its existing blocks: move the tube to `(1,4,52)` and feed it at `(1,4,51)`, relative to its hull
origin, or rebuild the developer spawn. The rendering correction applies on load without relocating blocks.

The airlock still (`17-airlock`) is a poor frame: it shows the lock's inner wall, not the doors.
