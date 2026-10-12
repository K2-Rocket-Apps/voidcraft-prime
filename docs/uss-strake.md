# USS Strake

An original hand-authored STANDARD-class blade escort between the *Endeavour* (~2.3k blocks)
and the capital *USS Tempest* (~244k). She is **not** a Cosco/Tempest `HullProfile` sibling and
**not** an Endeavour saucer/nacelle copy.

| | |
|---|---|
| Id | `strake` |
| Blocks | **9,188** (`StrakeHullTest`) |
| Class | STANDARD systems (Issue #271) — no capital, no light combat fit |
| Shape | Spear nose, raised bridge blister, diamond sponsons, dorsal ridge, twin stern engine pods |
| Length (ship-local) | `z = -44..44` (~89 m) |
| Decks | Two (floor `y = 1`, Deck 2 at `y = 4`, bridge blister roof `y = 8`) |

## Systems

- Full bridge: Helm, Tactical, Captain, Operations, Science, Damage Control, Engineering,
  viewscreen console, main viewscreen, aft Engineering
- Starboard airlock with keeper support in sandbox/spawn
- Four STANDARD reactor cores, storage, breaker, conduit trunk
- STANDARD `phaser_array` (port, starboard, aft), bow beam, launcher + magazines, point defense
- STANDARD `tractor_emitter` under the keel
- Six face shield emitters, search/survey arrays, six hull cameras
- Main engines, lift engines, maneuvering thrusters, gravity generators, life support

## Commands

```
/voidcraftdev scenario sandbox ship strake
/voidcraftdev scenario fleet ship strake
/voidcraftdev ship spawn strake
```

Live check: `scripts/strake-live-smoke.sh` (dedicated server; asserts Strake STANDARD phaser/tractor
and Endeavour LIGHT phaser/tractor via `inspect`).

## Non-goals

No new colors or textures — existing `voidcraft:` blocks only. No Cosco generator / `ScaleTuning`.
