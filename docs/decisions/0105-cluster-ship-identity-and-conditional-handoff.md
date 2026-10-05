# ADR-0105: Cluster ship identity, canonical snapshot, and conditional physical handoff

- **Status:** **Proposed and research-gated**. This is a target contract, not proof that Valkyrien Skies 2.4.11 can export or import a ship across processes.
- **Decision date:** 2026-10-03
- **Owning issue:** [#351](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/351)
- **Research gates:** [VS API audit #347](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/347), [physical prototype #352](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/352)
- **Conditional follow-up:** [mod transfer #353](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/353), [Laravel transfer journal #6](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/6), [failure/capital-hull gate #354](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/354)
- **Supplements:** [ADR-0008](0008-ship-identity-persistence-and-migration.md), [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md), [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md), [ADR-0091](0091-helm-courses-that-outlive-their-pilot.md), [ADR-0098](0098-helm-power-distribution-and-courses-handed-back.md)
- **Verification:** A supported-API audit, two-JVM small-hull round trip, restart, corruption and fault campaign are required before acceptance. None has yet passed.

## Context and hard stop

ADR-0008 persists a mapping from a world-local VS runtime ID to a `ShipKey`. On a corrupt or future-schema identity file, its D7 logs the failure and continues with an empty map, which can remint keys. That is tolerable only inside its documented local scope. In a cluster, reminting could present an old physical ship under a different globally owned identity. The first cluster slice therefore continues to address ships by `(ShardId, local ShipKey)` and leaves each ship on its home shard. It must not advertise global ship mobility.

ADR-0025's sector transition is in one process. Its production `ShipRelocationPort` is unsupported on the qualified VS 2.4.11 stack, and no supported cross-process create/export/import API has been established. This record explicitly permits the research outcome **unsupported**; if the API audit or physical prototype fails, conditional implementation issues stop and product scope remains player travel with ships fixed to their authoritative shard.

## Proposed distributed identity

After a migration plan and a conflict-free allocation service have been proved, a cluster-global `ShipKey` is minted once and mapped to a current `ShardId`, world generation, local VS ID, ownership epoch and canonical snapshot pointer. The epoch is authority metadata, never part of identity. A mapping migration must detect collision, orphan, duplicate VS ID, corrupt file and unknown schema. Any ambiguity quarantines the ship and returns `RECOVERY_REQUIRED`; it must not create a replacement key or activate two copies. ADR-0008's local behavior remains as historical fact until a reviewed implementation explicitly supersedes it for clustered worlds.

## Proposed canonical snapshot contract

Use a versioned, length-bounded and SHA-256-checked manifest plus chunks. The manifest carries global/local IDs and mapping generation, source/target shard and epoch, world generation, mod/VS/content/schema versions, chunk lengths and hashes, creation time and transfer ID. It preserves physical block states, supported block entities and inventories, persistent component state, damage, power/heat/atmosphere/cargo and motion/crew pose to the extent the supported VS API can reconstruct them. The schema marks every field **canonical**, **recomputed**, **excluded**, or **transfer-blocking**; no category may be inferred from a successful empty-hull move.

Rebuild derived indexes, topology, transient physics objects, client presentation and chunk tickets at the destination. Revoke station sessions. The first version does not continue kept courses/autopilot or retain transient Helm power/throttle across import, following current restart behavior. In-flight projectiles and active tow/dock/hangar relationships block transfer until explicitly settled; they are not silently dropped or copied. Passengers require a coordinated committed player transfer. Unknown newer schema, invalid checksum, unsupported block entity, capacity refusal or missing physics fidelity leaves the destination inert and the source authoritative.

## Proposed distributed transaction, only after research passes

`REQUESTED -> SOURCE_FROZEN -> SNAPSHOT_DURABLE -> DESTINATION_RESERVED -> DESTINATION_READY -> COMMITTED -> SOURCE_RETIRED -> FINALIZED`. Before `COMMITTED`, only the source may simulate and write; the destination has a staged inert candidate. The control plane commits a compare-and-swap of global ship ownership, epoch and digest only after the destination validates the exact snapshot. After commit only the destination may activate, and the source is fenced to retirement. Recovery uses journal stage, epoch, world generation and digest. A source crash before a durable snapshot recovers from its sealed authoritative world or fails closed. A destination crash before commit discards/rebuilds staging. A source crash after commit must not resurrect the old world. Storage loss outside the measured backup RPO is an incident, not a zero-loss guarantee.

## Alternatives considered

- **Use the current VS runtime ID as cluster identity:** rejected because it is local to a world/process and ADR-0008 does not guarantee global uniqueness.
- **Treat an in-process teleport as cross-process import evidence:** rejected because it does not reconstruct a body from durable bytes in another JVM.
- **Copy a world directory between live writers:** rejected because it violates single-writer world generation and fencing.
- **Remint a key after corruption:** rejected for clustered ownership because it can duplicate a real ship.

## Acceptance evidence required

The audit must cite supported public APIs or explicitly document their absence at exact pinned versions. A throwaway two-JVM prototype must round-trip block states, entities, inventories, identity, transforms, velocity, passengers and restart on at least a small hull without internal API dependence. The canonical-field matrix and corruption/version refusal fixtures must be reviewed before any production transfer code. Only then may conditional #353/#354 claim a distributed journal, fault-injection coverage and measured capital-hull snapshot bytes, freeze time, import time and recovery. No implementation issue is approved by this Proposed record alone.
