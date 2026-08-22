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

## Three real bugs this harness found

All three are exactly the kind of defect a unit test cannot surface, because
every existing fixture (`WeaponRaycastFixture`, `DamageFixture`,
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
3. **Nothing kept a ship's shipyard chunks resident.** Valkyrien Skies loads
   a shipyard chunk the same way vanilla loads any other chunk — by player
   proximity — and no player ever stands in the hidden shipyard dimension a
   ship's blocks actually live in; a player only ever sees the ship rendered
   at its world transform. Every run through this harness, across two
   sessions, resolved the legitimate fire's `DamageEngine` trace to
   `terminalFault=REGION_NOT_RESIDENT` at `WEAPON_PROJECTILE`, even though
   `ShipBlockPort.sample` for the identical cell had just answered a
   `vcweapon sample` moments before — this repository's own
   `station-binding-smoke.sh` and `helm-flight-smoke.sh` had already worked
   around the same gap by hand, with a manual `/forceload`, rather than
   fixing it at the adapter. Issue #95 tracked it as a disclosed, diagnosed,
   still-open gap after the fix that shipped with Decision D4 above.
   `VsShipAdapter#keepBlockRegionResident` now renews a forced-chunk ticket
   for every loaded ship's own block region every tick, recorded as
   [ADR-0030](../../docs/decisions/0030-ship-shipyard-chunk-residency-keep-alive.md).
   **A first attempt at that fix was itself still too narrow** — bounding
   the ticket to the ship's own solid-block extent plus vanilla
   `TicketType.FORCED`'s own 2-chunk `/forceload` radius — and a live
   re-run still resolved `REGION_NOT_RESIDENT`, this time diagnosed
   precisely: added logging caught `resident()` refusing chunk
   `(-1791868, 768127)`, four chunks from that attempt's ticket centre
   `(-1791872, 768127)` against a radius of three, on every tick a
   `WeaponSystem` arc check ran, not only at the moment of firing. The gap
   is not at the ship's own edge — `DamagePipeline.resolveOccupied` walks up
   to a mount's configured range (128 cells for a beam) past whatever it
   first strikes, through shipyard space nothing has necessarily built in —
   so a bound tied only to the ship's own solid blocks was never going to
   cover it. `BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN` is now 9 chunks (144 m),
   comfortably past a beam's 128 m reach; ADR-0030 and
   `VsShipAdapterChunkResidencyTest` record the reasoning and pin the exact
   live-measured gap down as a regression case.

None of these three fixes changes what cell a shot hits or how much damage
it does; all three only make the geometry and the chunk it lives in survive
contact with a real, live, large-coordinate ship.

## Result

The actual run committed here, on one four-vCPU cloud host, JDK 17.0.19,
2026-08-22T19:40:21Z to 2026-08-22T19:47:16Z (6m55s), with the Issue #95 fix
in place:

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

**The legitimate fire's `DamageEngine` trace resolved every stage clean for
the first time**, `terminalFault=Optional.empty`:
`WEAPON_PROJECTILE=RESOLVED`, `SHIELD_RESOLUTION=COMMITTED (absorbed=1)`,
`BYPASS=RESOLVED (bypassed=0)`,
`MATERIAL_ARMOR=RESOLVED (armorSpent=6, materials=voidcraft:masonry)`,
`PENETRATION=RESOLVED (toughness=30, stopped=0)`,
`BLOCK_COMPONENT=COMMITTED (blocks=3)`,
`MUTATION_COMMIT=COMMITTED (units=3)`,
`TOPOLOGY_INVALIDATION=COMMITTED (queue=ADDED)`,
`CAUSAL_FEEDBACK=COMMITTED`. The follow-up `vcweapon sample` at the target
cell confirms it: `type=minecraft:air, solid=false`, where every prior run
of this harness read `minecraft:stone, solid=true` unchanged.

## What is still not proven

| Claim | Status |
|---|---|
| The beam's fire genuinely destroys the real target block through the real raycast/damage pipeline | **proven live** as of the run committed here — see the trace and the `solid=false` follow-up sample in Result, above. Every earlier run through this harness, across two sessions and the Decision D4 and Issue #95 fixes, had resolved this to `terminalFault=REGION_NOT_RESIDENT` at `WEAPON_PROJECTILE`; see "Three real bugs this harness found" above and [ADR-0030](../../docs/decisions/0030-ship-shipyard-chunk-residency-keep-alive.md) for the diagnosis and fix. One honest limit on this proof: `run-weapon-combat-verification.sh`'s destruction check reads the target cell with a follow-up `vcweapon sample` and logs the result rather than feeding it into the committed JSONL evidence, so — unlike the `APPLIED`/`REJECTED`/disconnect claims above — `checkWeaponCombatEvidence` does not re-judge this claim on every build; it is proven by this commit's own server log, and re-proving it after a future change needs another live run of this script, the same as the two bugs above. |
| Weapon range beyond the fixture's own hull | not run — the fixture platform is 138 cells long specifically to contain the mount's 128-cell `maxRangeCells`; a shot that outranges its own ship (a real scenario in combat) is not exercised here |
| Shield absorption/bypass against a charged, non-default shield bank | not run — the fixture ship never installs shield emitters, so every hit resolves through `SHIELD_RESOLUTION` with an empty bank at default (uncharged) capacity; `ShieldSystemTest` and `DamageEngineIntegrationTest` unit-test the absorb/bypass math itself |
| Two ships firing on each other, or friendly-fire/`CROSS_OWNER` refusal | not run — this harness's single-ship fixture cannot exercise a second target ship |
| Weapon self-damage from overheat (`WeaponState`'s `DAMAGING` alarm level) | not run — `WeaponTuning.spinalDefaults()`'s own doc comment describes this path; the fixture uses `WeaponKind.BEAM`, and no run here fires enough consecutive shots to reach the heat thresholds |
| Client presentation (tracer rendering, impact effects, sound) against a real client | not run by this harness — proven by `voidcraft-client`/`voidcraft-adapter-fabric-client` unit tests (ADR-0029); this harness's clients run headless under `xvfb` with no rendering to observe |

None of these is a hole in what this record approves. Each is either owned by
a named follow-up, needs a fixture this scenario deliberately does not build,
or — for the block-destruction claim, now proven — was a diagnosed, disclosed
gap while it was still open rather than a silently dropped claim.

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
