# Planet transfer coordinator

> **Current decision:** [ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md) records what Issue #39 built and accepted. This file is the October 2026 record recovered from PR #706; where they differ, ADR-0163 wins (it does not adopt the seamless handoff, normal-flight approach controller or per-system checkpoint participants, which are #41's or not needed).

Issue [#39](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/39) introduces an engine-neutral,
single-operation coordinator. It consumes the durable identities and immutable evidence described in
[`planet-transfer-persistence.md`](planet-transfer-persistence.md). This layer does not qualify the
native engine operation, enforce world isolation itself, or provide a playable landing experience.
Those are integration obligations in the approved implementation plan.

## Execution and durability

All methods belong to the thread that constructed the coordinator. `advance` names the existing
`TickPhase`: P0 reconciles writer acknowledgements, changes lifecycle fences, and reactivates the
ship; P8 prepares destinations, collects checkpoints, performs the native operation, inspects
ownership, and places crew; P10 submits persistence. Duplicate notifications for one phase do no
work. Reversed ticks or phases are refused.

Admission requires a previously acknowledged journal allocation. A repeated request returns the
existing operation or receipt; changed input under the same identity conflicts. The canonical
request fingerprint is supplied by the journal's encoding. A second unresolved operation is refused.

The coordinator permits one outstanding journal decision. A submission is never an acknowledgement:
the completion token, generation, durable result, and published immutable snapshot must all agree.
Both the complete intent and the subsequent INVOKING record must be acknowledged before the native
operation. The operation is entered at most once in a live coordinator, including when it throws.
Recovery never enters that operation at all.

The request's poses remain its original sampled evidence. Immediately before invoking, the adapter
supplies a current-tick `Invocation`, preserving identity, model anchor, scale and dimensions while
recomputing the moving planet's target. A stale frame cannot authorize a native operation.

## Recovery and containment

Every saved stage is reconciled against independently observed engine ownership, stored ownership,
inventory and roster verification, and participant checkpoint generations. The saved stage does not
prove where the hull exists. A new adapter fence must meet the saved epoch, and observations must
match its handle, adapter binding, request and current tick. Incomplete inspection means wait;
complete but conflicting, missing or duplicate ownership requests containment.

Successful source or destination evidence permits crew placement and lifecycle/index reactivation.
Only then is a terminal receipt persisted, with the storage obligation discharged. Transfer-owned
resources are released after that receipt is acknowledged, followed by clearing the active record.
An already durable receipt must agree with recovery; cancellation remains cancellation. Recovery
never imports inventory from a checkpoint or creates replacement hulls or entities.

Quarantine is sticky. A containment result must prove that interactions, login attachment and ship
simulation are blocked and evidence preserved. An unsuccessful containment result produces a
fatal-world outcome for the platform guard. A storage failure or ten-second monotonic write deadline
also produces that outcome, invalidates the writer and retains resources. The runtime must act on
this outcome before allowing gameplay; merely displaying it is insufficient.

## Bounded work and refusal

Each P8 work step receives at most 128 cells, one newly requested chunk and 64 total transfer-owned
tickets across both dimensions. Preparation, checkpointing, readiness, ownership inspection and
crew placement report usage. Lifecycle completion uses a cached-only budget. These checks enforce
the port contract; they cannot undo excessive work already performed by a broken integration.
Adapters must honor the limits while doing the work and be measured independently.

Preparation and readiness have a 1,200-tick deadline checked before further work. A destination
refusal or cancellation before fencing persists a cancellation receipt and releases only that
request's resources. After fencing, cancellation requires fresh source ownership evidence before
reactivation. Unknown outcomes after invocation remain recovery obligations rather than retries.

The immutable model caps hulls at 4,096 blocks, 16 occupied shipyard columns and 64 passengers, of whom
16 may be players ([ADR-0170](decisions/0170-production-planet-handoff.md) raised the first limits of 512, four
and 16); the journal additionally caps the encoded active bundle at 1 MiB. Exceeding supported admission
limits is a named refusal and does not itself bring down the world.

## Verification scope

`PlanetTransferCoordinatorTest` and `PlanetRecoveryTest` exercise every saved stage with independent
engine and stored ownership, crashes on both sides of journal commits, failed writes, delayed and
duplicated acknowledgements, stale frames/epochs, cancellation, timeouts and failed containment.
`PlanetJournalTest` covers the journal's own codec and store. None of these is evidence of live Minecraft/VS
recovery; the live runs are in [`verification/issue-39-planets/runtime/`](../verification/issue-39-planets/runtime/README.md).

Run:

```text
./gradlew :voidcraft-domain:test :voidcraft-persistence:test checkFormat checkArchitectureSources --no-watch-fs
```

This layer alone wires no transfer runtime. `PlanetRuntime` runs it on a live server
([ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md),
[ADR-0170](decisions/0170-production-planet-handoff.md)).
