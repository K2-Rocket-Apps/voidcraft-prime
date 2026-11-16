# Flak Cannon weapon family: design and implementation plan

Owner request: "VOIDCRAFT PRIME — FULL FLAK CANNON IMPLEMENTATION" (2026-11-16). Implementation issue: #716.
Base: `develop` at `5ea030090`. Target: `develop`. The PR is not merged by the implementer.

## 1. What a flak cannon is here

An unguided, graded (LIGHT / STANDARD / CAPITAL) turreted cannon that fires a physical, server-authoritative
shell. The shell flies straight along the committed firing direction and bursts on the first of:

1. **Contact**: it meets a holding shield face, a hull cell or a loaded world block (the existing swept fuse).
2. **Proximity**: a foreign hull cell lies within the class's proximity radius of the shell (bounded search,
   only when a ship's bounds are near the shell).
3. **Timed / range fuse**: the shell has flown its *fuse distance*. The fuse distance is set at fire time by
   the server: the range to the firing seat's designated target's lead point when there is one, otherwise
   the class's maximum range. `FuseKind.TIMED` stops being an enum-only value: flak is its first real user.

A burst is one authoritative event. It resolves a **bounded multi-target blast**: up to
`FlakTuning.MAX_BURST_TARGETS` ships whose bounds meet the burst sphere are considered; for each, the nearest
solid cell inside the burst radius (a bounded cube search, at most (2r+1)^3 samples, r <= 5) is the anchor of
one `DamageKind.BLAST` `DamageRequest` submitted to the existing `DamageEngine` with the burst point as the
approach origin, so shields, polarization, armour, crew and protection rules decide the outcome exactly as
they do for a torpedo. Nothing else applies damage.

**Energy accounting (explicit decision).** A burst never multiplies its budget. Each target gets a weight
`w = 1 - 0.6 * d / r` (d = distance to its anchor, so a direct hit has w = 1 and the rim 0.4). Shares are
`E * w_i / max(1, sum w)`. One target at the centre receives the whole shell energy; three targets in the
cloud share it. The total submitted is always <= the shell's energy, which is the energy the capacitor paid.

**No duplicate damage.** One shell produces exactly one burst (the shell is removed from the registry before
any request is submitted), each ship at most one request per burst, each request carries the shell's cause
reference, and fragment visuals are client-side presentation only.

## 2. Architecture (where it fits)

| Concern | Existing system | Flak change |
|---|---|---|
| Family identity | `WeaponKind` (wire ordinal) | append `FLAK` |
| Round identity | `MunitionKind` (wire ordinal) | append `FLAK` |
| Mount balance | `WeaponTuning.forKind(kind, grade)` | `lightFlak / flakDefaults / capitalFlak` |
| Shell balance | `ProjectileTuning` | `flak(grade, fuseMetres)` + `flakGrade(tuning)` probe (as Nullstar) |
| Flak-only constants | new `FlakTuning` (model) | radius, proximity, fragments, barrage, falloff |
| Component type | `WeaponTypes` / `WeaponExtensionCodec` / `WeaponDiscoveryRules` | `weapon/flak_mount`, `flak_cannon[_light/_capital]` |
| Fire command | `WeaponSystem.requestFire` (station pipeline) | flak branch, Barrage as a mode of the same command |
| Shell spawn | `ProjectileRegistry` via a `FlakLaunch` (as `NullstarLaunch`) | muzzle = barrel tip, world velocity = full muzzle speed, no ship velocity inheritance |
| Fuse + burst | `ProjectileSystem.tryDetonate` | flak path: proximity + timed fuse, `FlakBurst` resolver |
| Damage | `DamageEngine` | unchanged; flak submits ordinary BLAST requests |
| Presentation events | `ProjectileEffectHook` / `ProjectileBroadcast` | new `FlakBurstEvent` + `FlakBurstPacket` (seeded) |
| Shield/hull feedback | shield impact broadcast, hull spark budgets | unchanged authority; flak-styled pepper/sparks driven by the committed impacts |
| Audio | `CombatCue` registry, `CombatAudio`, `sounds.json` | `FLAK_FIRE_*`, `FLAK_BURST_*`, `FLAK_PASS` cues |
| Graphics budgets | `GraphicsSettingsHolder` | flak fragment/aftermath budgets per preset |
| Loadouts | `EndeavourHull`, `EndeavourTwoHull.capitalTable` | light cannon on the Endeavour; capital twin through the refit table |

Valkyrien Skies stays behind the existing ports (`ShipLocatorPort`, `ShipStatePort`, `ShipBlockPort`); flak adds
no VS call.

## 3. Class tuning (starting values, balanced against existing weapons)

| | Light | Standard | Capital |
|---|---|---|---|
| Fire interval | 20 t (1 s) | 40 t (2 s) | 60 t (3 s) |
| Shell energy (EU) | 150 | 300 | 600 |
| Burst radius (cells) | 2 | 3 | 5 |
| Max range (m) | 150 | 200 | 300 |
| Proximity radius (cells) | 1.5 | 2 | 3 |
| Muzzle speed (m/tick) | 12 | 10 | 8 |
| Visual fragments (Medium) | 6 | 10 | 18 |
| Durability | 60 HP | 100 HP | 250 HP (ComponentGrade) |
| Arc half-angle | 70 deg | 60 deg | 55 deg |
| Turret slew (visual) | 360 deg/s | 180 deg/s | 70 deg/s |

Capital **Barrage** = three real shells over 8 ticks (0 / 4 / 8) with deterministic +-1.2 deg offsets and fuse
distances `d-6, d, d+6`. It pays 3x shot energy (the capacitor holds three capital shots), 4x heat, and
sets a 2.5x cooldown. Refusals are the normal ones (power, heat, cooldown, arc, interlock, permissions).

## 4. Stages (one commit series, one PR)

1. Investigation, this document, implementation issue, branch.
2. Mechanics: kinds, tunings, fire, shell creation, fuses, bounded burst, unit tests.
3. Blocks, assets, discovery, Endeavour LIGHT + Endeavour 2 CAPITAL, power/arc tests.
4. Turret block entity + renderer: tracking, elevation, idle servo, charge glow, recoil per class.
5. VFX: muzzle flash, shell body + tracer, layered starburst, sub-bursts, shock ring, aftermath.
6. Shield pepper, hull sparks, audio, camera kick, tactical integration, Barrage control.
7. Quality presets/LOD, live-combat scenario, dedicated-server + real-client evidence, ADR, docs.

## 5. Stage 4: the animated turret (as built)

- **Block and block entity.** `FlakCannonBlock` extends `WeaponMountBlock` (now non-final with a protected
  constructor), so every rule that reads a weapon mount (orientation meaning, discovery, arc) still applies.
  It adds a `FlakCannonBlockEntity` that holds, saves and syncs nothing. The block model is now only the fixed
  base and traverse ring. The item models keep the full static turret so inventory icons are unchanged.
- **Server, presentation only** (`bootstrap/weapon/FlakTurretPresentation`):
  - `voidcraft:flak_shot` is sent from the same `FlakShotEvent` the shell was registered from (via
    `HookFanout`). It carries the VS ship id, the mount's shipyard cell, the class, the Barrage index and the
    shell's heading turned into the ship's frame. Interest is the weapon-fire radius (192 m).
  - `voidcraft:flak_turret` is each ship's turret lay toward its guiding lock (the same lock the fuse is cut
    from), a tracking flag and the capacitor as a byte. It is checked every 4 server ticks, sent only on change
    (quantised to 1/64 and 1/255) or every 40 ticks, capped at 32 turrets, over a 128 m interest radius.
- **Client** (`FlakTurretClientState`, `FlakCannonRenderer`, `voidcraft-client` `FlakTurretMotion`):
  - Per-class servo traverse and elevation rates (light 12/10, standard 8/7, capital 5/4 °/tick).
  - Elevation is clamped to `90° − arc tolerance` (20°, 30° and 35°).
  - Per-turret seeded idle scan, which holds still under reduced motion.
  - Class recoil (2, 2.75 and 3.75 px; the capital housing also rocks). A Barrage shell recoils its own
    barrel, and single shots walk across the barrels.
  - Muzzle heat glow fades over 30 ticks. The capacitor glow strips turn amber while tracking.
  - A shot packet snaps the turret onto the shell's real heading, so recoil and aim agree with the server.
- **Moving and rotating ships.** Every direction on the wire is ship-local and VS draws a ship's block
  entities in the ship's own frame, so a laid turret stays on target however the hull moves or turns.
- **No nested-viewscreen duplicates.** State is advanced only on `END_CLIENT_TICK`, and rendering is a
  pure read with the partial tick. A viewscreen's nested pass draws the same turret pose again and never
  advances or creates a second one (tested).
- **Evidence.** `verification/issue-716-flak-cannon/capture.sh` photographs the three classes in a real client.
  It injects turret state into the same client table the packets fill.
