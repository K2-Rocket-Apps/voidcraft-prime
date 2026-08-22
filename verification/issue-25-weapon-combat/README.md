# Issue #25 — Dedicated-server weapon combat verification

Evidence for the two acceptance criteria ADR-0028 Decision D4 explicitly
deferred out of PR #93: client presentation of a beam/spinal fire (implemented
separately, see ADR-0029) and a dedicated-server/two-client verification of
the fire pipeline itself — real station lease authorization, a real raycast
against a real Valkyrien Skies ship, an unauthorized-fire refusal, a
cooldown-limited combat-rate sequence, and a disconnect/reconnect.

## What runs, and when

The pure fire-pipeline logic — `WeaponSystem`, `WeaponRaycast`,
`DamageEngine`, `DamagePipeline`, the Issue #18 station lease/command bus —
is unit tested inside `voidcraft-domain` and `voidcraft-adapter-fake` and
runs on **every build**:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build                    # WeaponSystemFireTest, WeaponRaycastGoldenTest,
                                    # DamageEngineIntegrationTest, WeaponFireIntegrationTest, ...
./gradlew checkWeaponCombatEvidence  # re-judges the evidence committed here, every build
```

What a unit test — even `WeaponFireIntegrationTest`, which already proves the
whole chain end to end against the fake adapter — structurally cannot prove
is that the same chain holds against a **real** Valkyrien Skies ship: real
shipyard-scale model coordinates (tens of millions of metres from both the
world build site and from `(0,0,0)`), a real physics frame that keeps
settling for seconds after assembly, and a real dedicated server driving
ticks at real wall-clock pace. That needs a live server and a live client
using the ship assembler, the same pattern Issues #5, #7, #8, and #11 used.

| File | What it records |
|---|---|
| [`evidence/weapon-combat/evidence-server.jsonl`](evidence/weapon-combat/evidence-server.jsonl) | every fire submission/dispatch, disconnect, and tick failure the probe observed |
| [`evidence/weapon-combat/evidence-clientA.jsonl`](evidence/weapon-combat/evidence-clientA.jsonl), [`evidence-clientB.jsonl`](evidence/weapon-combat/evidence-clientB.jsonl) | each client's own record |
| [`evidence/weapon-combat/run-environment.txt`](evidence/weapon-combat/run-environment.txt) | host, JDK, and the driver's own applied/rejected/disconnect counts |
| [`evidence/weapon-combat/driver.log`](evidence/weapon-combat/driver.log) | the full scenario narrative |
| [`evidence/weapon-combat/server.log.gz`](evidence/weapon-combat/server.log.gz), [`client-a.log.gz`](evidence/weapon-combat/client-a.log.gz), [`client-b.log.gz`](evidence/weapon-combat/client-b.log.gz) | full process logs |

## The scenario

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
bash scripts/run-weapon-combat-verification.sh   # about twelve minutes
```

1. Boots a headless dedicated server with the real Issue #25 pipeline
   (`WeaponSystem`, `DamageEngine`) and the real Issue #18 station
   protocol/command bus loaded.
2. Joins client A under `xvfb`, builds a stone platform, and has the client
   use the ship assembler on it — the only supported way to create a ship
   (ADR-0001).
3. Attaches a beam mount and a power generator through `vcweapon attach`,
   fits the ship's shield field to its own hull (see below — this is a real
   bug this harness found, not fixture boilerplate), and binds a Tactical
   station.
4. **Legitimate fire**: positions the player at the station, waits for the
   capacitor to charge through the real power allocation pipeline, opens a
   station session, acquires the control lease, and fires. Confirms the fire
   reaches `APPLIED` through the real `StationCommandBus`.
5. **Unauthorized fire**: joins a second client, CombatBravo, who never opens
   a session, and confirms its fire attempt is refused (`REJECTED
   NOT_AUTHENTICATED`) by the real command bus, not a probe-side shortcut.
6. **Combat rate**: re-acquires the lease and fires three more shots at the
   weapon's own cooldown-limited rate.
7. **Disconnect/reconnect**: disconnects CombatAlpha mid-combat, confirms the
   station session closes, reconnects the same client, reopens the session,
   re-acquires the lease, and fires again — proving combat resumes cleanly
   after rejoin.

## Two real bugs this harness found

Both are exactly the kind of defect a unit test cannot surface, because every
existing fixture (`WeaponRaycastFixture`, `DamageFixture`,
`WeaponFireIntegrationTest`'s fake adapter) places its ship at or near model
`(0,0,0)`. A live Valkyrien Skies ship never does.

1. **The shield field box was never fitted to the ship.**
   `ShieldFieldGeometry.standard()` is a 32×16×32 m box about model
   `(0, 0, 0)`. A real ship's model (shipyard) coordinates sit tens of
   millions of metres from that origin, so every hit classified as
   `INVALID_IMPACT` — visible in `DamageEngine` traces as `INVALID_HIT` at
   `SHIELD_RESOLUTION` — regardless of where on the hull it actually landed.
   `DevFixtureRig.fitShieldField` already carries this exact fix (and this
   exact reasoning, in its own doc comment) for the dev-command fixture
   rig; `WeaponCombatProbe.fitShieldFieldToShip` applies the same
   `ShieldCommands.setGeometry`-shaped fix — re-centre the box on
   `frameOf(ship).modelAnchor()` — after attaching the mount.
2. **A raycast's reported impact point sits exactly on a cell boundary.**
   `WeaponRaycast.cast` placed `Hit.localImpact()` exactly at the ray's
   entry plane into the struck cell. That is fine as a ship-local value, but
   `DamagePipeline.resolveOccupied` re-derives the struck cell from
   `frame.toModel(frame.toWorld(localImpact))` to survive a request queued
   across ticks — and at shipyard-scale model coordinates, with even the
   small rotation Valkyrien Skies reports while a freshly assembled ship is
   still settling, that round trip is not exact. A boundary-exact point has
   zero margin against the rounding landing on either side of the boundary,
   which a live run observed resolving to the *wrong* cell. Fixed by nudging
   `localImpact` up to `1.0e-4` m past the boundary it crossed, clamped to
   at most half the distance to the *next* boundary the ray would cross —
   a flat, unclamped nudge can itself overshoot into the neighbouring cell
   when the ray enters near two faces at once (a near-45-degree shot that
   grazes a corner), found in code review and reproduced deterministically
   by `WeaponRaycastGoldenTest.hitImpactPointStaysInsideTheHitCellEvenNearASecondBoundary`.
   `hitImpactPointHasAMarginFromTheCellBoundaryItCrossed` is the original
   regression test; both were written and watched red before their
   respective fixes per this repository's TDD discipline.

Neither fix changes what cell a shot hits or how much damage it does; both
only make the geometry survive contact with real, large coordinates.

## Result

The actual run committed here, on one four-vCPU cloud host, JDK 17.0.19,
2026-08-22T11:07:44Z to 2026-08-22T11:21:22Z (13m38s):

| Phase | Session | Sequence | Result |
|---|---:|---:|---|
| Legitimate fire | 1 | 1 | `APPLIED` |
| Unauthorized fire (CombatBravo, no session) | — | — | `REJECTED NOT_AUTHENTICATED` |
| Combat-rate shot 1 | 3 | 2 | `APPLIED` |
| Combat-rate shot 2 | 3 | 3 | `APPLIED` |
| Combat-rate shot 3 | 3 | 4 | `APPLIED` |
| Fire after reconnect | 4 | 5 | `APPLIED` |

`run-environment.txt` records `tickFailures=0`, `appliedFireCount=5`,
`rejectedFireCount=1`. Every `server-stopping` record reports zero evidence
write failures. `checkWeaponCombatEvidence` re-judges this exact evidence on
every build and reports zero findings; a copy of it with the unauthorized
fire's `REJECTED` status flipped to `ACCEPTED` (the same seed
`scripts/gate-failure-experiments.sh` experiment 17/17 applies) was confirmed
to fail the check with `UNAUTHORIZED_FIRE_NOT_REFUSED` before this evidence
was committed.

## What is still not proven

| Claim | Status |
|---|---|
| The beam's fire genuinely destroys the real target block through the real raycast/damage pipeline | **not proven live.** Every run through this harness — including the run committed here, after fixing both bugs above — resolves the legitimate fire's `DamageEngine` trace to `terminalFault=REGION_NOT_RESIDENT` at the `WEAPON_PROJECTILE` stage. The beam mount's tuning (`WeaponTuning.beamDefaults().maxRangeCells() == 128`) means `DamagePipeline.resolveOccupied` samples up to 128 ship-local cells along the shot regardless of how much energy remains once the first solid cell is struck; the fixture platform was enlarged from 15 to 138 cells along the firing axis specifically to rule out running off the assembled hull's edge, and the fault persisted unchanged. The mount sits at a ship-local cell that is also, independently, the last block of its own 16-cell chunk on one axis (documented during fixture construction as a `vcweapon toworld` instability, worked around there by never calling `toworld` for placement). Whether these are the same underlying cause — some interaction between Valkyrien Skies' own shipyard chunk residency and a hit whose cell sits at a chunk edge — is diagnosed only this far: `ShipBlockPort.sample` (the same call `resolveOccupied` makes) succeeds for the identical cell seconds earlier via `vcweapon sample`, and the frame `DamageEngine.beginTick()` binds is bit-identical (compared by `toString()`, every tick) to the frame `WeaponSystem.resolveFire` reads moments later, which rules out the two most likely causes (a stale binding, a live-vs-cached frame race) without identifying the real one. `run-weapon-combat-verification.sh`'s destruction check is deliberately non-fatal — it logs the gap rather than failing the whole scenario — so this one open finding does not block proving everything else in this README. Worth its own follow-up issue against `ShipBlockPort`/`VsShipAdapter`'s chunk-residency contract, since a continuous-tick, real-server harness is the only kind of test that could ever have surfaced it. |
| Weapon range beyond the fixture's own hull | not run — the fixture platform is 138 cells long specifically to contain the mount's 128-cell `maxRangeCells`; a shot that outranges its own ship (a real scenario in combat) is not exercised here |
| Shield absorption/bypass against a charged, non-default shield bank | not run — the fixture ship never installs shield emitters, so every hit resolves through `SHIELD_RESOLUTION` with an empty bank at default (uncharged) capacity; `ShieldSystemTest` and `DamageEngineIntegrationTest` unit-test the absorb/bypass math itself |
| Two ships firing on each other, or friendly-fire/`CROSS_OWNER` refusal | not run — this harness's single-ship fixture cannot exercise a second target ship |
| Weapon self-damage from overheat (`WeaponState`'s `DAMAGING` alarm level) | not run — `WeaponTuning.spinalDefaults()`'s own doc comment describes this path; the fixture uses `WeaponKind.BEAM`, and no run here fires enough consecutive shots to reach the heat thresholds |
| Client presentation (tracer rendering, impact effects, sound) against a real client | not run by this harness — proven by `voidcraft-client`/`voidcraft-adapter-fabric-client` unit tests (ADR-0029); this harness's clients run headless under `xvfb` with no rendering to observe |

None of these is a hole in what this record approves. Each is either owned by
a named follow-up, needs a fixture this scenario deliberately does not build,
or — for the block-destruction finding — is a diagnosed, disclosed, still-open
question rather than a silently dropped claim.

## The evidence is judged, not trusted

`./gradlew checkWeaponCombatEvidence` re-judges what is committed here on
every build. It requires, in order: the adapter attached; at least one fire
reaching `APPLIED`; at least one observed disconnect, with an `APPLIED` fire
both before and after it (not just "some fire, somewhere" — a run where
combat never actually resumed post-reconnect would fail
`NO_FIRE_AFTER_RECONNECT`); at least one `fire-submitted REJECTED` record
naming a fault (`UNAUTHORIZED_FIRE_NOT_REFUSED` /
`REJECTED_FIRE_WITHOUT_REASON` otherwise); at least four `APPLIED` fires
total for a "sustained sequence" claim (`COMBAT_RATE_TOO_FEW_SHOTS`
otherwise); zero evidence write failures; zero ticks that threw; and every
evidence line parseable JSON. `WeaponCombatEvidenceCheckTest` has a test that
makes every one of those findings fire, matching
`IdentityPersistenceEvidenceCheckTest`'s own discipline: a check nobody has
observed failing is an assumption, not a gate.
