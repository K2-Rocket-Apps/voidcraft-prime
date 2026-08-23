# Issue #28 — independent review and dispositions

Three reviewers ran against commit `885cef7` in separate contexts, each with a deliberately
different brief, as `AGENTS.md` requires. They were **same-model-family** reviews (Claude Opus 5),
not cross-model. Issue #28 carries the `review:cross-model` label and its definition of done says
"cross-model review is completed when labeled" — `AGENTS.md` overrides that ("Cross-model review is
not required unless the repository owner asks for it", including on an issue labelled
`review:cross-model`), and this line exists because that same paragraph requires saying so rather
than relabelling a same-family review to close a checklist item. No cross-model review happened.

The briefs were:

| Reviewer | Brief |
|---|---|
| A | Semantic correctness of the derived graph only — wrong membership, volumes, boundaries, phantom or missing connections |
| B | Lifecycle, epochs, asynchrony, tick ordering, and durability only |
| C | Issue contract and repository rules — silently reduced criteria, unearned claims, prose that does not match code, prohibited shortcuts |

Between them they reproduced eighteen defects — five blocking, thirteen should-fix — plus the nits
listed at the end. **Six silently lose state that cannot be reconstructed** (1, 2, 3, 10, 17, 18),
and 13 makes a seventh conditional on a full disk. Every finding below was fixed and **re-verified
by execution**. Fourteen are pinned by a named test; the four that are not say so in their own rows
— a prose claim (16), a bookkeeping reorder reachable only through a mid-write refusal (17), and
two orderings, in the bootstrap shutdown and the damage commit, that **no test drives at all**
(13, 14). Those last two are recorded as gaps in ADR-0033's "What is still not proven" rather than
described as covered.

## Blockers

| # | Finding | Reviewer | Disposition |
|---|---|---|---|
| 1 | P4's breach review judged dormancy against a mirror that had not finished reading the world, so a cold start dissolved every staged breach and P10 then wrote the empty result — which `FileAtmosphereStore` turns into a **delete**. A load destroyed the only non-reconstructible atmosphere state on disk. | A, B | Fixed: the review waits for the mirror to catch up with the world. `breachSurvivesAMultiPassLoad` settles at a 4-cell budget. |
| 2 | A breach blown while the mirror was still building was never minted: an unread cell answers `AIR`, and the gate read that as "already conducting". | A, B | Fixed: the gate only trusts the mirror when it is current; unread cells stage and the dormancy review cleans up what turns out to open nothing. `damageDuringTheInitialBuildStillBreaches`. |
| 3 | Door positions were learned from component events alone, and `ComponentPersister` restores a ship through `restoreShip`, which indexes **without publishing** (ADR-0009 D8 makes drop/restore silent on purpose). Every persisted-open door came back closed for ever. | A | Fixed: doors are read back through the `DOOR_CONTROLLABLE` capability query `AtmosphereTypes` already declared for exactly this. `doorsAreReadBackFromTheRegistry`. |
| 4 | Coalescing unioned dirty regions into a bounding box, so two edits at opposite corners re-read everything between them — 1,331 samples on a 2,197-cell ship, and a damage burst costing 10× the extent. The README claimed "a localized edit costs its own cell rather than its ship". | C | Fixed in code rather than prose: distinct regions stay distinct to a capacity, and a damage plan schedules the exact cells it names. `distinctRegionsStayDistinct`, `damageBurstsCostTheirCells`. |
| 5 | Acceptance criterion 7 was claimed on a 27-room fixture below every tier, with the gap attributed solely to the unregistered `ref-server` — which blocks absolute wall-clock claims, not sample counts. | C | Fixed: the benchmark now runs Issue #27's own per-ship tier fixtures (patrol 30, capital 300, mega 1,200 compartments) plus a catastrophic breach at capital scale, and reports sample counts per tier. `tierFixturesAreBoundedAndLocal`, `catastrophicBreachAtCapitalScale`. |

## Should-fix

| # | Finding | Reviewer | Disposition |
|---|---|---|---|
| 6 | Destroying a **closed door** minted no breach — the gate compared against `SOLID` while ADR-0033 D3's rule is "a cell the mirror believed sealed". Shooting an airlock door instantly vacuumed the room with no aperture, the behaviour ADR-0032 explicitly rejected. | A | Fixed: `CellSubstance.sealsGas()`. `aDestroyedClosedDoorMintsABreach`. |
| 7 | `ComponentEvent.OwnershipTransferred` was unhandled, so a door that changed ships left the losing ship holding an aperture no component backed. | A | Fixed: both halves are handled, by ship. `ownershipTransferMovesTheDoor`. |
| 8 | A whole-ship rebuild was bounded by the *current* extent, and an extent shrinks; the lifecycle fence clears the queued edits that shrank it. Cells outside the new bound survived as phantom walls reporting a room sealed that was open to space. | A | Fixed: the rebuild also walks the mirror's own stored box, bounded by memory the ship already occupies. `collapseKeepsQueuedCellsOutsideTheNewExtent`. |
| 9 | `register()` on a tracked ship at a newer epoch never rebound the scheduler, so every write was refused `EPOCH_MISMATCH` and the rebuild "completed" having written nothing. | A, B | Fixed. `reAdmissionRebindsTheScheduler`. |
| 10 | `migrate` moved committed breaches but stranded staged ones, losing them from both ships and leaking them on the source for ever. | B | Fixed: staged cells, the review set, and doors all move. `migrationMovesStagedBreaches`. |
| 11 | A scheduler capacity refusal was silent and never retried, and non-`ACTIVE` ships held their slot indefinitely while still publishing a clean, solvable view. | B | Fixed: leaving `ACTIVE` releases the slot and the view, durable breaches move back to staging, and `ACTIVE` retries admission. `unloadReleasesTheSlot`. |
| 12 | A retired ship's durable file lingered for ever; `AtmospherePersister.forget` was dead code. | B | Fixed: retirements are remembered and the persister deletes them, the shape `ShieldPersister` already uses. `retirementIsRemembered`, `retiredShipsLoseTheirFile`. |
| 13 | Shutdown flushed breaches last inside the `try`, behind four stores that throw on a full disk — weaker protection for the one non-reconstructible thing than for everything reconstructible above it. | B | Fixed: moved into the `finally`, beside damage. **No test covers it**: `stopRuntime` is private and registered on `SERVER_STOPPING`, and every test mention of `VoidcraftBootstrap` is in a javadoc comment. Recorded as a gap, not as covered. |
| 14 | A throwing `DamageCommitObserver` escaped after `state.committed`, skipping the secondary damage and the commit trace and leaving a committed plan queued to be re-run. | B | Fixed: observers run after the plan's own ledger, failures are collected and rethrown once, and the queue drains in a `finally`. **No test covers it**: no test registers a `DamageCommitObserver`, so the damage suites run this dispatch as an empty loop, and the atmosphere tests call `onDamageCommitted` directly rather than through `DamageEngine`. Recorded as a gap, not as covered. |
| 15 | The coverage table claimed split **and** merge; only split had a test. | C | Fixed: `migrationMergesIntoAPopulatedShip` lands regions on a ship whose mirror is already non-empty and combines two breach sets. |
| 16 | "A door cycle reads no blocks at all" was contradicted by its own `sampled=1` assertion. | C | Fixed: the claim now says one cell, which is what is measured. Prose only — the measurement it misdescribed was already asserted. |
| 17 | Breach identity, the persistence dirty flag, and the metrics were recorded before the write that could be refused. | A | Fixed: bookkeeping follows the mirror rather than leading it. No dedicated regression test: a refusal that would expose it needs an epoch mismatch mid-write, which `reAdmissionRebindsTheScheduler` reaches from the other side. |
| 18 | `installBreaches` was a silent no-op once the rebuild had swept past the cells, and leaked them. | B | Fixed: it schedules what it stages, so it no longer depends on the caller's position in the tick. `lateStagedBreachesAreScheduled`. |

## Nits, fixed

- The codec would write a file larger than it would read back; `encode` now refuses first.
- `reviewBreaches` walked every tracked ship each P4; it now walks only ships with review work.
- `advanceRegion` trusted `samples.size() == batch`; a short answer now defers rather than skipping cells.
- An over-sized visualization was refused as `RATE_LIMITED`, indistinguishable from an actual rate refusal; `InspectionRefusal.REQUEST_TOO_LARGE` now names it.
- Three weak assertions removed or tightened: a redundant `assertNotEquals`, a getter identity check, and a driver test whose `@DisplayName` claimed a breach it never blew.
- ADR-0033 counted seven `voidcraft:` block ids; there are six.
- `AGENTS.md` implied the dev command routes through `PermissionedCompartmentInspector`; it does not, and the sentence now says what actually gates it.
- The README claimed the oracle gate follows every fixture; it follows fourteen of sixteen.

## Findings dismissed, with reasons

- **"Vanilla doors seal" and "a viewport seals like plating"** were checked as possible defects and are deliberate, documented choices (ADR-0033 D1), not bugs.
- **`scheduler.register` failing inside `rebuildForNewIncarnation`** is unreachable, because the preceding `unregister` always frees that ship's own slot. Kept rather than deleted, and it now keeps the ship tracked and unresident instead of dropping it with its durable breaches — the scheduler's bound could move underneath it in future.
- **A permanently non-resident loose cell** defers for ever with no escalation. Not fixed: the ship stays dirty, and a dirty view is by contract not solvable, so the failure is already the safe one. Recorded in ADR-0033's "What is still not proven".

## What review changed about the tests, not just the code

The most consequential outcome is not any single fix. It is that the suite could not have caught
eleven of these: the correctness gate floods the same mirror the engine used, so a mirror holding a
phantom wall and an engine faithfully agreeing with it passed together, and every fixture settled
at a budget larger than its extent, so the window where the mirror is behind the world never
opened. The remediation adds `assertMirrorMatchesWorld` — classify the world afresh, compare cell
by cell — and fixtures that settle at budgets of 1 and 4 cells against extents of hundreds.
