# ADR-0048: Shield emitter block placement — position-derived region association, not orientation

> **Amended by Amendment 1 below (2026-11-04):** an emitter a player places now helps the face of the hull it is
> on, read from the ship's blocks around it, whichever way it is turned; an emitter no player placed (a generated
> hull's, an older world's) keeps the position rule of D2 and D4.
>
> **Amended by [ADR-0062](0062-ship-handedness-port-is-plus-x.md) (2026-09-27):** ship-local `+X` is
> port and `-X` starboard, the right-handed reading of a bow at `+Z`. Where this record names a
> side, face or flank, it uses the earlier convention that called `+X` starboard.

- **Status:** **Proposed** — the placement path Issue #131 specifies: `ShieldDiscoveryRules`
  authors a bare `voidcraft:shield/emitter` component from a placed `voidcraft:shield_emitter`
  block, and `ShieldSystem` itself — not the discovery rule — derives which of the six
  `ShieldRegion`s that component serves from its ship-local position against the ship's own field
  geometry, incrementally and only for physically-discovered emitters. Proved by classifier,
  discovery-rule, block-registration, asset and fake-adapter integration tests on every
  `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #131](https://github.com/CrazyMan28/voidcraft-prime/issues/131)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0009](0009-component-registry.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0013](0013-six-region-shield-classification.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0021](0021-shield-power-overcharge-collapse.md),
  [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md),
  [ADR-0046](0046-placed-thruster-orientation-and-discovery-refusal.md)
- **Verification harness:** `ShieldClassifierPlacementTest`, `ShieldDiscoveryRulesTest`,
  `ShieldBlockRegistrationTest`, `ClientAssetCompletenessTest` and
  `ShieldEmitterPlacementIntegrationTest`, on every `./gradlew build`

## Context

Issues #20, #21 and #22 built the six-region shield system end to end against fixture-installed
emitters: `ShieldClassifier` classifies a world-space *impact* against a versioned `ShipFrame` and
a configurable field box, `ShieldPowerSystem` recharges each region from its operational emitters
by adjacency, and `ShieldCommands.setEmitters` lets an authoritative caller name which emitters
serve which region. `ShieldEmitterTypes` registered the component type itself but, as its own
javadoc said from the start, "association lives on the shield bank, not on the component" — nobody
had yet had to answer *how* an emitter gets there in the first place other than a caller choosing.
`DevFixtureRig` is that caller: it registers one emitter per region and assigns it by looping over
`ShieldRegion.values()` in order, which works precisely because the rig author picks the region by
construction.

A player cannot pick a region that way. What they can do is place a block somewhere on their hull,
and ADR-0021 already made where matter: recharge is reserved through the ADR-0016 allocator's own
adjacency rule per region, and bounded emitter damage degrades only the region an emitter serves.
None of that was reachable, because `voidcraft:shield_emitter` was not a registered block and
nothing classified a *placement* into a region at all — only a *hit*.

**This issue's placement problem is the opposite shape of ADR-0046's.** A thruster's whole
substance was orientation: the block's facing *is* the ship-local axis, read once, by a pure
function, at discovery time. An emitter has no orientation to read — `ShieldEmitterTypes`'
descriptor carries no extension, and a `BlockSample`'s facing is irrelevant to it — and the fact
that decides its region, ship-local *position*, is not something a `ComponentDiscoveryRule` can
even see: `ComponentDiscoveryRule.discover` is a pure, side-effect-free function of one
`BlockSample`, with no access to a ship's field geometry, by design (ADR-0010: cheap, deterministic,
re-evaluated on every revalidation). So unlike a thruster's axis, an emitter's region cannot be
decided at the point of discovery at all. It has to be decided somewhere else, against live bank
state, and this ADR is about where that "somewhere else" is and what it must not disturb.

## Decision D1 — The discovery rule authors a bare component and never refuses

`ShieldDiscoveryRules.registerInto` registers `ShieldEmitterTypes.EMITTER_BLOCK` (reusing
`voidcraft:shield_emitter`, the id `ProductionMaterialCatalog` has priced as a `ship_system` since
Issue #24, exactly as ADR-0046 D5 reused `voidcraft:thruster`) against
`ShieldEmitterTypes.EMITTER`, naming `{SHIELD_STATE, POWER_TOPOLOGY}` — `SHIELD_STATE` because a
region's emitter-derived bookkeeping is exactly what a new or destroyed emitter falsifies,
`POWER_TOPOLOGY` for the same adjacency reason ADR-0046 D6 named for a thruster, and because
`PowerAllocationSystem` has queried `ShieldEmitterTypes.SHIELD_EMITTER` by capability since Issue
#21 regardless of a component's origin — a block-placed emitter is attached to a power network by
the same adjacency rule a fixture-installed one already uses, with no change to
`PowerAllocationSystem` at all.

**Unlike `ThrusterDiscoveryRules`, this rule never refuses a sample.** ADR-0046 D3's refusal exists
because a thruster without a chosen axis would push a hull on a guess. An emitter has no axis to be
missing: every sample, faced or not, authors the same operational component with no extension. The
alternative to "no refusal" would be inventing a fact to refuse on that the type does not depend on,
which is worse than an unconditional author.

## Decision D2 — Region association is `ShieldSystem`'s own act, not the discovery rule's

A `ComponentDiscoveryRule` cannot compute a region: it has no bank, no geometry, and ADR-0010
requires it stay that way. So association happens inside `ShieldSystem` itself, using a new pure
classification primitive rather than reusing `ShieldClassifier.classify` unchanged:

`ShieldClassifier.classifyLocalPoint(ShieldFieldGeometry, ModelPoint)` shares `classify`'s exact
offset/normalise/tie-order arithmetic but skips the world-to-model step entirely — a placed block's
cell is already ship-local (`BlockCell.centreInModel()`), so there is no `ShipFrame` to convert
through and no incoming or normal vector to consider, only a static position. With neither vector
present, `classify`'s own `classificationVector` already falls back to the normalised offset
regardless of occupancy, so `classifyLocalPoint` is that one behaviour, factored out rather than
re-derived, and it shares the same `ShieldRegion.DEFAULT_TIE_ORDER` an impact already resolves an
edge or corner by — `ShieldEmitterPlacementIntegrationTest#boundaryEmitterFollowsTheDocumentedTieOrder`
pins the same forward-starboard corner `ShieldClassificationGoldenTest#positiveCorner` already
does, for a placement rather than a hit, on purpose.

`ShieldSystem` learns a physical emitter appeared, moved (ownership transfer), or vanished by
implementing `ComponentListener` and reacting to `ComponentEvent`s the registry already raises —
the same mechanism `PropulsionSystem` has used since Issue #12 to keep its own actuator cache
current, not a new one invented for this issue. It never mutates a bank from inside
`onComponentEvent` itself: that callback runs synchronously during `IncrementalComponentDiscovery`'s
P2 reconciliation, before `bindActiveFrames`' own P2/P6 geometry-refit pass for the same tick, so an
event handler that wrote the bank immediately could read a field box one refit behind. Instead it
only records "this ship's emitter set may have changed" (`emittersDirty`, mirroring the existing
`needsGeometryRefit` pattern beside it), and the actual read-modify-write happens from
`ensureBank`, in the same call that already refits geometry — so association and the geometry it is
computed against are always read together, on the same pass, never one tick apart.

## Decision D3 — Only physically-discovered emitters are ever auto-associated

`ShieldSystem` only acts on a `ComponentRecord` whose `origin()` is `ComponentOrigin.PHYSICAL` —
the origin `ComponentRegistry.registerPhysical` stamps, and `registerPhysical` is called from
nowhere but `IncrementalComponentDiscovery`. An emitter registered any other way — every
`DevFixtureRig`-installed emitter, which uses `ComponentRegistry.register`'s `EXPLICIT` origin and
is assigned its region by `ShieldCommands.setEmitters` explicitly — is never touched.

This is not a simplification; it is load-bearing. `ShieldSystem.setEmitters` already refuses to
associate a key with one region when that key is found in a *different* region's list — the
exact guard that stops one delivered watt charging two regions. If auto-association reassociated a
fixture emitter by position the instant `ComponentCommands.register` committed it, `DevFixtureRig`'s
very next call — `ShieldCommands.setEmitters(SERVER, ship, revision, region, List.of(emitter))`,
assigning the *loop-index* region rather than the position-derived one — would find that key
already claimed by a different region and refuse outright, breaking `fixture install` for every
ship whose emitter does not happen to sit where its position would auto-classify it. Gating on
origin is what lets both paths coexist: a caller who explicitly names a region is trusted to mean
it, exactly as ADR-0046 D5 trusted a rule's own author for a thruster's rating, and a caller who
only placed a block gets position-derived placement instead.

## Decision D4 — Reassociation is bounded to the ship an emitter event or a geometry refit actually named

Two triggers, one shared reconciliation pass, both gated the same way `needsGeometryRefit` already
gates a geometry refit — bounded to ships something actually happened to, never a per-tick scan of
every ship or every component:

- **An emitter is registered, removed, or changes owning ship.** `onComponentEvent` marks the
  *ship* dirty; `ensureBank` then re-derives every one of that ship's live physical emitters'
  regions from `emitters.byCapability(ship, SHIELD_EMITTER)` — the same capability index
  `PowerAllocationSystem` already queries — against the bank's current geometry, and rewrites only
  the regions whose list actually changed. Bounded to how many emitters *this* ship carries, never
  to its block count.
- **The bank's fitted field geometry itself changes.** This is the `ShipFrame`/hull-extent
  interaction the issue asks to be confirmed and made correct rather than incidental. `ShipFrame`
  itself carries no version — the frame *bind* version `bindActiveFrames` advances every tick is a
  same-tick consistency check for hit resolution (ADR-0013 D4), unrelated to hull geometry. What
  actually moves is the *bank's* field box: `ShieldFieldGeometry.fittedTo` recentres and resizes it
  to the ship's block extent whenever `onStructureChanged` flags a refit, exactly as it already did
  before this issue for impact classification (Issue #109). An emitter's ship-local cell never
  moves when the hull is extended elsewhere — but which region that cell classifies into is a
  function of the box, and the box moved. So the same reconciliation pass above runs whenever a
  refit actually changes the geometry, recomputing *every* live physical emitter's region against
  the new box, not only a newly placed one's.
  `ShieldEmitterPlacementIntegrationTest#hullExtensionReassociatesToTheGeometryThatMoved` proves
  this concretely: an emitter placed on the STARBOARD face is left completely alone, and a distant
  hull extension that recentres the fitted box past it flips its association to PORT on the very
  next reconciliation — the block never moved, but what region it serves is derived, not stored, so
  it must not be allowed to go stale.

Both paths funnel through one full-but-bounded recompute per triggered ship rather than an
incremental diff of the previous and current associations, which is deliberately the simpler of the
two available designs: the alternative — reconciling only what a specific event implies changed —
would have to special-case the geometry-refit trigger anyway, since a refit can move *every*
emitter's classification at once with no per-emitter event to hang the recompute off. A
per-ship, all-of-this-ship's-emitters recompute handles both triggers with one code path, and stays
inside the ADR-0003 tier budgets because it is bounded by a ship's own emitter count, which is far
smaller than its block count and already the same bound `PowerAllocationSystem`'s own adjacency
pass accepts.

## Decision D5 — A dead emitter key is pruned from its region immediately, not on the next reload

`ShieldSystem.sanitizeEmitters` — called from `install()`, i.e. on load — already dropped a
region's stale `ComponentKey`s: one that no longer exists, or no longer declares
`SHIELD_EMITTER`. Before this issue nothing did the equivalent incrementally, because nothing
needed to: a fixture emitter is removed only by `fixture remove`, a rare, whole-rig operation, and
the region's derived power/damage behaviour already reads *through* a dead key safely
(`ShieldPowerSystem.operationalEmitters` filters by `components.get(key, ship).isAvailable()`
per tick regardless of what the region's own list says), so a stale key was harmless until the next
reload.

Breaking a placed emitter block is not rare, and this issue's own acceptance criteria ask for
`inspect shield`'s reported counts to reflect the block a player just broke, not the ship's next
reload. So `reconcileEmitterAssociations` prunes any key in a region's list that is no longer live
in the registry at all — regardless of the origin it once had, symmetrical with keeping a live
non-physical key exactly where it is — the same correctness `sanitizeEmitters` already gives a
reload, given incrementally instead of on the next one. A review of this issue's first draft caught
the gap by execution: the removal case only handled a live emitter reclassified to a *different*
region, not one that no longer existed at all, so a broken block's key silently lingered in its old
region's list until the ship reloaded — invisible to a hit or a recharge tick, since both already
read through dead keys, but wrong on `inspect shield`'s own count and on the operational-emitter
list, and fixed with the fake-adapter test that first exposed it kept as regression coverage.

## What this does not decide

- **No change to region classification, recharge, overcharge, collapse, heat, or frequency
  semantics.** ADR-0013, ADR-0021 and ADR-0022 stay as accepted; nothing here changes
  `ShieldClassifier.classify`'s own behaviour for a hit, `ShieldPowerMath`, or
  `ShieldFrequencyMath`.
- **No change to `PowerAllocationSystem`.** It has queried `SHIELD_EMITTER` by capability, with no
  origin filter, since Issue #21; a block-placed emitter is attached to a network by exactly the
  same adjacency rule a fixture-installed one already was, with no code change required.
- **No shield relay, projector, or secondary shield component type**, matching the issue's explicit
  non-goal; if a later design needs one, it is a separate issue.
- **No emissive or state-driven block appearance.** The issue is explicit that this is conditional
  — *if* the block carries one, it must derive from committed region state — and the non-goals rule
  out shield visual-effect work beyond rendering the block at all (ADR-0023 already owns impact
  presentation). `ShieldRegistrations`' block is a plain `Block`, matching `ThrusterBlock`'s own
  precedent of carrying no block-level visual state and leaving dynamic presentation, should a
  later issue want one, to a server-authoritative broadcast pipeline exactly like
  `ThrusterPlumeBroadcastHook`'s.
- **No per-emitter rating variation and no orientation**, matching the issue's explicit non-goal and
  D1 above.
- **No placeable power source.** Issue #127 remains the prerequisite ADR-0046 already named for a
  hand-built hull's watts; a block-built shield array's emitters are attached to a network by
  adjacency exactly as a fixture-installed array's are, and until #127 lands a fully hand-built hull
  has neither thrust nor shield recharge to demonstrate, for the identical reason.

## Amendment 1 (2026-11-04): a placed emitter helps the face of the hull it is on

- **Status:** **Proposed**, for the owner's review with the pull request that makes it.
- **Trigger:** the owner's playtest. On a spawned Endeavour the Dorsal face was rebuilt with standard emitters, each
  with its own capital reactor core, and read on the Captain's console: one emitter collapsed under a 1,000-energy
  `shield hit`, two left it at about 30%, about thirty left it at about 30% too, and thirteen collapsed under 2,000.
- **The owner's rule:** "if placed on top of the ship it helps the top, anywhere; placed on the front it helps the
  front; it should not matter which way it faces."
- **Verification:** `ShieldEmitterMountTest` (the rule), `ShieldEmitterPlacementIntegrationTest` (a placed deck, the
  sides, the unplaced control, a hull change around a placed emitter), `EndeavourShieldStackingTest` (the owner's
  roof, in process), and `scripts/shield-emitter-stacking-smoke.py` on a real dedicated server.

### What was wrong

Nothing in the stacking arithmetic. On a live server every emitter that *had* joined the Dorsal face counted:
light, standard and capital at 1, 2, 4, 10 and 30 each gave exactly their summed class weight times 1,000
watt-ticks, filled from their cores, and absorbed the whole 1,000 (`--layout raised`).

What failed was D2's association. An emitter's face was `ShieldClassifier.classifyLocalPoint`: its offset from the
fitted field box's centre, divided by the box's half-extents, largest component wins. That is the right test for an
*impact* on the box, but the Endeavour's box is 30 m wide, 51 m long and only 13 m tall, and her roof sits 2.5 m
above its centre, so a roof emitter normalises to `y = 0.385` and is Dorsal only while it is less than 5.8 m off her
centreline and 9.8 m from her middle. The rest of her roof belongs to her port, starboard, bow and stern faces.
Thirty standard emitters set on her roof beside her Dorsal emitter, each with a capital core, gave **Dorsal 19, Port
+5, Starboard +6** on a live dedicated server; the same build in process gives the same 19. A player sees nothing of
this: the emitters look the same, sit on the roof, and are powered, and only `inspect shield`'s per-face count says
where they went. The Captain's console reads the bank's own charge against its own capacity, so what it showed was
what the server held.

### Decision

- **The rule** (`ShieldEmitterMount.outwardFace`): every occupied cell within 4 cells of a placed emitter (a 9 x 9 x 9
  cube) pulls on it with a weight of one over its distance cubed, and the emitter helps the face whose outward axis
  points most nearly the other way. A roof has the ship beneath it, so anywhere on top is Dorsal; a bow plate has the
  ship behind it, so anywhere on the bow is Forward. Facing plays no part, and the emitter has none. The cube makes
  what the emitter sits on dominate: with a square weight an emitter on the edge of a one-block deck was pulled
  sideways and called Port. On the Endeavour's blueprint an emitter set on top of 776 of her 825 roof columns is
  Dorsal (the rest are her bow tip, Forward, and the outer slopes of her sides), and the owner's thirty, each with a
  core on top, are all Dorsal. A cube where the pulls cancel, or with nothing in it, says nothing, and the position
  rule decides.
- **Only for an emitter a player placed.** No single rule kept every stock hull's emitters where their builders put
  them: this one moves the Endeavour's Port and Starboard emitters, the Strake's Forward one and the Halcyon's Fore and
  Aft ones (measured, and no blend of the two rules kept all of them). So `voidcraft:shield_emitter`, `_light` and
  `_capital` carry a boolean `placed` (`ShieldEmitterBlock`), which a player's placement sets and which defaults to
  `false`. Every generated hull's emitter and every emitter of a world saved before this loads unplaced and keeps D2's
  position rule exactly: no existing ship's faces change. An emitter a player placed before this change is unplaced
  too, and joins the new rule when it is broken and placed again.
- `ShieldSystem.reconcileEmitterAssociations` reads each physical emitter's section (ADR-0144's section read, which
  carries block properties; a port without section reads keeps the position rule) for `placed`, and for a placed one
  the sections its cube touches. The answer is remembered per emitter cell; a structure change within 4 cells of a
  remembered emitter forgets it and reconciles the ship, because a core set on top of an emitter or the deck cut from
  under it changes its face and raises no component event for it. The cost stays bounded by the ship's own emitter
  count (D4), at most eight section reads an emitter, once.
- A ship copy carries `placed` as configuration (`CopiedBlockState`, ADR-0144 D4). This is the domain reading one
  named property, which ADR-0144 D1 said the domain would not do; the name is `ShieldEmitterMount.PLACED_PROPERTY`,
  owned by the shield model, and nothing else branches on a property.
- The component, its discovery rule and every shield quantity are unchanged. This is not a balance change: a face
  holds, recharges and absorbs exactly what its emitters' classes add up to; what changed is which face a placed
  emitter adds to.

### What it does not decide

- No change to an impact's classification. Which face a *hit* lands on is still `ShieldClassifier.classify` against
  the same box, so `/voidcraftdev shield hit` at a point inside the box with no incoming direction (a point on her
  roof) is classified by the same position rule and can land on a side face; its reply names the region.
- A damage rollback restores a block's type and facing with its other properties at their defaults (ADR-0144), so an
  emitter restored that way is unplaced until it is placed again.
- The placement path itself (`getStateForPlacement`) is exercised by a client; the dedicated-server run sets the same
  state with `/setblock ...[placed=true]`.
