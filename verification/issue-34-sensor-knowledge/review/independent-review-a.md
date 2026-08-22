# Independent review A — adversarial disclosure

**Brief.** Find a way for a client, or a player at a station, to learn something
the design says they must not. Style, naming, and general code quality were
explicitly out of scope and given to reviewer B, so the two briefs would not
converge on the same easy findings.

**Context.** Separate agent context, same model family. Reviewed
`claude/issue-34-s0pspp` at `44f738f`. Per `AGENTS.md`, cross-model review is not
required unless the repository owner asks for it, including on an issue labelled
`review:cross-model`; this was a same-family review with a deliberately narrowed
brief and it is not relabelled as anything else.

## Findings and disposition

| # | Severity | Finding | Disposition |
|---|---|---|---|
| 1 | leak | `KnowledgePersister.restore` checks observer and ship but not role, and `KnowledgeSnapshot` has no role to check. Demonstrated end to end: a Tactical observer who received a crew share, disconnected, and reconnected at a Science seat received `SHIELD_FREQUENCY_EXACT` and `CREW_COUNT` on the wire, at `observedTier = DEEP`. | **Fixed.** The snapshot now records the granted domains and the alliance, the codec persists them, and a reconnect into a different seat restores nothing — the same outcome `reseat` produces. `KnowledgePersistenceTest.restoreIntoAnotherSeatKeepsNothing` and `allianceChangeKeepsNothing`. |
| 2 | leak (store) | Crew and alliance sharing copied the sharer's believed values without re-filtering by the receiver's grants. The wire stayed clean because the projector re-checks, but ADR-0030 D3 claims the *store* holds nothing unearned, and finding 1 was the consumer that turned it into a wire leak. | **Fixed.** `KnowledgeLedger.shared` filters by the receiver's grants. `KnowledgeLedgerTest.sharingDoesNotWidenDisclosure` and `KnowledgeLeakTest.sharingDoesNotStockpileOtherRolesIntelligence`. |
| 3 | leak | `SpoofEffect.falseEstimate` was inert on the wire. `ESTIMATED_POSITION` was reduced from `ShipTruth`, so a decoy hid nothing and the true position shipped at 1 cm resolution. | **Fixed.** `TruthReduction` now reduces the kinematic fields from the observer's `ContactEstimate`, and the overlay rebuilds them from the decoy. A tier cap now coarsens the plot instead of erasing it, which decay cannot do because decay has no estimate left to re-derive from. `SpoofOverlayTest.decoyMovesWhatIsDisclosed`, `decoyRespectsPrecision`. |
| 4 | weakened claim | ADR-0030 D10 said the client modules cannot reach `voidcraft-domain` by classpath. They are source sets of the root Loom project and the whole bundle is on their compile classpath; the boundary there is held by the architecture gates. | **Fixed in the record.** D10 now scopes the classpath fact to the serialiser's own module and says plainly that the six platform modules are held by automated review rather than by the compiler. |
| 5 | weakened claim | Nothing bound a disclosed value's *scale* to its precision, so D4's decay guarantee held by coincidence of how `TruthReduction` picked bucket counts. A sixteen-band bearing would have passed under a four-band field. | **Fixed.** `FieldDisclosure` declares the coarse scale, banded scale, and vector quantum; `DisclosureMatrix.requireCompatible` enforces them. `DisclosureMatrixTest.scaleIsBoundToPrecision`, `scalesAreRequired`. |
| 6 | weakened claim | Sharing bypassed the deep-contact cap: a Patrol-tier receiver reached 15 deep contacts against a cap of 3, roughly a 3× overrun of the ADR-0003 share, triggerable by other players. | **Fixed.** The shared tier goes through the same cap an acquisition does. `KnowledgeLedgerTest.sharingRespectsTheDeepCap`. |
| 7 | trap | `KnowledgeLedger.register` used `computeIfAbsent`, so re-registering an observer in a different seat silently kept the old grants. | **Fixed.** A differing context is refused. `KnowledgeLedgerTest.registerRefusesASeatChange`. |
| 8 | inference / bug | Shared contacts carried the sharer's `BEARING` and `RANGE_BAND` to observers on other hulls — wrong data as well as a mild disclosure. | **Fixed.** Observer-relative fields are dropped when the receiver is on another hull. `KnowledgeLedgerTest.sharingDropsObserverRelativeFields`. |
| 9 | bug | `restore` discarded the saved version, so a reconnected client got `STALE_VERSION` and no deltas until the counter climbed back. | **Fixed.** Also independently found by reviewer B; see B1. |
| 10 | hardening | The save path applied no entry-cap validation, so a hand-edited save restored fine and then threw on every projection. | **Fixed.** `ContactRecord`'s constructor now enforces `maximumEntries`. `KnowledgeLedgerTest.recordInvariantsAreEnforced`. |
| 11 | claim | `SensorQueryGate` read authoritative state before the rate check, so D14's "nothing was looked up" was not literally true. | **Fixed.** The rate window is checked first; D14 now also says where the payload-shape stage actually happens. |

## What the reviewer checked and found clean

`ContactProjection`'s constructor is unskippable on every path traced
(projector, delta, query gate, codec decode). The projector's tier-and-precision
filter is correct. Query refusals are indistinguishable where it matters: a
borrowed token and an invented one produce the same answer, because
`KnowledgeLedger.resolve` scopes every lookup by the session-resolved observer.
`ContactToken` is per-observer, never derived from `ShipKey`, and resolves only
against its minter. The target's `ShipKey` appears in no payload. The `spoofed`
flag has no wire representation and `Provenance` has no spoof constant. Share
loops terminate because only first-hand knowledge is shared onward. Both codecs
bound every count before allocating and range-check every ordinal. All 27 matrix
rows were enumerated by hand: none discloses at `NONE`, none narrows as the tier
deepens, and the four internal-coordinate rows are absent below `DEEP`.
