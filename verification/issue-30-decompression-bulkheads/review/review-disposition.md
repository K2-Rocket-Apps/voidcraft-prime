# Issue #30 — independent review and dispositions

One reviewer examined the implementation in a separate agent context, first before the fixes below
and again after them on 2026-08-25. The reviewer was from the **OpenAI GPT-5/Codex model family**,
the same family as the author, so this is independent same-family review and not cross-model review.
That satisfies the review rule in `AGENTS.md`: despite Issue #30 carrying `review:cross-model`, the
repository owner did not separately request cross-model review. This record says so explicitly
rather than describing the review as something it was not.

The brief was adversarial issue-contract and correctness review across authority, lifecycle and
race ordering, bounded work, topology mutation, station integration, replication/disclosure, and
the evidence claims. The reviewer found seven blockers. Every one was fixed and re-verified by
execution; the post-fix disposition was **approved with no remaining code blockers**.

## Findings and dispositions

| # | Finding | Disposition |
|---|---|---|
| 1 | The P9 replication types had no production caller, wire codec, Fabric sender/receiver, or client revision store, so the two-observer tests stopped at an in-memory projection. | Fixed: `DecompressionReplicationHook` runs after P8, projects complete per-tick entitlements, and uses the bounded `voidcraft:decompression_state` packet. Fabric registers the client receiver; `DecompressionClientState` rejects duplicate/stale versions and clears on entitlement loss or connection reset. Coordinator, packet, and client-store tests cover two distinct observers, equal projections, change-only delivery, role erase, reconnect, unauthorized silence, deterministic encoding, and stale refusal. |
| 2 | Two accepted manual commands in one tick could leave an obsolete staged mutation when the final command returned the door to its original state. | Fixed: staging retains the original extension and removes the mutation when the final state equals it. `finalCommandReturningToOriginalCancelsCommit`. |
| 3 | Damage between P6 solve and P8 commit could be overwritten by a stale door mutation, while the published bulkhead view still claimed success. | Fixed: mutations carry the P6 `ComponentRevision`; the topology update rejects a changed component. A rejected commit reconciles the retained bulkhead view and damage-control tasks before P9. `damageBetweenSolveAndCommitWinsTheRace`. |
| 4 | Candidate admission used a production API that materialized and sorted the whole AABB entity list before truncation. | Fixed: the VS adapter invokes Minecraft's abortable spatial index through a private mixin boundary, consumes at most 65 raw entries for a 64-candidate page, and only sorts retained bounded work. Dense accepted and excluded-entry tests both assert the raw count. |
| 5 | Source overflow always admitted the same first 32 connections and copied/sorted the whole awake topology set, permanently starving later hazards. | Fixed: atmosphere exposes a retained active-connection page with a rotating cursor. Two successive 32-source pages over 80 breaches are disjoint, while per-tick work remains capped. |
| 6 | An unavailable enemy projection validated row lists but not degraded flags, reasons, omissions, exhaustion, counts, or version metadata, leaving hidden-state side channels constructible. | Fixed: `DecompressionShipProjection` rejects every interior field and counter when unavailable. Adversarial constructor tests exercise those fields, and the projector still emits only authorized owner/allied Damage Control state. |
| 7 | Door obstruction called `ServerLevel.getEntities(...).isEmpty()`, materializing every entity inside each of up to 32 door AABBs. | Fixed during the post-fix pass: obstruction uses the same abortable index with a one-entry selection budget, visits at most two raw entries, and fails closed on exhaustion. `obstructionSelectionFailsClosedAfterItsRawVisitBudget` was force-rerun. |

The reviewer also challenged an evidence sentence that said the packet test queued bytes to two
receivers. It does not: the coordinator test uses an in-memory two-observer sink, and the packet
test encodes the same payload twice to prove deterministic bytes. The Issue #30 README now states
that distinction.

## Re-verification performed by the reviewer

All commands below completed successfully. The first and third commands use
`--dependency-verification=off` only because this Windows host's existing verification metadata
does not list the platform-specific LWJGL native artifacts; no lock or verification file was
rewritten. Linux CI runs the ordinary verified build.

```powershell
gradlew.bat --dependency-verification=off :voidcraft-domain:test --tests dev.voidcraft.domain.atmosphere.DecompressionSystemTest :voidcraft-replication:test --tests dev.voidcraft.replication.atmosphere.DecompressionProjectorTest --tests dev.voidcraft.replication.atmosphere.DecompressionReplicationCoordinatorTest :test --tests dev.voidcraft.adapter.vs.BoundedSpatialSelectionTest --tests dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionStatePacketTest --tests dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionClientStateTest --tests dev.voidcraft.bootstrap.atmosphere.AtmosphereFakeShipIntegrationTest
```

```powershell
gradlew.bat :voidcraft-domain:test --tests dev.voidcraft.domain.atmosphere.DoorExtensionCodecTest --tests dev.voidcraft.domain.station.AtmosphereDoorHandlerTest --tests dev.voidcraft.domain.atmosphere.CompartmentTopologySystemTest :voidcraft-persistence:test --tests dev.voidcraft.persistence.component.DoorControlPersistenceTest
```

```powershell
gradlew.bat --dependency-verification=off :test --tests dev.voidcraft.adapter.vs.BoundedSpatialSelectionTest --rerun-tasks
```

```powershell
gradlew.bat checkFormat checkArchitectureSources --rerun-tasks
```

The last command reported zero formatting findings and zero architecture-source violations.

## Evidence boundaries

- The station integration test uses `FakeShipWorld`, not a live multiplayer server: a seated Damage
  Control lease sends a door command through the real command bus, P3/P5/P6/P8, component registry,
  and fake-Ship-API topology, then asserts that the physical connection opens.
- The two-observer, real codec, Fabric endpoint, entitlement erase, reconnect, and stale-version
  behaviours are deterministic component/integration tests. No live two-process Minecraft-client
  experiment was performed.
- ADR-0003 has no registered `ref-server`. Work caps and packet size are asserted, but no absolute
  P6/P9 latency percentile or sustained-bandwidth result is claimed.
