# Issue #15 review disposition

One independent reviewer in a separate agent context, adversarial brief,
**same model family as the implementer (Claude Fable 5)**. The issue is
labelled `review:cross-model`; per the working agreement, cross-model review
is not required unless the repository owner asks for it, and this review is
not relabelled as one. If the owner wants a cross-model pass, it has not
happened yet and should be requested explicitly.

| Review | Brief | Agent |
|---|---|---|
| A | Lifecycle seams, epoch handling, authority/rate limiting, persistence reconciliation, disclosure, bounded work, honest evidence | Claude Fable 5 (independent context) |

The review found nine findings, four proven by executed probes. Every finding
was fixed and re-verified by execution:
`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'
:voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.power.*'
:voidcraft-persistence:test --tests 'dev.voidcraft.persistence.power.*'
:voidcraft-adapter-fake:test --tests '*PowerNetworkIntegrationTest'`,
then the full gate set (`./gradlew build checkFormat
checkArchitectureSources checkArchitectureBytecode verifySelectedPins
checkLifecycleEvidence checkForceEvidence`, both smoke scripts).

## Dispositions

| ID | Severity | Finding | Disposition |
|---|---|---|---|
| 1 | MAJOR | Phantom persisted nodes bridge networks after registry/power divergence | **Fixed.** `pruneOrphanNodes` runs at every admission after the registry sweep and removes graph nodes without a live power-type record. `staleGraphNodeWithoutComponentIsPrunedOnAdoption` pins the reviewer's probe scenario; the round-trip tests now restore registry records before admission, mirroring bootstrap order. |
| 2 | MAJOR | Admission slots leaked to unloaded ships; refused ships never retried | **Fixed.** SUSPENDED and MISSING now release the scheduler slot and engine state; the final graph is staged so P10 still persists it and reload adopts it with edge ids intact. A refused admission is retried on the ship's next power component event. `suspensionReleasesAdmissionSlot` pins refusal at capacity, release, staged persistence, and event-driven retry. |
| 3 | MAJOR | Cooperative mid-loop cancel had no test | **Fixed.** `PowerTopologyJob` gained a package-private engine-supplier seam; `cancelDuringRebuildPreventsPublication` parks the worker inside `pump`, cancels mid-rebuild, and asserts the loop exits `CANCELLED` without pumping again. The pre-run latch test remains under an honest name. |
| 4 | MAJOR | Bottleneck counted edges into damaged nodes | **Fixed.** `bottlenecksOf` now requires both endpoints to be conducting members of the same published network, matching ADR-0012 D1 conduction. |
| 5 | MAJOR | Rate limit counted only successful commands | **Fixed.** The budget is consumed by every command admitted past the authority gate; the sequence still advances only on success. `failingCommandsConsumeBudget` pins it. |
| 6 | MINOR | Production journal not wired | **Fixed** for the journal: bootstrap now passes the discovery service's `BoundedCausalJournal` into `PowerNetworkSystem`, so switch commands and admission overload journal in production. `PowerCommands` remains uncomposed because no command ingress exists before Issues #18/#49; composing it against nothing would be a placeholder. |
| 7 | MINOR | Javadoc claimed per-ship corrupt-file degradation | **Fixed as documentation.** The load is honestly documented as all-or-nothing, matching the shield and component store precedent; per-file salvage would silently accept a store that failed its checksum discipline. |
| 8 | MINOR | Newer inner schema misreported as corruption | **Fixed.** `PowerCodec` peeks the inner `VCPW` version and refuses a newer one as `UnsupportedPowerSchemaException`; pinned in `newerSchemaVersionIsRefused`. |
| 9 | MINOR | Unbounded edge-list copy before the cap | **Fixed.** `PowerGraph.edges(int limit)` copies at most the cap; the inspector uses it. |
