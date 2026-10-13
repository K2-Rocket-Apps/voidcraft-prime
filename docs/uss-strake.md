# USS Strake

An original hand-authored STANDARD-class blade escort between the *Endeavour* (~2.3k blocks)
and the capital *USS Tempest* (~244k). She is **not** a Cosco/Tempest `HullProfile` sibling and
**not** an Endeavour saucer/nacelle copy.

| | |
|---|---|
| Id | `strake` |
| Blocks | **9,154** (`StrakeHullTest`) |
| Class | STANDARD systems (Issue #271) — no capital, no light combat fit |
| Shape | Spear nose, raised bridge blister, diamond sponsons, dorsal ridge, twin stern engine pods |
| Length (ship-local) | `z = -44..44` (~89 m) |
| Decks | Two (floor `y = 1`, Deck 2 at `y = 4` aft of the blister; bridge blister open to `y = 5`) |

## Systems

- Full bridge: Helm, Tactical, Captain, Operations, Science, Damage Control, Engineering,
  viewscreen console, **main viewscreen** at `z = 38` (5×4, clear sightline from Helm/Tactical),
  aft Engineering. Station blocks carry ADR-0117 physical monitor readouts.
- Starboard airlock with keeper support in sandbox/spawn
- **Six** STANDARD reactor cores (sandbox/spawn capped at 450 W each — 2.7 kW plant), storage,
  breaker, conduit trunk with **continuous face feeds** to every attached load (ADR-0016)
- STANDARD `phaser_array` (port, starboard, aft), bow beam, launcher + magazines, point defense
- STANDARD `tractor_emitter` under the keel
- Six face shield emitters, search/survey arrays, six hull cameras
- Main engines, lift engines, maneuvering thrusters, gravity generators, life support

## Power topology (post-repair)

`blueprint()` restores `power()` after `midships`/`outside`, then `feeds()` stitches an unbroken
keel path (with a `y = 2` bypass around floor loads) to every hardpoint, then prunes conduit
islands that still have no face-path to a reactor. Sensor climbs stay off the command centerline
(`x = 3`); `clearCommandSightline` removes any conduit that still lands in the Helm→viewscreen
air volume. A conduit at `y = 5` with a gap at `y = 2..4` is an island and carries no generation
even when a static neighbour scan looks fine (ADR-0016).

`StrakeHullTest` asserts face-adjacent power nodes on every required hardpoint in the **final**
blueprint, that every remaining conduit reaches a reactor, and that the command sightline is
clear. `StrakeReadinessIntegrationTest` builds her through the sandbox path and asserts shields
charge, combat loads are not ISOLATED, and the bow beam reaches ready.

## Commands

```
/voidcraftdev scenario sandbox ship strake
/voidcraftdev scenario fleet ship strake
/voidcraftdev ship spawn strake
```

Live check: `scripts/strake-live-smoke.sh` (dedicated server). Real-client tour:
`verification/strake-tour/capture.sh` (eight frames: bow/port/stern/dorsal, bridge entry,
captain and Helm viewscreens, engineering).

## Honest remaining lint

Live `/voidcraftdev lint` after a fresh spawn (not masked by the smoke script):

- **Power / shields:** PASS — single generating network, consumers reachable, six balanced faces
- **Propulsion:** PASS power-adjacent; WARN `propulsion.axis_limited` on several axes under the
  lint's simultaneous full-authority probe (forward flight still moves her in live smoke)
- **Atmosphere:** FAIL — sealed compartments PASS, but life-support is not assigned into every
  published room, several voids have no door path from compartment 1, and the airlock controller
  still lacks a published interior-door / vacuum-door route (`atmosphere.airlock_invalid`,
  `access.no_airlock`). Survivability WARNs that some reactors / life-support / generators touch
  no published compartment.

## Non-goals

No new colors or textures — existing `voidcraft:` blocks only. No Cosco generator / `ScaleTuning`.
