# ADR-0060: Shield balance, field interception, impact localization and combat presentation

- **Status:** **Accepted**
- **Decision date:** 2026-09-27
- **Owning request:** the repository owner's direct bug report — screenshots of shield ripples far
  from the hit, shields that collapsed on the first hit, a red-then-green patch that never went
  away, a clipped Engineering console, and a request for a shield stress test, a physical console
  ship and a crewless sandbox. There is no separate GitHub issue.
- **Amends:** [ADR-0021](0021-shield-power-overcharge-collapse.md)'s default balance
  (`ShieldTuning.defaults()`), keeping its original by name; [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md)'s
  default shield frequency; [ADR-0023](0023-client-shield-impact-presentation.md)'s anchor and effect
  lifetimes; [ADR-0043](0043-point-defense-engagement-presentation.md) D5's beam row (48 → 84 quads);
  [ADR-0058](0058-one-command-combat-scenarios.md) by adding two scenarios and a per-scenario arena
  guard.
- **Developer guide:** [`docs/quick-combat-scenarios.md`](../quick-combat-scenarios.md) ("Shield
  stress", "Sandbox — the Endeavour"); [`docs/dev-commands.md`](../dev-commands.md) ("Shield
  balance profiles", "Flying the Endeavour by hand").
- **Verification:** `ShieldStressScenarioIntegrationTest`, `SandboxScenarioIntegrationTest`,
  `CrossHullBeamIntegrationTest` (field interception, both ways), `ShieldImpactSurfaceTest`,
  `ShieldImpactEffectsTest`, `ShieldStrikeMemoryTest`, `ShieldRippleGeometryTest`,
  `WeaponTracerGeometryTest`, `WeaponTracerStyleTest`, `EngineeringConsoleLayoutTest`, every build;
  `verification/shield-beam-upgrade/` and `verification/sandbox-tour/` (real client screenshots).

## Context

Five things were wrong, each visible in the owner's screenshots, and each had a cause in code rather
than in taste.

1. **Every hit collapsed a face.** Issue #21 chose 96 watt-ticks per emitter before any weapon
   existed; Issues #25 and #26 then tuned weapons against armour (250 a beam shot, 2000 a torpedo,
   4000 a spinal shot) and nothing went back to the shields. A face never absorbed a second hit.
2. **Half of every hit skipped the field.** Fresh shields radiated 50.0 GHz and every default weapon
   fires at 50.5 GHz, inside the "excellent match" band, so every untuned hit on every untuned shield
   bypassed 500 permille while the face was up.
3. **Ripples appeared at the wrong place.** The anchor projected the hit onto the field box's face and
   clamped it to a margin, so a hit near an edge or on a long hull drew its ripple somewhere else;
   collapse and recovery were drawn at the face centre, not where the face gave way.
4. **The red-then-green patch lingered.** A collapsed or overloaded effect was held until the next
   event for that region. An event the viewer missed — out of range, or the ship deleted — meant it
   stayed for the session.
5. **A charged face let a beam through.** A shot found its target only by walking into a solid
   cell, and the shield was weighed where that cell was. A beam whose line ran down a crater an
   earlier shot had cut met no cell, so no shield was ever asked. The shield-stress scenario below
   found this.

## Decision D1 — A face absorbs real weapons, and sustained fire drains it

`ShieldTuning.defaults()` is now 1000 watt-ticks and 4 W recharge per emitter; every other value is
Issue #21's. Issue #21's balance stays, by name, as `ShieldTuning.issue21Reference()`.

| Face | Capacity | Recharge | Against a beam (≈6.25 W sustained) | Against one launcher (20 W) |
|---|---:|---:|---|---|
| 1 emitter | 1000 | 4 W | drains; collapses after ~6–8 hits | collapses on the first round |
| 2 emitters | 2000 | 8 W | holds | absorbs one round, collapses on the second |
| 3 emitters | 3000 | 12 W | holds | absorbs two rounds, collapses on the third |

8 W per emitter was tried first. It let a three-emitter face refill fully between torpedoes, so a
lone launcher could never bring it down (the ambush's second raider absorbed six rounds at full
charge); 4 W makes sustained fire matter.

A server picks a profile with `-Dvoidcraft.shieldTuning=standard|issue21` (`VoidcraftBootstrap`
logs which; an unknown name warns and falls back to `standard`). Issue #31's canonical cascade was
designed against a one-emitter face that a torpedo defeats outright, so `CascadeHarness`,
`scripts/torpedo-cascade-smoke.sh` and `scripts/combat-scenario-smoke.sh` name `issue21` explicitly
rather than depending on the default.

## Decision D2 — A fresh shield radiates 25 GHz

`ShieldRegionState.DEFAULT_FREQUENCY_GHZ` is 25.0, a quarter of the way up the band, so an untuned
weapon is out of an untuned shield's match range and bypasses nothing. A crew earns a bypass by
tuning toward the other ship, which is what Issue #22's match curve exists to reward.

## Decision D3 — A shot meets a charged face where its path enters the field

`WeaponSystem.resolveFire` asks `ShipSegmentSweep.firstField` for the first shield field its path
enters, through a `ShieldFieldLookup` port (`ShieldSystem.fieldLookup()` in production). When the
face it enters is **holding** — it has an emitter, is enabled, is not collapsed and carries charge —
and the entry comes before any block the path strikes, the damage request is anchored half a metre
inside the field on the path. The shield absorbs first; whatever it cannot hold walks on from there
into the hull, because the damage pipeline's ray walk already skips empty cells. The tracer is drawn
to the field. When the face is down the shot behaves exactly as before: it strikes whatever block its
line really meets, which may be another ship beyond a clear line through this one.

The region is classified by the same `ShieldClassifier` the damage path uses. A path that starts
inside a field (point blank) finds that ship by its blocks. The unpowered one-unit placeholder every
bank starts with is not a field.

## Decision D4 — Impacts are drawn where they landed

`ShieldImpactSurface.anchor` keeps the struck point, stands it 0.75 m out from the hull along the
face normal, clamps it only far enough to keep a 0.75 m margin inside the face, and shrinks the
ripple's cap to fit rather than moving the ripple. `ShieldImpactBroadcastHook` remembers the last
struck point per ship and region (`ShieldStrikeMemory`, 256 ships, least-recently-struck evicted), so
a collapse or recovery is drawn where the face gave way; a region with no emitter broadcasts no
recovery.

## Decision D5 — A held effect ends even when its ending event is missed

A collapsed or overloaded effect is held at most `ShieldImpactEffects.HELD_MAX_TICKS` (300) after the
last event for its region — a collapse recovers after ten seconds unless still overheated, so fifteen
seconds without word means the word was missed. An absorbed hit replaces a stale collapse on its
region; a hit on a strained face resumes the strain. Effects for a ship the client can no longer see
are dropped after a 40-tick grace, and every effect is cleared when the client level changes or the
player disconnects. The replicated ship-alert HUD still says whether a face is down.

## Decision D6 — Shields and beams read like the reference art, within a stated budget

Shields: a lit section of blue hex lattice over the struck area (`ShieldRippleGeometry` shell rings),
concentric rings spreading from a white-hot centre, a trailing ring, an additive under-glow in the
field colour, and a spark burst (electric sparks with crits), all budgeted: 16 sparks a tick, 32 held,
halved with reduced flash. Severity and collapse keep their palette; the field itself is blue
(0x3FA9FF, 0x56B4E9 when colour-safe).

Beams: a white-hot core, a feathered glow and a wide feathered halo, a muzzle flash and an impact
flash — seven quads a tracer where there were four. The live cap stays at 12 tracers, so the worst
case is 84 quads, up from 48; ADR-0043 D5's table and `PointDefenseTracerStyleTest` record the new
figure. Beam sparks are capped at 20 an impact and one in three is lava.

## Decision D7 — Consoles are laid out from their text, and the HUD stays out of them

`EngineeringConsoleLayout` flows the reactor keys by their measured label widths into rows that fit
the panel, and gives the shield-allocation rows their own column, so no label is clipped and no row
falls off screen at any GUI scale the panel fits. `ShipAlertHud` and `ScienceHud` draw nothing while a
console screen is open (`ConsoleScreens.isConsole`).

## Decision D8 — `scenario shield-stress`: a pass is proof hull damage only came through a downed face

A stone-cored, belt-armoured target (one emitter port, two starboard, one each forward, aft,
dorsal) and two beam gunboats laid on its broadsides fire three-beam volleys for two minutes. Shot
lines come from the shield system's own numbers — absorbed energy, collapse, charge against
capacity — which `ScenarioDamageLedger` now records as a shield effect hook, alongside cells
damaged. A watch fails the run if any cell is damaged while every face is up. The target's core is
solid because a hollow hull let one breaching beam bore through both walls and leave a clear line
(that is how D3's bug was found); its broadside lines are offset so neither gunboat's crater opens
a line for the other.

## Decision D9 — `scenario sandbox`: a real ship, nobody aboard, the lock kept for you

`EndeavourHull` is a 1,927-block ship with every console role on one bridge (plus a second
Engineering console aft), a 7 × 3 main viewscreen fed by a nose hull camera, a working airlock, life
support, a warp core, storage behind a breaker, a beam turret, a launcher, both arrays, point
defense, six thrusters and four engines, all conduit-fed and all discovered from blocks.

- **Nobody aboard.** A setup engineer caps the four warp cores at 450 W each (#241) through
  Engineering and stands down (`ScriptedCrew.release`) before the run starts. Every console is then free.
- **Not guarded.** `ScenarioDefinition.guardsArena()` defaults to true; the sandbox returns false.
- **The lock is kept.** A pressure door has no handle by design (`AtmosphereDoorBlock`), so a monitor
  reads where the player stands (`ScenarioStage.observerPosition`, which records nothing) and
  requests `airlock.request_cycle` as they walk up to the outer door, step into the lock, or walk up
  to the inner door from inside. It never moves the player (#247 still holds: nothing teleports).
- **Only the player damages.** Scoped claims name the player's own actor for both ships, so their
  console shots commit and `/voidcraftdev fire` from the drone at the Endeavour gives damage control
  real work; no scripted seat can.
- A shielded target drone stands on the beam turret's line, 90 m off the bow.
- **Four cores, not two.** With two (900 W), a launcher and point defense each drawing 400 W while
  charging took nearly all of it; the emitters sat at 3–4 % and the hull camera, and so the main
  viewscreen, read UNPOWERED on a live client. `SandboxScenarioIntegrationTest` now requires every
  face at full charge and the camera served.

## Consequences and known limitations

- **Torpedoes do not use D3.** A round meets a ship at its swept contact fuse, as before. Detonating a
  round at the field box would move every torpedo impact 1.5 m out and change Issue #31's canonical
  cascade; that is a separate decision.
- **Interior hits classify by where the shot came from**, as they always did (`CLASSIFY_BY_INCOMING`):
  a beam that entered through the port face and strikes the inside of the starboard wall is charged to
  the port face.
- **The field is a box**, so a near miss that clips a corner of it is absorbed.
- **A face that recovers under fire goes straight back down**: it returns nearly empty and recharges
  at 4 W per emitter. That is the balance working; `shield-stress` shows it.
- **The sandbox drone is inside torpedo arming range** (about 153 m). Back the Endeavour off first.
  Valkyrien Skies sends ships to a client only within 128 m.
- **Fixed mounts aim with the hull.** Once the Endeavour has moved, the drone is on her turret's line
  only if her pilot puts it there.
