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
