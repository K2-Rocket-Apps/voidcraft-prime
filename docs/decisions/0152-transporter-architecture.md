# ADR-0152: Transporter architecture: components, operation state machine, tick phases, typed targets, timing

- **Status:** **Accepted**, 2026-11-05. The repository owner approved the transporter master plan and its
  implementation ("implement all") in the Claude Code session that built this record; every open decision takes the
  plan's recommended default (section 26 of the plan). Tracked by [epic #569](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/569).
- **Numbers:** every number in this record is **PROPOSED** and tuned in playtest and phase T14, except where a value
  is stated as fixed.
- **Plan:** [`docs/superpowers/plans/2026-11-05-transporter-system-master-plan.md`](../superpowers/plans/2026-11-05-transporter-system-master-plan.md)
  (PR #568), sections 4, 5 and 8. This record is phase T0 ([#570](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/570)).
- **Placeholder in the plan:** ADR-T1. Numbers 0152–0157 were taken because the Nullstar plan names `0151` for itself.

## Context

Voidcraft has no transporter. The turbolift (ADR-0075) already relocates a player through a ship's live `ShipFrame`,
but synchronously inside a menu click and only within one ship. A transporter crosses ships, may cross dimensions,
has PvP consequences, and needs power, heat, damage, sensors and shields to matter.

## Decision

1. **Real components.** Core (`voidcraft:transporter/core`, LIGHT/STANDARD/CAPITAL), pad, emitter, pattern buffer,
   Transporter Operations console (role `voidcraft:transporter`, new `CommandDomain.TRANSPORTER`, appended),
   projector table; later the beacon, communicator, inhibitor, scrambler and brig receiver. Each is discovered from
   its block, powered by the real allocator, heated, damageable, and registered only in the phase that makes it
   work. Pads and emitters are *bound optics* of the nearest core within its binding radius; the core, buffer,
   projector and inhibitor are conduit-fed loads; consoles are not loads.
2. **One operation, one state machine.** An installation is `OFFLINE` (core destroyed or unserved) or `IDLE`; an
   operation runs `TARGETING → LOCKING ⇄ LOCKED → ENERGIZING → DEMATERIALIZING → COMMIT → MATERIALIZING → COOLDOWN →
   COMPLETED`, falling back from `LOCKED` to `LOCKING` when the lock degrades, with `CANCELLED` possible only before
   `COMMIT`. A pre-commit cancel never moves anyone. An operation found unsettled after a restart is settled by
   recovery (ADR-0153), never resumed.
3. **Tick phases.** P3 admits `transporter.*` station commands through `StationGateway` and reserves power; P6
   advances charge, heat, lock and the stage clock; P7 (`TransportResolver`) re-validates everything against the
   tick's frozen state and emits an immutable `RelocationPlan`; P8 (`TransportCommitter`) relocates each passenger at
   most once; P9 replicates; P10 hands journal records to the writer.
4. **Typed targets, never client coordinates.** `PadTarget`, `LandingMarkerTarget`, `BeaconTarget`,
   `CommunicatorTarget`, `WorldSiteTarget`, `SpaceDeploymentTarget`, later `SurfaceTarget`; each subtype is added by
   the phase that consumes it. A hull destination is a ship-local `ShipAnchor`, resolved through the destination
   ship's `ShipFrame` at the commit tick.
5. **Timing.** `STANDARD`: 60 ticks from the accepted energize, commit at tick 32 (1.6 s); stage boundaries 0–5
   precharge, 6–15 energy field, 16–31 dematerialize, 32 commit, 33–49 materialize, 50–59 complete. The capacitor
   pre-charges while `LOCKED`, so the timing never stretches. `EMERGENCY` (T9): same ticks, premium power.
   `INVOLUNTARY` (T12): commit at warning + 64 ticks by default, with a code-enforced floor of 48 ticks.
6. **Passengers.** A voluntary operation moves only the operator (self-energize), players who confirmed, own crew
   with standing consent, or a paired communicator holder under its consent rules; anyone else is excluded. During
   ticks 0–39 a passenger may not attack, use items or open containers; damage applies normally throughout; moving
   more than 0.5 m before the commit aborts for that passenger; control returns at tick 40.
7. **Affiliation.** "Friendly" and "crew" are one function, `TransportAffiliation`: in a LIVE match, the ship's match
   side; otherwise, when a server damage claim names the ship, its owner and allies (another ship is friendly when its
   own claim owner is this ship's owner or ally); for a ship no claim names, everyone under
   `-Dvoidcraft.damage.unclaimed=open` (the default), and under `protected` nobody, with only server operators allowed
   to transport to or from her. Persistent ownership (issue #382) replaces the claim rows through an ADR when it lands.
8. **Module placement.** Pure records and math in `voidcraft-model`; systems, discovery, handlers, the journal port
   and the occupancy port in `voidcraft-domain`; tick driver, resolver, committer, recovery and adapter ports in
   `voidcraft-application`; the file journal in `voidcraft-persistence`; blocks, the actor relocation and channels in
   `voidcraft-adapter-fabric`; client presentation in the client modules; wiring and fit-outs in bootstrap. The
   gravity hand-off goes through a `TransportArrivals` callback that bootstrap installs (`CrewGravityHook` is in
   bootstrap).

9. **Other decisions recorded here.** D-09: emergency consent is ON by default for a ship's own crew. D-17: the power
   and heat values of plan section 13, with no coupling to reactor coolant in v1. D-19: new block textures are 32 × 32.
   D-21: beacons may stand off-ship; installations are ships-only in v1. D-23: no cross-dimension transport before
   planetary transport (T17).

## Contracts (version 1)

- **Records** (`dev.voidcraft.model.transporter`): `TransportOperationId(UUID, serverEpoch)`,
  `TransportOperationKind`, `TransportTarget` and its subtypes, `TransportAnchor.Ship(ship, ModelPoint feet)` and
  `TransportAnchor.World(dimension, WorldPoint feet)`, `LandingSlot(anchor, yaw)`, `TransportFault(code, region,
  detail)`, `ActorMove(actor, from, to, resolvedFeet, arrivalVelocity, destinationDimension, yaw)`,
  `RelocationPlan(operation, moves, commitTick)` with at most one move per passenger.
- **Faults:** `TransportFaultCode`, append-only; T1 holds the values T3 and T4 produce, and each later phase appends
  its own (plan section 4.6 lists the full set). Each value has a lang key `voidcraft.transporter.fault.<name>`.
- **Channels** (each wire-versioned by its first byte, bounded, validated on receipt; client-to-server payloads carry
  server-issued tokens only): `voidcraft:transporter_request` (C→S, console requests and a nonce),
  `voidcraft:transporter_view` (S→C, change-only, at most 4 Hz and 8 KiB per message per session),
  `voidcraft:transporter_cycle` (S→C, stage events to entitled observers), `voidcraft:hull_appearance` (S→C, T7),
  `voidcraft:transporter_alert` (S→C, T11), `voidcraft:transport_communicator` (C→S, T9). Each channel is added by the
  phase that uses it; payloads are in plan section 4.7.
- **Rate limits:** 10 transporter requests a second per player; one operation created per installation per 10 ticks;
  4 communicator requests per 5 s per player; over the limit the request is refused `RATE_LIMITED`, logged once per
  window.

## Consequences

The turbolift is unchanged. Every later transporter phase extends this record by amendment. Faults are an
append-only `TransportFaultCode` enum with a lang key and a Lumen explanation each.

## Alternatives rejected

Relocating in the console's click handler like the turbolift (no P7 re-validation, no journal); trusting a client
landing point; a ship-wide "shields down" check instead of crossed regions; a separate AI-only transport path.

## Amendment 1 (2026-11-05, phase T1, [#571](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/571))

Made while building the pure model, after its two reviews:

- **Ticks 50–59 are the stage `COMPLETING`**, as the plan's tick table names them, followed by `COMPLETED`.
  **Cooldown is not an operation stage but the installation's own timer**: it starts when an operation reaches
  `COMPLETED`, or when one is cancelled after its sequence had begun (from `ENERGIZING` or `DEMATERIALIZING`, when the
  capacitor's energy is already spent), so an aborted beam still cools the machine. A cancel before ENERGIZE starts no
  cooldown. This replaces the plan diagram's `CANCELLED --> COOLDOWN` edge.
- **The guards** that decide when a legal transition is taken are one pure function, `TransportSequence.next`: a lock
  is held at STABLE (or UNSTABLE for an emergency recall), ENERGIZE is offered with a full capacitor, the sequence moves
  at the canonical ticks, and an operation without a journal acknowledgement by tick 28 aborts
  (`JOURNAL_NOT_DURABLE`).
- **Two fault codes are added** to the plan's list: `COOLING_DOWN` (a new operation while the installation is still
  cooling) and `RELOCATION_FAILED` (the adapter could not move a passenger; plan section 19.2).
- **The heat trip latches** as the tractor's does: tripped at 85% of capacity, it stays tripped until under 60%.
- **Deferred to T11:** `InhibitorVolume`, listed in the plan's T1, has no consumer before T11's `InhibitorField`, so it
  is built there (AGENTS.md: no contract without a near-term consumer).


## Amendment 2 (2026-11-05, phase T2, [#572](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/572))

What T2 builds, and where the plan's T2 list moved, so nothing on it is silently dropped:

- **Built.** The core (LIGHT, STANDARD, CAPITAL), pad, emitter and pattern buffer (STANDARD, CAPITAL) as blocks with
  items, discovery rules (a core or buffer needs a horizontal facing, an emitter must face down, a pad has none),
  material rows, and `TransporterSystem`: P3 binding (nearest core within its binding radius, ties to the lower key,
  rebound only when the exact list of transporter components changes) and idle reservations, P6 served state (OFFLINE
  or IDLE) and cooling with the latched trip. A core and a buffer are allocator loads like any other (`isLoad`,
  NORMAL priority); a pad and an emitter draw nothing of their own. `/voidcraftdev inspect transporter <ship>` prints
  every installation.
- **How the machinery looks in T2.** Each block carries a `condition` block state (`offline`, `active`, `damaged`)
  the server writes from the committed installation state (`TransporterConditionProjection`, at most 16 writes and 8
  reconcile reads a ship a tick, as a projected-state mutation). The models and textures are generated from a box
  design (`scripts/transporter_design.py`, `scripts/render-transporter-blocks.py`, checked by
  `checkTransporterBlocks`). The animated looks the plan lists (the core's turning coil, the pad's petal chase, the
  emitter's vanes, the buffer's rising motes, CHARGING and OPERATING) need the stage clock, so their block-entity
  renderers move to **T5** with the rest of the cinematic presentation.
- **Moved to T3:** the Transporter Operations Console (its menu has nothing to show until operations exist, and a
  console registered without one opens the Helm's), the STANDBY switch with it, the Engineering page's transporter
  readout (it needs the replicated installation view the console introduces), and the integrity multipliers on lock
  quality and cooldown (they act only on operations).
- **Moved to T6:** the projector table, with the hologram it draws.
- **Moved to T8:** the compartment rule of binding (a core binds only parts in its own or an adjoining compartment),
  with the Cutaway work that first reads compartments.
- **Not built:** `InvalidationTopic.TRANSPORTER_INSTALLATION`, because binding reads the capability index each P3 and
  compares the exact part list, so no topic is needed for it to be current; and `PermissionedTransporterInspector`,
  because the only reader is the developer suite, already behind its flag and permission level 4. Each is added when
  a consumer needs it.

## Amendment 3 (2026-11-05, phase T3, [#573](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/573))

What T3 builds, and what it changes from the plan:

- **Built.** `TransportOperations`: one operation an installation, run on the server tick: P3 commands (choose pads,
  lock, energize, energize self, abort, standby) and demand by state, P6 the stage machine (`TransportSequence`), the
  capacitor filled by what P5 served, and the passenger checked against the source pad every tick, P7 the
  re-validation and `RelocationPlan`, P8 the move with its commit marker set before the adapter is called. The
  `Intent` is appended when the operation is energized; it commits only once the journal says it is durable
  (ADR-0153). `FileTransportJournal`, `TransportRecovery` (it never moves anyone), the dev-only
  `voidcraft.transporter.faultPause`, `FabricTransportActor`, `FabricTransportPassengers`, the Transporter
  Operations console (role `voidcraft:transporter`, domain `TRANSPORTER`, exclusive) with its view channel
  `voidcraft:transporter_view` and HoloChrome screen, `/voidcraftdev transporter <ship> refit`, and the three factory
  fit-outs (ADR-0157). Every fault the console can show has its words.
- **One passenger an operation in T3.** Two players on the source pad is `PAD_OBSTRUCTED`; groups are T4.
- **Four fault codes are appended:** `NO_PASSENGER`, `NO_TARGET`, `OPERATION_IN_PROGRESS` and `STANDBY`.
- **Duplicate packets** are refused by the station bus, which requires a strictly increasing sequence per session;
  there is no separate 64-nonce cache. An ENERGIZE while an operation runs is `OPERATION_IN_PROGRESS`.
- **The self-energize operator** is matched by `ActorKey` against whoever stands on the installation's pads when the
  countdown ends, because the session carries the actor's key, not the player's UUID. Amended for #1114, after the
  owner pressed ENERGIZE SELF on the four-pad Bastion, stepped onto a pad that was not the chosen one and was told
  "Passenger stepped off the pad": only the chosen source pad was read. The rule now:
  - The operator may stand on **any pad of the installation that is in service**. The chosen source pad is read first;
    on another pad, that pad becomes the source, and everything that depends on the source (lock quality and its
    emitter, range, the shield path, the landing, a station, open space, the group) is judged for it. The console's
    FROM PAD shows the pad that was used. A lock that does not hold for the new pad refuses by its reason
    (`EMITTER_DAMAGED`, `OUT_OF_RANGE`, else `LOCK_TOO_WEAK`) rather than wait unseen.
  - **On the chosen destination pad** of a transport within the ship, it is `DESTINATION_OCCUPIED`: they stand where
    the beam lands, and nothing is swapped.
  - **On no pad**, it is `NO_PASSENGER`; before, this was `ACTOR_INTERRUPTED`, which now means only what it says: the
    operator was on the pad and left it before the sequence began.
  - **Nobody who did not ask is sent in the operator's place.** The grant names the operator, and when the capacitor
    fills later and the sequence begins, an operator no longer on the source pad is `ACTOR_INTERRUPTED`, whoever
    stands there instead. Those on the installation's other pads go with the operator as a group, as they would from
    the chosen pad; two on the operator's pad are `PAD_OBSTRUCTED`, as before.
  - Recall and involuntary transport have no source pad and are unchanged.
- **A console operates the nearest core within that core's binding radius**, as a pad binds; with none in reach it
  shows `CORE_OFFLINE` and its keys do nothing. The FROM PAD and TO PAD keys step through the installation's pads in
  service.
- **The Strake's pattern buffer is at `(6, 2, 10)`, not `(6, 2, 11)`:** no hidden structure touches `(6, 2, 11)`, so
  her conduit router could not feed it.
- **The refit takes the blueprint origin as arguments**, because a ship built earlier does not record it, and it
  builds only over air or plain structure, refusing the whole plan otherwise (`TransporterRefit`).
- **Not yet done, and not claimed:** the live runs of plan T3 item 8 (`scripts/transporter-same-ship-smoke.sh`,
  `scripts/transporter-crash-recovery-smoke.sh`, `verification/transporter-fitout/capture.sh`) and the
  `inspect inventory` command the crash judge would use. The in-process proofs are
  `TransporterSameShipIntegrationTest`, `TransportRecoveryTest` (a stop at every fault point), `FileTransportJournalTest`
  and `TransporterFitOutTest`. The live runs are recorded as outstanding in the guide.

## Amendment 4 (2026-11-05, phase T4, [#574](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/574))

What T4 builds, and what it changes from the plan:

- **Targets on another ship.** `transporter.select_target` carries a destination ship (0 for her own). A target ship
  must be live, friendly (`TransportAffiliation`, implemented by `ClaimTransportAffiliation`: match side, else damage
  claims, else the unclaimed-ship setting; `NOT_AUTHORIZED` otherwise) and carry the chosen pad; any pad on her may be
  a destination, bound to a core or not.
- **Moving ships.** Destinations stay ship-local anchors and are resolved through the destination ship's frame in P7
  of the commit tick; the arrival velocity is the destination deck's `v + ω × r` (`r` from the frame's world anchor).
  The lock's motion factor takes the faster spin of the two ships (`LockQualityMath.motionFactor`, acceleration not
  yet measured, so 0). Out of reach, the console says `OUT_OF_RANGE` rather than sit at LOCKING.
- **Range and the buffer rule.** Beyond `effectiveRange` the transport is `OUT_OF_RANGE`; beyond half the core's
  range, or with more than one passenger, it needs a pattern buffer in service (`BUFFER_REQUIRED`).
- **Groups.** One passenger from each of the installation's pads with exactly one standing on it (the chosen source pad
  first, up to the core's pad count) lands on the chosen destination pad and the destination ship's next free pads
  (`NO_PAD_FREE` when there are not enough). One intent names them all; each is validated and moved on their own.
- **The shield path rule** (`ShieldPathEvaluator`, over `ShieldFieldLookup`, which weapons use): a holding region of the
  source ship crossed on the way out (`SHIELD_BLOCKED_SOURCE`), of the destination on the way in
  (`SHIELD_BLOCKED_DESTINATION`), or of a third ship whose bubble the beam passes (`SHIELD_BLOCKED_PATH`, appended)
  blocks; checked at ENERGIZE and again in P7, where a newly blocked path ends the operation with nobody moved
  (`SHIELD_RESTORED`, settled `CANCELLED`, cooldown spent).
- **Transport windows** (`shield.open_transport_window`, SHIELDS domain; `TransportWindows`,
  `ShieldPowerSystem.setRegionEnabled`, `TransportWindowLedger`): the region is really stood down, so fire passes it;
  a transport across it is blocked unless the window's ship is friendly to both ends; it is raised again at its
  closing tick unless the stealth field holds the raise. **Not yet:** the Tactical console's window key and the WINDOW
  badge on Tactical and the MSD, and the D-07 request/auto-approve flow from the transporter console; until then a
  window is opened by the command from a seat that holds SHIELDS, or by `/voidcraftdev transporter <ship> window`.
  Windows do not yet close early when their transport completes.
- **The console** gains TO SHIP: her own ship, then each friendly ship in her dimension with a pad within the core's
  reach.
- **Not yet done, and not claimed:** keeping a distant destination's chunks loaded (`TransportWorldPort.holdLoaded`;
  an unloaded target is `TARGET_NOT_READY`), cross-dimension transport, the Engineering page readout, and the live runs
  `scripts/transporter-ship-to-ship-smoke.sh` and `scripts/transporter-moving-ship-smoke.sh`. The in-process proof is
  `TransporterShipToShipIntegrationTest` (100 m/s with a turning target, groups, every refusal, a shield raised into the
  path, a window that is no hole for a hostile pair).

## Amendment 5 (2026-11-05, phase T5, [#575](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/575))

- **Cycle events, server to client.** `TransportOperations` tells a `TransportCycleListener` (domain) the three
  authoritative moments: started (ENERGIZE accepted, with every leg as ship-local slots), committed (P8 of the commit
  tick, with who moved) and ended (completed or not). `TransportCycleBroadcaster` (application) turns them into
  `TransportCycleEvent`s (model, version 1, at most 16 legs and 1,024 bytes): START, UPDATE every 2 ticks re-read from
  the ships' frames after P8, COMMIT, COMPLETE or ABORT, with the sequence tick and each leg's world-space ends. They
  go on `voidcraft:transporter_cycle` to players in the same dimension within 64 m of an end. An operation nothing ended
  is dropped after 400 ticks.
- **The client decides nothing.** `TransportEffectTimeline` (client, pure) maps a sequence tick and the server's
  COMMIT/end flags to the source and destination column strengths, the two-tick hide (31 to 32), the first-person
  vignette, the flash (at most 3 ticks, none with reduced flashes) and the cues; no cue for a moment the server has not
  reported (materialize and complete need COMMIT). `TransportEffects` (adapter-fabric-client) re-anchors the local
  clock to the server's sequence tick when they differ by more than 3, draws the columns after the translucent pass,
  spawns vanilla `END_ROD` and `ELECTRIC_SPARK` particles, plays the cues at the pads, and draws the vignette and flash
  for the passenger only. `EntityRenderDispatcherTransportMixin` hides a named passenger in the hide window.
  `TransportConsoleCues` plays the console's own cues (open, selection, lock, cancel before energize).
- **Sounds.** Nine cues synthesised by `scripts/render-transporter-sounds.py` (reusing `render-combat-sounds.py`'s
  filters and encoder) as `CombatCue.TRANSPORTER_*`, each under plan section 15.1's ceiling; the client's total sound
  budget rises to 320 KiB.
- **Deferred, and not claimed:** the shader dissolve (the hide is its fallback); block-entity animation of pads,
  emitters and cores; the charge, core-hum and sensor-scan loops; new particle types; the interference and
  equipment-failure cues; a transporter page in the settings; and the real-client capture
  (`verification/transporter-cinematic/`). The in-process proof is `TransportCycleBroadcasterTest`,
  `TransportEffectTimelineTest`, `TransportConsoleCuesTest`, `TransportCycleEventTest` and the cycle assertions in
  `TransporterSameShipIntegrationTest`.

## Amendment 6 (2026-11-05, phase T6, [#576](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/576))

- **The console's keys on a dedicated server.** Vanilla carries a menu button's id as a signed byte, so the transporter
  keys (140 and up) arrived negative on a dedicated server and did nothing; a single-player world never serialises the
  packet. `TransporterConsoleMenu.buttonOnWire` reads the byte back unsigned, and `TransporterButtonWireTest`
  round-trips every key.
- **One picture, two presentations.** `transporter_view` version 2 names the ship the console's hologram draws (its
  chosen target, else her own) by its client-facing id. The screen's middle card is the focused view: the Master
  Systems Display's own renderer (ADR-0084) drawing that ship from `TransporterHologramCache` (four ships, least
  recently drawn first, 96 MiB, apart from the MSD's single kept ship). Technical is the shields emphasis, with the
  ship's shield faces wherever this client holds her systems report; Cutaway cuts at the chosen deck. Drag turns it,
  the wheel zooms, and the keys are rebindable `KeyMapping`s under "Voidcraft Transporter" (`TransporterKeys`): 1, 2, 3
  for the mode, Home to reset, Page Up and Page Down for the deck, L and Delete for LOCK and ABORT, and **Shift+E**
  for ENERGIZE. Plan section 6.8's R, `[` `]` and X are other Voidcraft bindings' defaults (`VoidcraftKeyDefaultsTest`),
  and its plain E closes a container screen by habit; every key can be rebound. The tab
  strip shows SHIPS, PADS and PLANETS, the last greyed "SURFACE UNAVAILABLE" until T17.
- **The in-world projection.** The operator's camera goes to the server on `voidcraft:transporter_camera`
  (`TransporterCameraReport`, at most ten a second, taken at most every other tick, only from a player at a
  transporter console). Every 4 ticks the server sends each player within 24 m of a held console a
  `TransporterProjectionView` on `voidcraft:transporter_projection`, built per observer by `TransportProjectionAudience`
  (D-06): the operator, anyone aboard her ship and anyone aboard a ship friendly to her see the operator's ship and
  camera; anyone else sees only the console's own ship as a still schematic, with no stage. `TransporterProjectionRenderer`
  (a block-entity renderer on the console that only notes where it stands, then a draw after the translucent pass)
  draws the nearest two, depth-tested and writing no depth, additive, mirroring the camera through `HoloOrbitCamera`'s
  damped follow (instant under reduced motion). A console nobody holds shows its own ship, turning slowly. Under Iris
  the last pose a console is drawn with in a frame wins, so a shadow pass drawn first does not place it.
- **Deviations, recorded.** The focused view keeps the MSD camera's own limits (pitch from level to straight down,
  zoom 0.6 to 3.5) rather than plan section 6.8's 85 degrees either way and 0.4 to 12; `HoloOrbitCamera` holds the
  plan's limits for the projection. Pan, double-click focus, the room highlight and the contact ring are not drawn
  yet, and the shield-path line, damage and system markers, scan sweep and scale bar of Technical mode are the MSD's
  own overlays only where it draws them. The budgets of plan section 6.9 are not measured; the real-client captures
  (`verification/transporter-hologram/`, items 2 and 3) are not taken.
- **Proof in process:** `HoloOrbitCameraTest`, `HoloPickingTest`, `HologramCachePolicyTest`,
  `TransporterProjectionViewTest`, `TransportProjectionAudienceTest`, `TransporterConsoleViewTest`.

## Amendment 7 (2026-11-05, phases T7 and T8, [#577](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/577), [#578](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/578))

- **Physical mode.** `AppearanceGrid` keeps one appearance key a cell (a block state id, not a schematic family) and
  finds the faces that show at LOD 0, 1 or 2 (a coarse cell takes the key most of its blocks hold, ties to the lower
  key): an enclosed cell draws nothing, glass shows what is behind it, see-through faces come after opaque ones.
  `PhysicalHologram` reads a ship's client blocks 24 sections a frame, finds her faces on a worker from a frozen copy,
  picks the finest LOD within 120,000 faces, writes 12,000 faces a frame with each block's own atlas sprite (the
  face's first baked quad, else its particle sprite), key-light shading by face, light-emitting blocks unshaded and
  see-through ones at 45% opacity, and uploads once into one vertex buffer; one builder is shared, because 1.20.1's
  builder cannot free its native memory. It is read again every 5 s while drawn; up to four are kept within 64 MiB.
  The focused view draws it in place of the schematic mesh (`ShipSchematicView.HullOverride`) and the projection over
  the console draws it as a solid miniature.
- **This is the plan's vanilla fallback path, not its primary technique.** No custom core shader: no sprite-wrapped
  greedy quads (one quad a cell face), no fresnel rim, scanline or projection dither, no bloom, no ambient occlusion,
  no Fast-graphics switch. Model blocks (consoles, slopes) are drawn as their cell's faces, not their baked geometry.
- **Contacts.** A hostile ship cannot be the hologram's ship before T11's boarding (TO SHIP lists only friendly ships),
  so Physical draws only own and allied ships, from client blocks, which plan section 6.6 entitles in full. The
  server's appearance shell for contacts (`voidcraft:hull_appearance`), orientation at DEEP and its disclosure tests
  move to T11.
- **Landing sites** (`TransportSiteCatalog`, domain). For each room of a ship's published compartment topology the
  catalog walks the room's air outward from its anchor cell (at most 4,096 cells a room, 4,096 probes a tick for every
  ship together) and keeps up to eight slots: solid floor below, empty body and head cells in the same room, no seat,
  console, station, door, lift, airlock, hangar, ladder or breach block beside or under it, at least 2 cells apart,
  clear of walls before against them, nearest the room's floor centre, in a fixed order. Every installation pad is a
  site, first. A room holding a pad is the TRANSPORTER ROOM; any other is DECK n, COMPARTMENT k, its deck the rank of
  its lowest slot's height. A catalog is built only for a ship a console looks at and rebuilt only when her topology
  publishes a new version; a site's id carries the catalog's revision, so an id from an older build names nothing.
- **Markers** (`LandingMarkerColour`, `LandingMarkerReason`; `TransportOperations.evaluateSites`). Each site is
  evaluated for the installation every time the console's view is built (every 4 ticks for a seated operator): RED for
  occupied, obstructed, no floor, vacuum, a shield face in the path, or beyond the buffer rule; GREY when out of reach
  or when the installation cannot beam; AMBER at the edge of range (over 90%), on a ship turning faster than 0.3 rad/s,
  or while cooling down; else GREEN. Shapes carry the state without colour (filled circle, triangle, cross, hollow
  circle). `transporter_view` version 2 carries up to 64 markers and 16 room labels.
- **Transports to a site.** `transporter.select_site` (`TransporterSitePayload`, the site's floor cell) chooses it; a
  pad marker chooses that pad instead, so groups still use pads. One passenger goes, from the chosen pad. The site is
  checked when chosen, at ENERGIZE and again at the commit (fresh samples of floor, body and head, and occupancy), so a
  block or a person put there after a GREEN refuses the transport with `DESTINATION_UNSAFE` or
  `DESTINATION_OCCUPIED`. A non-solid block that is not air now counts as an obstruction for every landing.
- **The console.** Markers are drawn on the hologram in Technical and Cutaway (Cutaway only those on the chosen deck),
  picked by a click on them (`HoloPicking`, by projected position) or stepped through with Tab and Shift+Tab, listed as
  rows with their room and first reason, and the chosen site is named in the sequence card. Marker keys are buttons
  160 to 223.
- **Not yet, and not claimed:** the operator's vacuum acknowledgement (a vacuum site is RED, not AMBER), inhibitors,
  room names from the generators (MAIN HALL, the Bastion's D1 to D6 names), a room highlight on click, the probe and
  evaluation budgets measured, and the real-client captures (Bastion D1 to D6 cutaways; a corridor marker on a turning
  Strake). A marker key names a site by its index in the current catalog, so a catalog rebuilt between a view and a
  press may choose its neighbour; the selection is shown before LOCK and re-validated at the commit.
- **Proof in process:** `AppearanceGridTest`, `TransportSiteCatalogTest` (candidate rules, caps, labels, determinism,
  rebuild on a new version, stale ids, the probe budget), and `TransporterSameShipIntegrationTest`'s site transport and
  its block-after-ENERGIZE refusal.

## Amendment 8 (2026-11-05, phase T9, [#579](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/579))

- **Communicators.** `voidcraft:communicator` (one a stack): right-click a transporter core of the ship you are
  aboard (ADR-0148's occupancy) to pair it; use it to be beamed home; sneak and use it to call distress. Its tag is a
  copy of its pairing sealed with HMAC-SHA256 under the world's own secret (`CommunicatorSeal`); the server's
  `CommunicatorRegistry` is the authority. Revoking bumps the pairing's epoch; pairing an item again re-pairs it to the
  new ship at a new epoch; a player pairs at most eight. A destroyed (retired) home ship orphans its pairings, kept for
  the audit trail. `FileCommunicatorStore` keeps them in `<world>/voidcraft/transporter/communicators.dat` (version 1,
  written whole and moved over the last; an unreadable file is set aside as `.unreadable`) and the secret in
  `communicator-secret.dat`, saved within a second of a change and at shutdown.
- **Consent** (`TransportRecallService`, plan section 9.2). A holder's own recall is its own consent. An operator's
  beam-up (`transporter.recall_crew`, TRANSPORTER domain) prompts the holder in chat with ACCEPT and DENY buttons that
  run `/transporter consent <request> accept|deny`, ten seconds to answer, unless they gave standing consent. An
  emergency extraction needs the holder's emergency consent (on by default, D-09) and an emergency: health below 30%,
  the suit's tank below a quarter, or a distress call in the last minute; without the consent it asks like a beam-up.
  A pairing is per ship, so no other ship's operator can reach it. A forged, foreign, stale or revoked communicator is
  `COMMUNICATOR_UNPAIRED`.
- **The recall operation** (`TransportOperations.recall`, kinds `RECALL`, `REMOTE_BEAM_UP`, `EMERGENCY_RECALL`,
  appended). The home ship's first installation in core key order that may beam now and has a free pad in service
  takes the holder onto its first free pad in pad key order (`NO_PAD_FREE` otherwise). The holder's own signal is the
  lock's sensor (confidence 1.0); range, the shield path (out of the ship the holder is aboard, if any) and the
  holder staying within 2 m of where the sequence found them are checked when asked, at ENERGIZE and at the commit.
  The journal records the move from a world anchor. An emergency extraction needs a pattern buffer and costs half
  again the energy (`EMERGENCY_ENERGY_FACTOR`, PROPOSED). A recall that has not locked and charged within 10 s gives
  up (`LOCK_TOO_WEAK`), and the installation returns to idle.
- **Not yet, and not claimed:** the communicator overlay (the holder is told on the action bar), the console's CREW
  SIGNALS tab (an operator's beam-up is the station command, reachable from Lumen in T13), revocation from the console
  and on leaving a crew or side, a breached or burning room as an emergency (the room's breach is not read), the
  recipe, the `emergency_recall` cue and the `EMERGENCY` timing profile (an extraction runs the standard 60-tick
  sequence), armory charging, and `scripts/transporter-recall-smoke.sh`. The suit's oxygen is read only while its
  tank is below full, as there is no per-player vacuum flag. The in-process proof is
  `TransporterRecallIntegrationTest` (a recall from space; forged, foreign, revoked and re-paired communicators; the
  consent matrix with refusal, lapse and standing consent; emergency gating and the buffer; range, a full ship, one
  recall a holder, moving off; a destroyed home) and `FileCommunicatorStoreTest`.

## Amendment 9 (2026-11-05, phases T10 and T11, [#580](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/580), [#581](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/581))

- **Personnel sensing, levels 1 and 2** (plan section 10.2). `KnowledgeField` appends `LIFE_SIGNS_PRESENT` (existence
  from a classification scan) and `LIFE_SIGN_REGIONS` (six banded counts from a deep scan: her longer horizontal axis
  in thirds, each in an upper and a lower half), both for the SENSORS role in `DisclosureMatrix`.
  `CrewTruthContributor` feeds them and the existing `CREW_COUNT` from the players the server counts aboard each ship
  (ADR-0148's occupancy) and where they stand; a person's place and name never enter the truth. The contact plot shows
  them by their keys.
- **Boarding** (plan section 11.1). `config/voidcraft-transporter.properties` (`TransporterRules`, version 1; an
  unknown key or bad value is refused by name and the defaults kept): `boarding` outside a match and `boarding.match`
  during one, each `OFF`, `OPPOSING_SIDES` or `ON` (defaults `OPPOSING_SIDES` and `OFF`, D-12). A transport to a ship
  that is not friendly is boarding: it may land only on a site (never a hostile pad), only where the rules allow
  (`RulesTransportBoarding`), and only in a room known to the boarders. The one disclosure rule built is plan section
  10.4's rule 2: a room open to space through a breach, by the published topology. Everything else of a hostile ship
  stays unknown, and none of it reaches the client: her markers are filtered to known rooms, and the console's
  hologram and projection show the console's own ship rather than draw hers from client blocks. The rules and the
  room are checked when the site is chosen, at ENERGIZE and at the commit. Shield paths apply as to any transport,
  and a window is never a hole for a hostile pair. The console's TO SHIP offers a hostile ship only when the rules let
  her crew board it, choosing its first known site.
- **Inhibitors.** `voidcraft:transporter_inhibitor` (STANDARD, 25 W, PROPOSED) reserves its own watts, needing no core,
  and while served covers 8 m around it: a transport from a ship not friendly to its own is refused landing there
  (`INHIBITED_DESTINATION`), and a recall from aboard a hostile ship inside one is refused at its source
  (`INHIBITED_SOURCE`), at ENERGIZE and again at the commit, so one switched on mid-sequence still stops it. Friendly
  transports pass (`HOSTILE_ONLY`). An inhibited site reads RED `INHIBITED`.
- **Intruder alerts.** `ShipAlertKind.INTRUDER_ALERT` (appended, CRITICAL, announced, naming no one and no room) is
  raised on a ship when a transport from a ship not friendly to her commits aboard her (`TransportIntruderAlerts`).
- **Not yet, and not claimed:** personnel tracks and pattern locks (levels 3 and 4), the loss rules, identity, the
  other disclosure rules (a side's own visits, a deep scan with a transporter lock), life-sign markers in the
  hologram, the anti-wallhack packet test; the scrambler item, inhibitor modes (LOCKDOWN), Defense console control and
  the wall ripple, `no_transport` rooms, spawn and seat exclusions beyond the site rules, the room in the alert, the
  `inhibitor_blocked` and `intruder_alert` cues, an ADR-0123 amendment, and `scripts/transporter-boarding-smoke.sh`.
  Boarders gain nothing else: consoles still refuse them as `NOT_CREW` and `MatchBlockGuard` still decides blocks,
  unchanged by this work. The in-process proof is `CrewTruthContributorTest`, `TransporterRulesTest`,
  `RulesTransportBoardingTest` and `TransporterShipToShipIntegrationTest`'s boarding and inhibitor cases.

## Amendment 10 (2026-11-05, phases T12 and T13, [#582](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/582), [#583](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/583))

- **T12, involuntary transport, is blocked and not built.** Plan section 11.4 requires a level-4 pattern lock on the
  person (section 10.2), which needs the level-3 personnel tracks Amendment 9 did not build. Starting an involuntary
  transport without that lock would bypass the gate the plan puts on it, so no involuntary operation, brig receiver,
  warning or Captain authorization exists. What is in place is its rules gate: `TransporterRules.involuntary` is off
  by default and `involuntary.warning_ticks` refuses a value under 48 (default 64), so a rules file cannot set it below
  the floor. No station command, Lumen tool or console key can start one. T12 needs T10's tracks and pattern locks
  first; this is recorded on #582.
- **T13, Lumen** (plan section 17.2). Action tools in `ConsoleTools`, each the command a console key sends, on the
  ship's first installation in core key order (`TransporterConsoles.Source.installation`): `transporter_select_target`
  (pads numbered as the console lists them), `transporter_lock`, `transporter_energize` (its description tells the
  model to state the destination first when the speaker did not name it), `transporter_abort`,
  `transporter_recall_crew` (a communicator by number; the holder's consent policy decides), and
  `shield_request_transport_window` (SHIELDS, 1 to 10 s). The read tool `transporter_status` (`ReadTools`, through
  `TransporterLumenStatus`) reports each installation's class, state, pads in service, stage, cooldown, lock and last
  fault, and the crew's communicators by number with their consent and emergency flags. No tool takes coordinates, sees
  a marker or a hostile interior, or starts an involuntary transport; a ship with no transporter is refused in words,
  and every station refusal is explained by `LumenExplanations` as for every other tool. Calls run from the speaker's
  console or the ship's computer seat by a yielding claim, as every Lumen order does (ADR-0137).
- **Not yet, and not claimed:** `transporter_targets` (markers, crew signals and beacons as tokens), choosing a target
  on another ship, the in-process `TransporterLumenIntegrationTest`, and a `lumenLiveEval` order. The in-process proof
  is `LumenTransporterToolsTest` (every tool submits its documented kind and payload, the refusals, no coordinates and
  no involuntary tool).

## Amendment 11 (2026-11-05, phases T14 to T16, [#584](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/584) to [#586](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/586))

- **T14, measured in process only.** `TransporterTickCostTest` times the transporter's own server work a tick (P3
  demand, P6 step, P7 resolve, P8 commit; the power solve excluded) for eight LIGHT installations of two pads each on
  one ship, 400 ticks idle and 400 with one transporting. In this cloud container (the session's own runner, Java 17,
  not the reference server): idle p50 86 us and p95 220 us, busy p50 97 us and p95 339 us, the worst tick 7.7 ms (JIT
  warm-up). Its guard fails a p95 over 2 ms. Also bounded by construction: the site catalog's 4,096 probes a tick
  (`TransportSiteCatalogTest`), the hologram's per-frame scan and upload budgets (`PhysicalHologram`, the MSD's), and
  at most two projections drawn a frame. **Not measured, and not claimed:** the reference server (now on SSD) under
  `scripts/transporter-load-measure.sh` (not written), the owner's GPU frame times for the focused view and the
  projection, and the renderer matrix (Sodium, Iris). Every budget the plan marks PROPOSED that this does not name
  stays PROPOSED.
- **T15, ship-to-station and space deployment, is not built.** It needs a landing on a place in the world rather than
  on a ship (a world-space site catalog over a realized object's blocks, an open-space check against world blocks,
  the sealed-suit rule, and a transport destination as a realization cause); none of those ports exists yet. No
  transport can land anywhere but on a ship's pad or site.
- **T16, the production gate, is not met.** The in-process suites for every phase run in `./gradlew build`; none of the
  live smokes the phases name (`scripts/transporter-*-smoke.sh`) exists or has run, no real-client capture has been
  taken, and the contracts are not frozen. `docs/transporters.md`, `AGENTS.md` and the README carry what is built.

## Amendment 12 (2026-11-05, the independent review)

Two reviewers in separate agent contexts, one on server authority and one on the client, reviewed the whole branch.
What they found, each fixed and re-verified by the suites named:

- **A recall from open space skipped every shield.** `ShieldPathEvaluator.blockedFromOpenSpace` now checks the home
  ship's entry face and every ship in between (`TransporterShipToShipIntegrationTest`).
- **Anyone aboard could pair a communicator.** Only her crew may now (`TransportCrew`, `ClaimTransportCrew`: match
  crew during a match, else her damage claim, else the unclaimed-ship setting), and a holder no longer crew is refused
  `NOT_CREW` (`TransporterRecallIntegrationTest`).
- **An ABORT or STANDBY before a recall's ENERGIZE left it half-cleared**, and a pad choice made during one was beamed
  as the recall. `cancel`, `selectTarget` and `selectSite` now clear it.
- **A choice made while friendly was beamed after the ships turned hostile.** ENERGIZE and the commit refuse a pad on a
  hostile ship, and a site unless the rules and the room allow it.
- **A recall replaced a console's prepared transport** even when another installation was idle; idle ones go first.
- **A cycle event told every player near either end both ends.** Its legs now carry only the ends near the viewer
  (`TransportCycleEvent` version 2, `seenFrom`). Its byte cap rises to 2,048, to fit 16 legs.
- **A hostile target's pad count reached the console.** It is no longer sent.
- **A beam-up prompt answered after a re-pairing beamed to the new ship.** A prompt is bound to its ship and epoch, and
  each ship may have at most 8 outstanding. Orphaned pairings no longer count against a player's eight.
- **An undecodable `communicators.dat` was overwritten** within a second. It is set aside, the store is not saved
  that run, a bad secret file is replaced, and saves are forced to disk (`FileCommunicatorStoreTest`).
- **Journal recovery settled each segment alone**, so a record in the next segment after a rollover was missed. It now
  settles all readable segments together.
- **Physical mode's shared builder could stall, then crash the client** (`discard()` leaves it building). An abandoned
  batch is ended and released; an owner that stops being drawn gives the builder up after 200 ms. The scan has a 750 us
  budget a frame and runs once a frame for a ship; the grid holds at most 4,194,304 cells.
- **The transporter keys, registered as bindings on 1, 2, 3, L and E, could take E from the inventory.** They are read
  from key codes inside the screen only, and are no longer rebindable.
- **The operator's last camera report could be dropped.** The server keeps the latest. A projection is sent only in
  the console's dimension while the operator is near it, and effects and meshes are dropped on a level change.

## Amendment 13 (2026-11-05, phase T10 completed, [#580](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/580); the T11 scrambler, [#581](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/581))

Built after #592, toward T12 ([#582](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/582)), which needs the
level-4 lock this adds. ADR-0155's decisions are implemented as they stand; what is chosen here within them is named.

- **Scans** (`PersonnelSensing`, domain). `transporter.scan_ship` (`TransporterScanPayload`) starts or stops an
  installation's scan of another ship; a ship not held at DEEP by any observer aboard the scanning ship is refused
  `NO_SCAN`. The scan is held while that tier holds, the scanned ship is within the core's nominal range of the core,
  both are in one dimension, and the installation is IDLE; any lapse restarts its clock and freezes its tracks.
  `KnowledgeField.PERSONNEL_TRACKS` is appended with its `DisclosureMatrix` row (DEEP only, the TRANSPORTER domain,
  one entry, a 2-block quantum; the view caps the tracks at 16); it is the gate the scan reads, and tracks never travel as a contact field.
- **Tracks.** After 60 ticks a scan measures, every 10 ticks (20 under LIGHT jamming, staggered by core key), each
  person the occupancy counts aboard whose room (the compartment at their feet) is open to space or disclosed to the
  scanning ship's side. A measurement is the feet's cell snapped to the 2-block grid in the scanned ship's model
  space; the view sends the grid square's centre. A person is not measured, and an existing track is lost and frozen,
  when their room is unknown, an inhibitor covers them, a polarized section is over them (the hull field's resistance
  at that cell, ADR-0148), the shield path rule finds a raised region between the core and them, or the scanner is
  jammed at MODERATE or worse. A person never measured has no track, so nobody in an unknown room is ever listed.
  Labels are stable for the scan's life; at most 16 tracks a scan. **Chosen here:** a scrambler's holder is measured
  even under a polarized section, which is how plan section 5.11's "easier to detect" is read.
- **Identity** (ADR-0155 D5). A name is shown when the person is crew of the scanning ship's side (`TransportCrew`,
  side-wide in a match) or holds an active communicator paired with that ship or a ship friendly to it both ways;
  otherwise `LIFE SIGN n`.
- **Interior disclosure** (`InteriorDisclosure`, ADR-0155 D3). Per ship incarnation (a new epoch starts unknown),
  each room keeps up to 16 visitors, 16 scanning ships and 16 beacon owners, at most 1,024 rooms a ship. Rule 1: every
  20 ticks each player's occupancy room is a visit; it counts for a side whose crew they are. Rule 3: a scan held 200
  ticks discloses, every 20 ticks, each room whose bounding box (from the site catalog's walk, now recorded per room)
  lies within 6, 10 or 16 blocks of the hull face turned toward the scanner, along the axis the scanner lies furthest
  out on, unless a polarized section covers the box's middle. Beacons (rule 1's other half) have their entry point
  and arrive with the beacon block. `RulesTransportBoarding.disclosed` consults it, so boarding lands in visited and
  scanned rooms as well as exposed ones. A retired ship is forgotten; a match's ships retire at its reset, which is
  how 10.4's "cleared on match reset" holds.
- **Pattern locks** (level 4). `transporter.pattern_lock` (`TransporterPatternPayload`, a track's label, 0 to release)
  holds a lock on a current track; a lost track drops it. Its quality is plan section 10.5's product with a sensor
  factor of 0.95, the range factor against the nominal range, the faster spin of the two ships, the core's health,
  the scanner's interference band and the buffer; times 0.4 while the person carries an active scrambler.
  `patternFault` is empty only when it has been held 40 ticks on a current track, carries no scrambler and is STABLE.
- **The scrambler** (plan section 5.11, D-22). `voidcraft:personal_scrambler`: use toggles it; it works only from the
  off-hand, where its 12,000-tick cell (its durability) drains while on and it crackles every 40 ticks with the new
  `interference` cue (plan section 15.1, synthesized by `render-transporter-sounds.py`); its icon is painted by
  `scripts/render-transporter-items.py`; recipe in `data/voidcraft/recipes/personal_scrambler.json`.
- **The console.** Keys SCAN (148) and PATTERN (149); the left card's tabs PADS, CREW SIGNALS and LIFE SIGNS. CREW
  SIGNALS (plan section 9.4, deferred by Amendment 8) lists up to 8 paired crew with range, consent flags, the
  emergency mark and the reason a beam-up would be refused (offline, other dimension, out of reach, or the recall's
  shield path rule); BEAM UP (224 + row) and EXTRACT (232 + row) send `transporter.recall_crew`. LIFE SIGNS rows (240 +
  row) lock or release. `transporter_view` version 3 carries the scan, up to 16 tracks, up to 8 crew rows and the
  involuntary panel (all off until T12); its cap rises to 6,144 bytes.
- **Developer tools.** `transporter <ship> scan <ship|none>` and `pattern <label|none>`; `inspect transporter` prints
  each scan, its tracks and the pattern lock.
- **Not yet, and not claimed:** life-sign markers drawn on a contact's hologram (a hostile ship is not drawn from
  client blocks, so they wait for T7's appearance shell), the recon beacon, inhibitor modes, and the live two-client
  check of plan T10 item 8. The in-process proof is `TransporterPersonnelSensingIntegrationTest` (two fake ships with
  real discovery, power, installations, shield path and site catalog; its anti-wallhack case checks 400 ticks of
  views), `InteriorDisclosureTest`, and `TransporterConsoleViewTest`'s version-3 case.

## Amendment 14 (2026-11-05, phase T12, [#582](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/582))

Involuntary transport and the brig receiver (plan sections 5.12 and 11.4, ADR-0156 D5), built on Amendment 13's
level-4 pattern lock. Its decisions are implemented as approved; what is chosen here within them is named.

- **Off unless turned on.** `TransporterRules` gains `involuntary.match` and `involuntary.vacuum` (both off). Outside a
  match `involuntary` decides, during a LIVE match `involuntary.match` alone, so the Fleet Battle alpha and every
  default leave it off. With the rules off every involuntary command answers `INVOLUNTARY_DISABLED`.
- **The command.** `transporter.involuntary_energize` (`TransporterInvoluntaryPayload`: the core, brig or open space)
  starts one from the installation's pattern lock. It is refused, in order: rules off; the installation not IDLE, busy,
  standing by, tripped or cooling down; no Captain's authorization within 60 s (`AUTHORIZATION_REQUIRED`); a fourth
  attempt within a minute from the ship (`RATE_LIMITED`); no pattern buffer; no level-4 lock (its own fault: no scan,
  jammed, no track, held under 2 s, scrambled, or below stable); the person immune; and then every gate of
  `abductionFault`: the person present and aboard the scanned ship, within half the core's nominal range of the core,
  no inhibitor over them, every region crossed between the core and them down, and a destination. An attempt that gets
  past the immunity check counts toward the rate and makes the person immune for 60 s whether or not it goes on.
- **The Captain's authorization.** `command.authorize_involuntary` (`InvoluntaryAuthorizationPayload`) is the COMMAND
  domain's first command: the Captain's console has an AUTHORIZE INVOLUNTARY TRANSPORT key (button 45) and the server
  says on the action bar that it applied. `CaptainAuthorizations` holds it for 1,200 ticks.
- **Destinations.** A brig receiver of the installation that is in service, served, holding nobody and has two clear
  cells above it (`BRIG_UNAVAILABLE` otherwise), the region crossed out of the person's ship and into her own down. Or
  open space: when the person wears a sealed suit and helmet (`SpaceSuitRegistrations.isSealed`), a slot 8, 12 or 16 m
  beyond the operator's hull, on the side away from the person's ship, else above or below; without a sealed suit,
  only under `involuntary.vacuum`, the same beyond the person's own ship (`VACUUM_FORBIDDEN` otherwise). **Chosen
  here:** a slot is open space when its two body cells are loaded air and no ship's bounds reach it, and its region
  check is the person's ship's exit face and anything between (`ShieldPathEvaluator.blockedIntoOpenSpace`, new). A
  person with nowhere clear to go is refused `DESTINATION_UNSAFE`.
- **The sequence.** The installation charges as for any transport, its lock the pattern lock's quality, and asks twice
  a voluntary passenger's energy (so twice the heat). The warning begins at ENERGIZE and the commit comes by
  `TransportTimingProfile.involuntary(warning)` (64 ticks by default, 48 at least, fixed in code); the operation keeps
  that profile as its own. Every tick before the commit runs every gate again, so each counterplay of plan 11.4
  (raising a crossed region, an inhibitor, a scrambler, jamming, distance, a lost track, a depowered core, buffer or
  brig, a disconnect) ends it with nobody moved. The cooldown after it is at least 30 s. The journal records the kind
  `INVOLUNTARY` and, for open space, a `World` destination anchor; the cycle leg's destination is now an anchor, a
  ship's deck or a place in open space.
- **The warning.** The target's client is sent only the countdown on `voidcraft:transporter_warning` and draws "TRANSPORTER
  LOCK — YOU ARE BEING BEAMED" with it (`TransporterWarningHud`); the new synthesized `involuntary_warning` cue is
  played at them once a second for them and everyone within 8 m (`InvoluntaryWarningsServer`; the cue's `attenuation_distance` is 8, plan section 15.1); their ship's crew get
  the new `HOSTILE_TRANSPORTER_LOCK` alert (CRITICAL, announced, naming no one); the shimmer on them is the cycle's own.
  **Chosen here:** the alert is raised on the target's ship whenever the warning begins, as her crew know her own
  interior (plan 11.5's rule for her own ship).
- **The brig** (`BrigFields`). On arrival the receiver raises `voidcraft:brig_field` into the air round the prisoner's
  two cells (four sides at both heights and the ceiling) and owns exactly those cells; it removes only its own field.
  The cage drops after 1,200 ticks, when the receiver loses service or its watts (50 idle, 300 holding, compared with
  what it asked for in the solve that served it), or on the console's RELEASE (`transporter.release_brig`). A field
  block that no held cage owns removes itself at its next check (`BrigFieldAuthority`, every 100 ticks), so a crash
  leaves no cage behind. The brig field is unbreakable, has no item, and is drawn as a translucent amber honeycomb
  (`scripts/render-transporter-items.py`); the receiver is in `scripts/transporter_design.py`.
- **The transporter applies no damage.** Survival after an arrival is the existing rules' (vacuum, the suit, gravity).
- **The console.** LIFE SIGNS shows the involuntary panel when the rules allow it or a brig exists: the authorization
  left, the brig's free receivers or its detention left, the locked person's immunity, and TO BRIG (150), TO SPACE (151)
  and RELEASE (152). `transporter_view` version 3's involuntary block carries them.
- **Developer tools.** `transporter <ship> authorize [off]`, `involuntary <brig|space>` and `release`.
- **Not yet, and not claimed:** the live two-client check of plan T12 item 8 (`scripts/transporter-involuntary-smoke.sh`,
  the warning's on-screen time against the server's) and the owner's listening of the new cue. The in-process proof is
  `TransporterInvoluntaryIntegrationTest` (off by default and its gates, a whole brig run with the 64-tick warning and the
  cage, power loss, a raised region, a scrambler and jamming each aborting before the commit, a disconnect keeping the
  immunity, open space suited and refused unsuited, the rate) and `TransportTimingProfileTest`'s 47/48/64.

## Amendment 15 (2026-11-05, phases T9 to T11, [#579](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/579) to [#581](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/581))

What Amendments 8 and 9 left out of T9 to T11, and two defects found on the way. Decisions are implemented as
approved; what is chosen here within them is named.

- **Inhibitors as plan section 5.8 specifies.** Amendment 9's inhibitor covered an 8 m sphere and drew 25 W in one
  class; the plan's is compartment-scoped. It is now LIGHT, STANDARD and CAPITAL (`transporter_inhibitor_light`,
  `transporter_inhibitor`, `transporter_inhibitor_capital`), wall-mounted with a horizontal facing, modelled in
  `scripts/transporter_design.py` (a lit grille and three field coils) with the condition looks. `InhibitorFields`
  protects the room its front looks into (else the first room beside it) and every room within 0, 1 or 2 connections of
  the published topology; a point in no compartment is covered by nothing. It draws 60, 150 or 400 W while not OFF.
  The one predicate (`TransporterSystem.inhibited(ship, at, friendly)`) decides markers, ENERGIZE, the commit, a recall's
  source and destination, an abduction's source and track loss. **Modes** (`InhibitorMode`, persisted as the component's
  `InhibitorExtension`, an inhibitor with none is HOSTILE_ONLY): `transporter.set_inhibitor`, `defense.set_inhibitor`
  and `damage_control.set_inhibitor` (`TransporterInhibitorPayload`, `InhibitorModeHandler`), asked in P3 and written in
  P8. LOCKDOWN refuses the ship's own transports too, a source pad's room included. An inhibitor that was working and
  stops (not OFF) raises `TRANSPORT_INHIBITOR_OFFLINE` (WARNING, naming it). Consoles: the Transporter console's
  INHIBITORS tab (`transporter_view` version 4 carries the rows), the Defense console's strip (`HullFieldReport` gains
  the rows; hull-field wire version 2) and Damage Control's strip, the defense report being sent to its seat too, each
  key stepping OFF, HOSTILE ONLY, LOCKDOWN. **Chosen here:** a console's keys are its page's own ids except the main
  viewer's 110 to 121, read on every console first, so the inhibitor rows are 88 to 95 and CREW SIGNALS' REVOKE 96 to
  103. `/voidcraftdev transporter <ship> inhibitor <n> <mode>`; `inspect transporter` lists each inhibitor.
- **The intruder alert names where** (plan section 11.5): `INTRUDER_ALERT` now carries the arrival cell when a working
  inhibitor in that room or a working sensor array of hers saw it (**chosen here:** "own sensor arrays with a DEEP
  self-scan" is any in-service sensor array), else `UNAUTHORIZED_TRANSPORT_SIGNATURE` (WARNING, announced, no place).
- **Where a boarder may never land** (plan section 11.2): `TransportBoarding.forbidden`. A room holding a reactor core
  (every generator node is one, ADR-0017 D1) is `NO_TRANSPORT_ROOM` while `boarding.no_transport_reactor_rooms` (new
  rules key, default true, D-12) holds; during a LIVE match a landing within 2 cells of one of her stations, where a
  match puts her crew back aboard when they respawn, is `PROTECTED_SPAWN`. Such a marker is RED `FORBIDDEN`. Seats and
  console cells were already refused as obstructed.
- **The communicator** (plan sections 5.10 and 9): its cell is its durability, 20 recalls; a holder's recall or distress
  call spends one, an empty cell refuses `COMMUNICATOR_DEPLETED`. An operator's beam-up or extraction locks on its
  signal, so the holder must carry it charged (`CommunicatorCells`, read from the server's inventory;
  `COMMUNICATOR_NOT_CARRIED`). It recharges in an armory rack (a recall a second while the rack is served) or at once
  with a sneak right-click on a Transporter console bound to a powered installation. Using it opens the **overlay**
  (`CommunicatorScreen`): the home ship, the status line the CREW SIGNALS row is computed from, the cell, RECALL,
  DISTRESS, CANCEL, the standing and emergency consents, UNPAIR, each a `/transporter communicator` request; the status
  travels the new `voidcraft:communicator_status` channel to the holder only. A recall key (unbound by default) recalls
  without the overlay. **Revocation:** CREW SIGNALS' REVOKE (`transporter.revoke_communicator`), the holder's UNPAIR,
  and once a second every pairing whose holder is no longer the home ship's crew (a match side left, a claim lost).
  A breached or burning room is now read as an emergency (the room the server counts the holder in, by the published
  topology and the hazard view). A recipe (`communicator.json`).
- **The EMERGENCY profile** (plan section 4.5, D-14): `TransportTimingProfile.EMERGENCY`, the same 60 ticks; an
  emergency extraction now passes `emergency` to the sequence, so it may energize on an UNSTABLE lock, and so reaches the
  core's nominal range rather than the stable lock's.
- **Defect fixed:** a recall's range factor was taken against the stable lock's effective range instead of the core's
  nominal range (plan section 10.5's `1 - 0.5 (d/R)²`), which halved a recall's usable reach.
- **Cues:** `emergency_recall` (to its holder and those aboard their home ship), `intruder_alert` (to those aboard the
  boarded ship) and `inhibitor_blocked` (to the operator, from the console view's refusal), synthesized by
  `scripts/render-transporter-sounds.py`. **Defect fixed:** the `involuntary_warning` cue reached 16 m; the plan's 8 m is
  now its `attenuation_distance`, as `inhibitor_blocked`'s is (`CombatCueProfile.audibleBlocks` 8 for the two; every
  other cue keeps the 16-block floor). The jar's audio budget (`ClientAssetCompletenessTest`) rises from 320 to 384
  KiB for these cues and the loops still to come: re-encoding the transporter set at Vorbis quality 0 saved 6 KB, not
  enough, and would have degraded every cue.
- **Moved, not dropped:** the transport beacon (plan section 5.9) goes with T15's world destinations, since an off-ship
  beacon is one. **Not yet, and not claimed:** the inhibitor's wall ripple (with T5/T7's visuals), the rules file's
  `window_auto_approve` and per-mode rate limits, live smokes and real-client captures of all of this, and the owner's
  listening of the three cues. The in-process proof is `InhibitorFieldsTest`, `TransportIntruderAlertsTest`,
  `TransporterRecallIntegrationTest`'s four new cases (the signal, revoke and unpair and consent and cancel, leaving the
  crew, an emergency on an unstable lock), `TransporterShipToShipIntegrationTest`'s inhibitor case over rooms,
  `RulesTransportBoardingTest`, `TransporterRulesTest`, `TransportConsoleCuesTest`, `TransporterConsoleViewTest`,
  `HullFieldWireTest` and `TransporterButtonWireTest`.

## Amendment 16 (2026-11-07, phases T2, T4, T6 to T8 and T14, [#572](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/572), [#574](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/574), [#576](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/576) to [#578](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/578), [#584](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/584))

What Amendments 4, 6, 7 and 15 left out of the windows, the focused view, the markers and the hardening. Decisions are
implemented as approved; the interpretations made within them are named.

- **Window requests** (plan section 12.3, D-07; `TransportWindowRequests`). The Transporter console's REQUEST WINDOW
  (button 153, shown when the last fault is a shield in the way) sends `transporter.request_window`. The region asked
  for is the one `ShieldPathEvaluator.blockingRegion` names on the beam's path (source exit, destination entry, then
  any ship between). Only the ship that owns the region, or one friendly with her both ways, may ask. Her policy
  answers it at once: on by default outside a LIVE match, off in one, or her Tactical's AUTO key
  (`shield.set_window_policy`). Otherwise the request waits on her Tactical console for 200 ticks, at most 8 a ship
  and one per requesting core, until APPROVE or DENY (`shield.answer_transport_window`, buttons 48 and 49) or the
  request lapses. The window opened is bound to the requesting installation, lasts at most 200 ticks, and closes early
  (`TransportWindowLedger.closeEnded`, every P3) when its transport completes, is cancelled, has nothing chosen, or
  leaves the sequence it entered. Tactical's WINDOWS page shows each region's window (OPEN keys 41 to 46), the policy
  and the waiting request. It has no tab of its own: a fifth tab left ENGAGE ALL's line (ADR-0087) too little of the
  alert band, so ADR-0119's four tabs stand as they were, number key 5 opens the page, and a WINDOWS key on the Banks
  page (BANKS in its place on the Windows page) reaches it by mouse; the Banks tab shows as chosen on it (owner's
  call, 2026-11-07: "just do a proper fix").
- **The ship's transporter status** (`voidcraft:transporter_status`, `TransporterShipStatus`, every 10 ticks, to
  Tactical, Captain and Engineering seats of the ship only) carries her open windows, the waiting requests, her policy
  and each installation's load. The Captain's MSD shows a WINDOW badge for each open region in Shields mode.
  Engineering's third side pill lists the transporters (online of total, served of demanded watts); hovering it lists
  every load with its class, state, watts, heat and alarm or trip. Its TRANSPORTERS key (button 8) stands every
  installation by, or brings them all back on, with `transporter.set_enabled` (POWER domain; plan section 13.5's id).
- **Distant destinations held loaded** (plan section 7, `TransportLoadHold`). From LOCKED to the operation's end, while
  the destination is another ship, P8 renews a hold over the destination slot's chunks. The anchor is where the slot
  was last seen, so the hold outlives the moment the ship would unload. The bootstrap's `FabricTransportLoadHold`
  places a timed region ticket of radius 1 (9 chunks) of its own ticket type, never saved, which lapses 60 ticks after
  its last renewal; `TransportLoadHoldBook` caps the server at 64 chunks (7 holds). **Not measured:** whether a world
  chunk ticket keeps a Valkyrien Skies ship loaded beyond a player's ship load distance. This is the live check of the
  moving-ship smoke; until then a hold is known to keep the destination's world chunks loaded, not the ship.
- **The vacuum hazard** (plan sections 7.2 and 7.4). A site in a breached room is now an AMBER marker with the VACUUM
  reason; it was RED. The console's ACK VACUUM (button 154, `transporter.acknowledge_vacuum`) acknowledges the hazard
  for one transport: the acknowledgement clears when the operation settles. Without it a vacuum site is not offered
  (`VACUUM_NOT_ACKNOWLEDGED`). At ENERGIZE and again at the P7 commit a landing in vacuum also needs every passenger in
  a sealed suit (`VACUUM_UNSUITED`), so a site breached during the charge aborts the transport. "Vacuum" is the site
  catalog's own reading, a breached room in the published topology. `transporter_view` moves to version 5.
- **Room names** (plan section 7.3, step 4; `ShipRoomNames`). A `Blueprint` names a cell of each room's air, and the
  names are kept through a turn or a mirror. The scenario build registers them on the ship when her blocks are
  committed, and the site catalog gives the room holding a named cell that name. They are saved to `room-names.dat`
  beside the journal, set aside when unreadable, and forgotten with a retired ship. The Strake names BRIDGE, MAIN HALL
  and ENGINEERING; the Endeavour BRIDGE, MIDSHIPS and ENGINEERING; the Bastion her decks D1 to D6. **Interpretation:**
  the Bastion's "D1 to D6 names" name each deck's corridors at the walkway cell on her centreline nearest midships.
- **The focused view** (plan section 6.8) now runs on `HoloOrbitCamera` through a pose override on
  `ShipSchematicView`: 85 degrees either side of level, zoom 0.4 to 12 eased over 0.15 s, pan within 1.5 radii. The
  camera the console reports is the one the in-world projection mirrors. Right or middle drag pans. A double click on
  the hull centres and comes in on the point under the cursor (`HoloCamera.ray` against the hull's box; the plan's
  "then quads" refinement is not done, so the point is where the ray enters the box, which on a box-like hull is on
  its skin). A double click on empty space returns to the whole ship. A click on the hull highlights the nearest
  marker's room (**interpretation:** the client holds no room geometry, so a room is known by its markers), dims the
  others and lists its markers. Keys: R, [ and ], the arrows, + and -, V for the no-hologram list view and Enter to
  choose the focused marker again. The list view shows the target, the decks, and every room's markers as clickable
  rows with shape, colour word and reason. The seat's disclosed contacts are drawn as a ring round its own ship
  (`ShipContactMarks`, shared with the MSD; plan section 7.1, step 1).
- **The holographic projector table** (plan section 5.7): `voidcraft:holo_projector` and `_capital`, component
  `voidcraft:transporter/projector`, a powered load (40 W, 3 by 3 by 2; 90 W, 3 by 3 by 3). Each transporter console
  takes the nearest in-service table within 8 cells with three clear cells above it, nearest pairs first, one console
  a table (`ProjectorBinding`, bound once a tick a ship by `ProjectorTables`). A bound table asks for its watts. Served,
  it draws the console's hologram over itself at 2.75 m (`transporter_projection` version 2 names it), and the console
  shows a status ring only; unserved, the console draws it again. The Bastion's fit-out gains the plan's B13.
- **Hardening** (plan sections 4.5 and 13.5). `TransportRequestLimits` sets three limits, each answering
  `RATE_LIMITED` once exceeded:
  - 10 transporter requests a second a player (`TransportRequestGate` wraps every transporter handler, keyed by the
    session's actor);
  - one new operation an installation every 10 ticks, checked where `startSequence` mints it, so a refused press
    costs nothing;
  - 4 communicator requests in 5 s a player.

  Further hardening:
  - `inspect transporter`'s operation rows go through `PermissionedTransporterInspector` (permissioned,
    rate-limited, audited like `inspect lock`); its projector rows say whether each table draws.
  - `/voidcraftdev transporter <ship> lock|energize|abort` drive the first installation's sequence.
  - `-Dvoidcraft.bridgeDiagnostics=true` logs every transporter command and stage change on
    `voidcraft/transporter` (`TransporterDiagnostics`; a rate-limit refusal once per session a window).
- **Interpretations recorded:** the plan's `window_auto_approve` and per-mode rate limits, listed under Amendment 15
  as keys of the rules file, are the D-07 per-ship policy above and plan section 4.5's limits, neither of which the
  plan puts in the rules file; so the file gains no keys.
- **Not yet, and not claimed:**
  - a DEGRADED table's LOD floor (plan 5.7's "LOD floor 1"): the physical hologram is cached once a ship, so a floor
    for one table would need a second cache;
  - the focused view's quad-accurate hull pick;
  - the live and real-client checks of all of this.

  The in-process proof:
  - `TransporterShipToShipIntegrationTest`: requested windows, auto and in a match; the destination hold.
  - `TransportWindowLedgerTest`'s early close; `TransportWorldHoldTest`.
  - `TransporterSameShipIntegrationTest`'s two vacuum cases.
  - `TransportSiteCatalogTest`'s names, `HullRoomNamesTest` and `FileRoomNameStoreTest`.
  - `HoloCameraTest`'s ray and `TransporterHologramFocusTest`.
  - `ProjectorBindingTest`, `TransporterPowerIntegrationTest`'s table, `TransporterFitOutTest`'s B13 and
    `TransporterProjectionViewTest`'s table.
  - `TransportRequestLimitsTest`, `PermissionedTransporterInspectorTest`, `TransporterShipStatusTest`, and the layout
    and wire tests of the new keys.

## Amendment 17 (2026-11-07, phases T5 and T7's visuals, [#575](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/575), [#577](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/577))

- **The passenger's dissolve** (plan section 14.4). `EntityRenderDispatcherDissolveMixin` and
  `ItemInHandRendererDissolveMixin` draw a carried player, their armour, held items and name tag through
  `DissolveBufferSource`. Each entity texture is mapped to a `transporter_dissolve` core-shader variant (a 64 by 64
  void-and-cluster blue noise, `scripts/render-transporter-noise.py`, Sampler3), dissolving from the feet up as they
  leave and from head and feet toward the middle as they arrive (`TransportEffectTimeline.dissolve`: 95% by tick 30,
  gone at 31, back from 33, solid at 49). Any other render type is alpha-faded. Under a shader pack, when the shader
  is refused, or at the Minimal intensity, every texture is drawn with vanilla's translucent entity type and faded.
- **How a render type's texture is read.** Minecraft keeps it behind a package-private class, a protected method and
  a package-private field. An access widener would rewrite the Minecraft jar's locked name, and AGENTS.md reserves
  `--write-locks` for a deliberate dependency issue, so `RenderTypeTextures` finds the three members by their
  intermediary names through Fabric's mapping resolver and checks their shapes. If they cannot be found or read, it
  answers empty and the passenger fades. `RenderTypeTexturesTest` holds the development names to that shape.
- **The cycle event's look** (`transporter_cycle` VERSION 3). Every event carries STANDARD, EMERGENCY or INVOLUNTARY
  (`Look.of(TransportOperationKind)`) and the commit tick. The client maps an involuntary sequence onto the standard
  table with `TransportEffectTimeline.standardTick`: stages 1 to 3 stretch over the warning and the tail keeps its
  spacing, so nobody is hidden before the commit and every cue still sounds once. An involuntary beam is tinted
  red-violet with broken rings and ribbons. An emergency one pulses amber twice a second. The colour-safe palette
  swaps those hues, and the shape and pulse carry the meaning either way.
- **The beam** (plan section 14.3). `TransportEffects` draws, for the 16 nearest transports:
  - a 16-segment column with its two silhouette edges;
  - six helical ribbons of 24 quads, rising from tick 6 and turning half a turn a second (still under reduced motion);
  - a floor ring that expands over the precharge;
  - an anchor disc at the destination, with the commit's pulse.

  Pooled `voidcraft:transporter_mote` and `transporter_spark` particles (`TransporterBeamParticle`; at most 64 a
  transport and 512 in all) read their slot every tick, so they ride a moving deck. Their sprites come from
  `scripts/render-transporter-particles.py` (`checkTransporterEffects` checks both scripts).
- **Settings** (plan section 14.6). A Transporter page in the Voidcraft menu (`TransporterVisualSettings`,
  `config/voidcraft-transporter-client.json`) holds:
  - intensity: Full; Reduced (0.6 brightness, three ribbons); Minimal (the fade, no ribbons);
  - reduced flashes and reduced motion, either one merged with the accessibility page's;
  - particle density: 100, 50 or 20%;
  - the first-person effect on or off;
  - the colour-safe palette.
- **Equipment animation** (plan sections 5.2 to 5.6). `TransportOperations.looksOf` gives each part a motion:
  - the core, pads, emitters and buffers of an installation move with its stage: SCANNING while locking, CHARGING
    while locked, BEAMING from ENERGIZE to the commit, SETTLING after it;
  - a chosen destination pad is TARGETED, or OBSTRUCTED after a pad-occupied refusal;
  - the core also shows its capacitor in quarters.

  `TransporterConditionProjection` writes these as the `motion` and `charge` block states beside `condition`, within
  its 16 writes a ship a tick. A block entity on the core, pad, brig receiver, emitter and buffer holds nothing and
  saves nothing; it exists so `TransporterEquipmentRenderer` can draw, from those states and the game time, in the
  ship's own frame:
  - the core's column filling with the capacitor, its turning coil and its green, amber, white-cyan or red lens;
  - the pad's six petals chasing, lit or pulsing amber, and the ring it sends up;
  - the emitter's eight turning vanes and its downward cone;
  - the buffer's motes.

  `TransporterEquipmentAnimation` is the pure rule. A block placed before these parts had block entities gets one the
  first time its look is written. `condition`, `motion` and `charge` are now `CopiedBlockState` runtime projections:
  before this change a ship copy carried a transporter's lit or dark look onto the new ship.
- **The console's aperture ring.** It is dim for a console nobody holds, lit in a session, brighter while an
  operation runs, and red after a refusal nothing has followed (`transporter_projection` VERSION 3's `fault`). An
  outsider is never shown the fault. The console model is the recoloured Operations console (Amendment 3), with no key
  banks of its own, so the plan's lit key banks are its screen's readout and not a separate drawing.
- **Sound** (plan sections 15.1 and 15.2). Four cues join the nine:
  - `transporter_charge`, `transporter_core_hum` and `transporter_sensor_scan`, seamless 2 s loops built as
    `tractor_loop` is;
  - `transporter_equipment_failure`, a 0.6 s spark.

  Each core's client ticker reports it. `TransporterLoopController` gives it one loop: the hum while idle, the scan
  while locking, and the charge while locked and beaming, swelling with the capacitor. The nearest four sound, at the
  core's place in the world. A part whose look turns damaged, or dark from damaged, sparks once; a part seen for the
  first time is silent. `python3 scripts/render-transporter-sounds.py --only <names>` writes only the cues named. The
  plan places the scan at the console; it sounds at the core, the installation's one loop.
- **Not yet, and not claimed** (they follow as PR-D2):
  - plan 6.4's primary Physical technique: the sprite-wrapped greedy quads, fresnel, scanline, dither, bloom,
    ambient occlusion and baked model geometry;
  - the contact appearance shell on `voidcraft:hull_appearance`, with orientation at DEEP, and the life-sign markers
    drawn on it;
  - Technical mode's shield-path line, damage and system markers, scan sweep and scale bar;
  - the inhibitor's wall ripple;
  - every real-client capture of plan section 14.8.
- **Proof in process:**
  - `TransportEffectTimelineTest`: the stretch, ribbons, ring, anchor, pulse and dissolve;
  - `TransportCycleEventTest` and `TransportCycleBroadcasterTest`: the look and the late commit;
  - `TransporterInvoluntaryIntegrationTest`: the cycle is told INVOLUNTARY 64;
  - `TransporterSameShipIntegrationTest`'s `partsMoveWithTheStage`;
  - `TransporterEquipmentAnimationTest`, `TransporterLoopControllerTest` and `TransporterVisualSettingsTest`;
  - `RenderTypeTexturesTest` and `TransporterProjectionViewTest`'s fault;
  - `CopiedBlockStateTest`, which now classifies the transporter states;
  - `ClientAssetCompletenessTest`, which covers the four new cues.

## Amendment 18 (2026-11-07, phases T7, T8 and T11's visuals, [#577](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/577), [#578](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/578), [#581](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/581))

- **Shield-path line** (plan section 6.5). `ShieldPathEvaluator.verdict` names the source's exit face and the
  destination's entry face a chosen beam crosses. It judges each open or blocked by the same rule `blocked` applies
  (raised, or windowed for a hostile pair). `TransportOperations.pathOf` gives it at this tick's frames and windows,
  and `transporter_view` VERSION 6 carries it (`ShieldPath`, with `onTarget` when the hologram draws the friendly
  destination). In Technical and Cutaway modes the console draws the line from the source pad to its exit face, or
  from the destination's entry face to the chosen marker. An open face is green and whole; a blocked one is red,
  dashed and pulsing (steady under reduced motion), and the face's mark is a ring or a cross, so the meaning never
  rests on colour alone. The client never works the path out from its own shield data. What it tells of a hostile
  destination's entry face is what energizing would tell the operator anyway.
- **Scan sweep and scale bar.** While a lock is LOCKING, or a scan has not yet settled into tracking, a plane sweeps
  back and forth along the drawn ship's longest axis at 0.5 Hz. It stands mid-ship under reduced motion and is gone
  once the lock is stable. A scale bar takes the longest of 1, 2, 5 ... 500 m that fits 80 px.
  `TransporterHoloOverlays` is the pure placement.
- **Damage and system markers.** The hologram's Technical mode already draws the Captain's systems feed (hull
  damage, components, reactors and breaches; ADR-0061) where it has one. A seat of the TRANSPORTER domain is now sent
  its own ship's feed, as a COMMAND seat is: `BridgeReadoutCoordinator.Observer.transporterPermitted`, read by
  `ShipSystemsCoordinator`. It is crew information about the operator's own ship, the same entitlement plan section
  6.6 gives own-ship geometry. `ShipSystemsCoordinatorTest.aTransporterSeatReceives` proves that only that grant
  widens it.
- **The inhibitor's wall ripple** (plan section 5.8). `InhibitorFields.activeIn(ship, room)` gives the strongest
  working inhibitor's mode over a room. `InhibitorFieldNotices` checks every 10 ticks where each player stands
  (`ShipOccupancy`) and tells them, on the new `voidcraft:inhibitor_field` and only on a change, the field's mode or
  none. It names no room and no inhibitor. `InhibitorRippleClient` then finds that room's walls from the client's own
  blocks of the ship the player stands aboard: it walks the reachable air (at most 2,000 cells and 600 faces, once a
  second) and draws `InhibitorRipple`'s hexagonal lattice on them in the ship's frame, with a ring moving outward
  from the player. HOSTILE ONLY is blue and LOCKDOWN red, the colour-safe palette swaps those hues, and there is no
  ring under reduced motion. The walk can reach past an open door: the ripple is what the player can see, not the
  room's exact boundary.
- **Not yet, and not claimed** (they follow as PR-D3 and PR-D4):
  - the contact appearance shell on `voidcraft:hull_appearance`, its orientation at DEEP and the life-sign markers
    on it;
  - plan 6.4's primary Physical technique;
  - every real-client capture.
- **Proof in process:**
  - `TransporterShipToShipIntegrationTest.shieldPathVerdict`: clear, raised, windowed, and windowed for a foe;
  - `TransporterConsoleViewTest.shieldPath`;
  - `TransporterHoloOverlaysTest`;
  - `ShipSystemsCoordinatorTest.aTransporterSeatReceives`;
  - `InhibitorFieldsTest.modes`' `activeIn` cases;
  - `InhibitorRippleTest`.

## Amendment 19 (2026-11-07, phase T7's contact geometry and T10's life signs on it, [#577](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/577), [#580](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/580))

ADR-0154 D3 and decisions D-03 and D-04 were approved with the plan. This builds them.

- **The shell.** `AppearanceMaterial` reads a block's coarse class from its id: hull, armour, glass, light, engine,
  weapon, sensor or other. A DEEP shell may name a block by its id only for the first five, ADR-0154's allow-list; a
  weapon's or a sensor's id would say more than its shape does.
- **The grid.** `AppearanceShellGrid` folds a hull's sections into one material a cell, keeping the most prominent:
  - DEEP is one block a cell, up to 256 cells a side;
  - BETTER is up to 64 cells a side, as classes;
  - both stay within four million cells.

  It keeps only the cells a flood from outside reaches, so no interior is ever in a shell.
- **Building and sending.** `AppearanceShellService` builds a hull's shells on demand, as the silhouette service
  does: 16 sections a tick across every hull, at most 8 hulls, forgotten after 30 s. `HullAppearanceShell` is the
  wire form: an origin, a palette and run-length cells, in 16 KiB chunks, at most 64. The new
  `voidcraft:hull_appearance` carries it to a seated Transporter operator only, once per ship, revision and tier. The
  pacing is one chunk a tick to a player and eight a tick across the server.
- **Who sees what.** The ship is the hostile one the installation has chosen, or the one it scans; a friendly ship is
  drawn from client blocks as before. The tier is what the operator's ship knows her at
  (`FabricPersonnelSensing.deepest`), and nothing is sent below BETTER.
- **Attitude (D-04).** `transporter_view` VERSION 7 carries her attitude only at DEEP while the installation's lock
  on her holds (LOCKED or any later stage still under way) or a fire-control seat of the ship holds a LOCKED target
  lock on her. `ContactAppearance` is the pure rule. The attitude rides the view, not the shell, because it changes
  every tick.
- **Drawing.** The client assembles a shell only once every chunk has arrived, keeps four, and forgets them on a
  disconnect or a level change. The focused view draws it in the hologram's place through `PhysicalHologram`'s own
  faces, textures and light: one cell as one block, the named block at DEEP, and a class stand-in otherwise (light
  grey concrete for hull, sea lantern for light, and so on). The camera and her heading turn it. The scan's life-sign
  tracks are drawn on it where they were measured: a dot, dimmer with age, a cross once lost, and a ring for a held
  pattern lock. Only tracks the server sent, in rooms it disclosed, are drawn. No client block of a hostile hull is
  ever drawn.
- **Interpretations recorded.**
  - The in-world projection over the console still shows the console's own ship for a hostile target. Only the
    operator's focused view draws the shell, so a bystander in the room is shown nothing of her.
  - A coarse cell's stand-in block is a presentation choice, not a disclosed fact.
  - "Orientation" is drawn as her heading about the vertical. Her full attitude is carried on the wire.
- **Not yet, and not claimed:** plan 6.4's primary Physical technique (PR-D4), and every real-client capture. That
  includes the plan's interior-pixel check, which must confirm on a real client that no contact interior is drawn.
- **Proof in process:**
  - `AppearanceShellGridTest`: the exterior only, ids and classes, the budget;
  - `HullAppearanceShellTest`: a Bastion-sized shell chunked and joined, and the disclosure rules of the form;
  - `AppearanceShellServiceTest`: a real fake-world hull, on demand, within budget, forgotten;
  - `ContactAppearanceTest`: shells by tier, and the attitude's locks;
  - `HullAppearanceClientTest`: assembled only once whole, and replaced by a newer revision;
  - `TransporterConsoleViewTest`: the attitude.

## Amendment 20 (2026-11-07, phase T7's primary Physical technique, [#577](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/577))

Plan section 6.4's primary technique is built. Amendment 7's per-cell path stays as the fallback that section 6.10
names.

- **Which path.** The primary path draws while three things hold: the core shader
  `voidcraft:transporter_hologram_physical` loaded, no Iris shader pack is active (`SpaceVisualSettings`), and
  nothing has failed this session. The shader is registered inside its own guard (`PhysicalShaders`). A load
  failure, or an error while drawing, logs once on `voidcraft/transporter` and leaves the session on the fallback.
  A mesh built for one path is rebuilt when the path changes. A resource reload drops every mesh, which is then
  rebuilt lazily.
- **Classification (step 1).** Each block is classified once, on the render thread:
  - see-through when vanilla draws it translucent;
  - a model block when its shape is not a full cube or its baked model has quads that cull against no face;
  - emissive when it gives off light.

  At LOD 0, the faces behind a model block show, since a model block does not fill its cell.
- **Cubes (step 2).**
  - `GreedyFaces` merges the faces into rectangles of one appearance on one plane.
  - `PhysicalQuadGeometry` gives each corner its position and a local texture position in blocks.
  - The vertex is `NEW_ENTITY`. UV1 and UV2 carry the face sprite's least atlas corner and its size, as shorts
    scaled by 32,767.
  - The shader computes `spriteMin + fract(local) * spriteSize`, so a 40-block run of plate is one quad that tiles
    the plate's texture once a block. It samples with `textureGrad` on the unwrapped position, so the seam between
    two blocks picks no coarser mip level.
- **Model blocks (step 3).** A model block is drawn from its baked quads, placed in its cell, through the same
  shader. Each ship is capped at 20,000 model quads. Past the cap, a model block is drawn as its box with its face's
  sprite.
- **Light (step 4).** `HologramLight` gives each face Lambert light from a key light 40 degrees above the bow-port
  quarter, a cool fill from below and an ambient of 0.35. At LOD 0 that is multiplied by the vanilla ambient
  occlusion rule, baked per corner by `GreedyFaces`. A face with any occluded corner is never merged, so its shading
  stays exact. Light-emitting blocks are drawn unlit.
- **Passes (steps 5 and 6).**
  - An opaque pass is drawn first.
  - A see-through pass follows, writing no depth.
  - In the focused view only, an additive glow pass draws the light-emitting faces again: two texture taps a texel
    apart, at 0.55.
- **Finish (step 7).**
  - A fresnel rim of strength 0.55.
  - A scanline that climbs the hull every 4 s. It stops under reduced motion.
  - A projection dither at the silhouette, where the surface turns edge-on.
  - In the world projection only, a soft additive cone from the aperture widening to the miniature.
- **Graphics settings.** Under Fast graphics, the level of detail is at least 1, see-through blocks are drawn solid
  in the opaque pass, and no glow is drawn. Both paths keep `MAX_FACES` and the shared, reused builder. The primary
  path writes its three passes in turn, 12,000 faces or model quads a frame, and keeps the old mesh on screen until
  all three are uploaded.
- **Interpretations recorded.**
  - "Two-tap glow" is read as two texture taps in the glow pass, not a blur of a separate target.
  - The see-through pass is not sorted by region centre each frame. It is drawn after the opaque pass without
    writing depth, which keeps a window's tint whatever its order.
  - Fast graphics' "no glass pass" is read as glass drawn solid, not left out, so a hull has no holes.
- **Not yet, and not claimed:**
  - the plan's X-01 measurements under vanilla, Sodium and Iris;
  - the Endeavour recognizability review;
  - every real-client capture.

  These need a GPU and a real client (PR-G and the hardware issue).
- **Proof in process:**
  - `GreedyFacesTest`: merging, occlusion, model blocks never merged, and faces behind them;
  - `PhysicalQuadGeometryTest`: corners, upright and unmirrored textures, coarse cells, the encodings;
  - `HologramLightTest`;
  - `PhysicalShaderResourceTest`: the shader's attributes against `NEW_ENTITY`, its uniforms, and no fixed blend.

## Amendment 21 (2026-11-07, phase T15's space deployment, [#585](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/585))

Plan section 8's mode 6, ship-to-space deployment for suited players, is built. Stations (mode 5) and the transport
beacon follow in their own amendments.

- **The destination.** A new station command, `transporter.select_deployment`
  (`CommandPayload.TransporterDeployPayload`), chooses open space beside the ship for the passengers on the
  installation's pads. The passenger on the chosen source pad goes first, then one from each other pad in service, as
  a pad transport takes them. The console's SPACE row presses it (`BUTTON_DEPLOY`, 155).
- **Where they go.** `SpaceDeployment` gives the candidate places, 4, 8 or 12 m outside the hull's box in her own
  model space:
  - first the four sides, nearest the source pad first, at the pad's height;
  - then above her;
  - then below her, where a passenger's head clears the keel.

  Several passengers stand 2 m apart across the side. The first set whose every place is open space is taken. Open
  space is the involuntary exterior slot's test: two loaded air cells, and no ship reaching them.
- **Offered only when safe.** The SPACE key is lit only when all of these hold:
  - the ship is in `voidcraft:space` (elsewhere, open space beside her would be a fall: the new fault
    `NOT_IN_SPACE`);
  - someone stands on the pads;
  - every one of them wears a sealed suit and helmet (`SpaceSuitRegistrations.isSealed`), or the key shows amber
    SUIT REQUIRED and the command is refused `VACUUM_UNSUITED`;
  - a place is open, or the key shows NO SLOT and the command is refused `DESTINATION_UNSAFE`.

  The suits, the open space, the passengers on their pads, range, the buffer rule, the source room's inhibitor and the
  ship's own shields (`blockedIntoOpenSpace`) are checked again at ENERGIZE and at the commit. A passenger who took the
  suit off in between stays aboard, and the operation is cancelled.
- **The lock.** The source pad's slot to the first open place, the ship's spin, and the hardware. No emitter stands
  over open space, so the beam lands without one, as on a landing site.
- **The arrival.** Each passenger arrives moving as her deck moves at that point (`v + ω × r`), so they stay beside
  her rather than being left behind a moving ship. The journal names the place as a world anchor. Survival there is the
  space suit's rules, as everywhere else in vacuum. A deployed crew member comes home by recall or remote beam-up with
  a paired communicator (Amendment 8).
- **The view.** `transporter_view` VERSION 8 carries `Deployment(chosen, offer)`. The sequence card reads "TO: open
  space beside her".
- **Interpretations recorded.**
  - A deployment needs no vacuum acknowledgement. Its destination is vacuum by definition, and the sealed-suit rule is
    the safety the plan names for it.
  - Inheriting the deck's velocity is a choice the plan does not state.
  - Deployment is offered only in the space dimension.
- **Not yet, and not claimed:** the real-client deployment and recall that T15 lists. That needs a real client (PR-G
  and the hardware issue).
- **Proof in process:**
  - `SpaceDeploymentTest`: the sides and their order, the distances, the spacing, below her keel;
  - `TransporterSpaceDeploymentIntegrationTest`, through the real discovery, power and allocation:
    - one suited passenger out exactly once;
    - suits enforced at selection and at the commit;
    - not offered out of space or with nobody on the pads;
    - a crowded side passed over, and nothing open;
    - a pad choice replacing it.

## Amendment 22 (2026-11-07, phase T15's stations, [#585](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/585))

Plan section 8's mode 5, ship-to-station, is built for the space content's block-built stations and derelicts
(ADR-0109).

- **What may be chosen.** `TransportStations` is the port: the stations and derelicts within the installation's reach
  (`SpaceRuntime.structuresNear`, centres within the core's effective range, the eight nearest), and the world cells a
  landing stands on, read without loading a chunk. `FabricTransportStations` implements it from the space content and
  the server level, and answers nothing outside `voidcraft:space`.
- **Choosing a station realizes it.** The new command `transporter.select_station`
  (`CommandPayload.TransporterStationPayload`; the console's STATIONS tab, keys 122 to 129) chooses one. A station
  chosen without a site is held realized: the new activation cause **`TRANSPORT_DESTINATION`**
  (`ActivationManager.demandDestination`) makes it wanted as a hull in range would. Its demand is renewed each tick
  while it stays chosen, counted on the content's own clock. Let go, it passes into its grace.
- **Its sites.** Once it is built and its chunks resident (`ActivationManager.ready`), `StationSiteCatalog` scans its
  world blocks:
  - floors with two clear cells above, on a two-block grid inside its sphere;
  - read top down, column by column, within 4,096 reads a tick on the pipeline's clock;
  - the 32 nearest its centre kept, 3 m apart;
  - scanned again every 10 s while asked about, and forgotten 30 s after.

  Nothing is read while the station is unbuilt.
- **Choosing a site** (keys 56 to 87) is refused `TARGET_NOT_READY` while the station is unbuilt or uncatalogued. As on
  a ship, it is offered:
  - RED when blocked (`DESTINATION_UNSAFE`) or occupied (`DESTINATION_OCCUPIED`);
  - AMBER for vacuum, which in space it always is, and only once the operator acknowledges it (Amendment 16);
  - GREEN otherwise.
- **The transport.** One passenger, from the chosen source pad. At ENERGIZE and again at the commit, all of these are
  checked once more: the station still built, the site still clear, the acknowledgement, a sealed suit, range, the
  buffer rule, the source room's inhibitor, and the ship's own shields (`blockedIntoOpenSpace`). The passenger arrives
  at rest; a station does not move. The journal names the place as a world anchor.
- **The view.** `transporter_view` VERSION 9 carries `Stations(rows, sites, selectedSite)`:
  - each row is a name, a distance, READY or not, and chosen or not;
  - each site is its offset from the centre and its colour and reasons.

  The sequence card reads "TO: <station>, site n".
- **Coming back** is the communicator's recall or remote beam-up (Amendment 8), which already reaches a holder
  anywhere in the dimension.
- **Interpretations recorded.**
  - A station is listed when its centre is within the core's reach.
  - Its sites are the 32 nearest its centre, so a large station offers its core first.
  - The transport beacon (plan section 5.9), which Amendment 15 moved here, is its own change (PR-E3).
- **Not yet, and not claimed:** the real-client beam to the Cradle's station and back, which T15 lists (PR-G and the
  hardware issue).
- **Proof in process:**
  - `StationSiteCatalogTest`: a deck's sites, ordered, apart, no reads before the station is built, headroom,
    forgetting, the budget;
  - `ActivationManagerTest$TransportDestination`: held while chosen with nobody near, a player outranking it, not
    ready while building;
  - `TransporterStationIntegrationTest`: realized, catalogued, acknowledged and landed once; not ready and out of
    reach; unsuited and blocked after ENERGIZE;
  - `TransporterConsoleViewTest`: versions 8 and 9.

## Amendment 23 (2026-11-07, the transport beacon of phases T9 and T15, [#579](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/579), [#585](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/585))

Plan section 5.9's `voidcraft:transport_beacon` is built, with decision D-21's world beacons.

- **The owner's decisions (2026-11-07).**
  - A world beacon belongs to the ship its placer crews, and is offered to that ship and to every ship
    `TransportAffiliation` calls her friend, never to a hostile. One placed by a player who crews no ship is offered
    to whichever ship its placer crews.
  - Extraction takes a friendly crew member standing on it without asking: standing on your own side's beacon is the
    asking.
  - Only a ship's beacon recharges. A world beacon runs on its cell and goes OFFLINE, and its item keeps the cell.
- **The block.** A horizontally facing block with a tripod and a turning head, placed only with the two cells over it
  free, chirping on placement (the console's activation cue, pitched up), crafted from a lightning rod, two copper
  ingots, a redstone dust and two iron ingots. Its item carries its cell (`cell_milli`); a crafted one is full.
- **On a ship** it is her component (`voidcraft:transporter/beacon`, capability `BEACON_SIGNAL`, a powered type,
  discovered as any horizontal transporter part). It is one of her landing sites, the cell over it, so the console lands
  on it under her rules: friendly, or boarding with Amendment 9's rules. Its cell (`BeaconRatings.CELL_MILLI`,
  4,000,000 mW·t) drains 333 mW·t a tick while it transmits. Below full it asks her power for 20 W
  (`TransporterSystem.declareBeacons`) and fills by what is served. A beacon off her network only drains. Broken, it
  is gone with its component.
- **Anywhere else** it is a world beacon (`TransportBeacons.placeWorld`, at most 256): dimension, cell, owner, placer
  and cell, drained by `tickWorld`. A full cell transmits for 12,000 ticks (ten minutes). It is LOW CELL in its last
  fifth and OFFLINE when empty, and a version bump marks running dry as a change worth saving.
- **States.** TRANSMITTING, LOW CELL, OFFLINE and DAMAGED (`BeaconState`). Only the first two may be beamed to or from;
  otherwise `BEACON_OFFLINE`. The server writes each beacon's look onto its `signal` block state
  (`BeaconSignalProjection`): every 10 ticks, at most 16 writes, never into an unloaded chunk, and on a ship as a
  projected-state mutation that discovery does not mistake for a structural change (`CopiedBlockState` does not copy
  it).
- **The console.**
  - `transporter_view` VERSION 10 carries up to five beacons in reach, nearest first: label, distance, cell, state,
    whether on a ship, and whether chosen.
  - The BEACONS tab chooses one (keys 130 to 134, `transporter.select_beacon`, `CommandPayload.TransporterBeaconPayload`).
  - EXTRACT (135 to 139, `transporter.extract_beacon`) beams up the one person standing on it as a remote beam-up
    (Amendment 8's machinery). It works only if they crew this ship or the beacon's owner (`NOT_AUTHORIZED`
    otherwise), and only when nobody else stands there (`PAD_OBSTRUCTED`).
  - A world beacon is landed on under Amendment 22's station rules: clear cells, the vacuum acknowledgement and a
    sealed suit in space, range, and the source room's inhibitor.
- **The buffer.** A beacon transport is one of plan section 5.5's advanced operations: without a pattern buffer in
  service it is `BUFFER_REQUIRED` at the choice, at ENERGIZE (the buffer may be gone since), and for an extraction.
- **Saved.** `<world>/voidcraft/transporter/beacons.dat` (`FileBeaconStore`):
  - a version line, then one `W` line for each world beacon and one `S` line for each ship beacon's cell;
  - written whole to a temporary file, forced and moved over, every 30 s when changed and at a stop;
  - a file this version cannot read is set aside as `.unreadable`, and the beacons start empty.
- **Interpretations recorded.**
  - The plan's 4,000 W·t store is 4,000,000 mW·t, so "about 10 minutes unpowered" is exactly ten at 333 mW·t a tick.
  - Its 20 W charge is this amendment's: the plan names none.
  - Its "2 hits → INOPERATIVE" is the component damage every transporter part has; nothing beacon-specific was added.
  - The plan's "utility tab": the beacon is in Voidcraft's own creative tab, as every transporter part is; no vanilla
    tab lists transporter parts.
  - Amendment 8 gave the communicator's recall and remote beam-up no buffer rule, though plan section 5.5 lists
    communicator transports among the advanced operations. That is left as built, and asked of the owner.
- **Not yet, and not claimed:** a real-client beam to and extraction from a beacon (PR-G and the hardware issue).
- **Proof in process:**
  - `TransportBeaconsTest`: registration and removal, sharing and ownership, depletion and no recharge, save and the
    cap;
  - `TransporterBeaconIntegrationTest`, through real discovery, power topology and allocation:
    - a ship's beacon is offered and landed on;
    - it charges only on her network, and is gone when broken;
    - extraction takes crew and never a stranger;
    - a world beacon is landed on under the station rules, then offered OFFLINE and refused;
    - no buffer, or a buffer lost after the lock, refuses it, and the guard is shown to matter by a run without it;
  - `FileBeaconStoreTest`: round trip, an unreadable file and a newer version;
  - `TransporterConsoleViewTest`: versions 9 and 10;
  - `TransporterButtonWireTest`: every named key is accepted.

## Amendment 24 (2026-11-07, the owner's playtest: destination ships, [#574](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/574), [#576](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/576))

The owner's playtest found three faults:
- the Transporter console offered a ship Tactical did not show;
- a destination ship needed transporter pads of her own;
- the hologram's SHIPS tab was a label and nothing more.

- **The root cause.** `TransporterConsoleSource.targets()` walked every live ship in the directory within the core's
  reach (Amendment 4), and asked nothing of the sensors. Tactical's picture is projected from the sensor ledger. The
  two disagreed whenever a ship was in transporter reach but not in her sensors' picture: behind her search arrays,
  beyond their range, unpowered arrays, or nobody seated.
- **The fix.** The console offers her own ship, then every ship her crew's sensors hold
  (`CrewSensorPicture`, every seat aboard her, the same ledger Tactical's picture is projected from). They come nearest
  first, at most eight in all (`TransportDestinationShips`), and nothing the engine knows of but her sensors do not.
- **Offered is not choosable.** Each ship row carries why it cannot be chosen:
  - out of reach: `OUT_OF_RANGE`;
  - hostile without the boarding rules: `NOT_AUTHORIZED`;
  - only a stale memory: `NO_TRACK`;
  - a friendly ship whose landing is not known yet: `TARGET_NOT_READY`.

  The console shows the reason under the row and sends nothing for it.
- **No pad needed.** A friendly ship is chosen on her first pad in service, whether or not a core binds it. With none,
  she is chosen at her first landing site (Amendment 7's catalog), and the hologram's markers choose another. The pad
  requirement was the console's alone: `select_site` already landed anywhere the catalog offered.
- **The view.** `transporter_view` VERSION 11 carries up to eight `ShipRow`s, never a ship's key. Each row has:
  - the bearing from her ship (exact when her position is disclosed, else the middle and width of the disclosed
    sector);
  - the distance in metres when the position is disclosed, else the range band;
  - OWN, FRIENDLY or HOSTILE, and whether it is chosen;
  - the reason it cannot be chosen.

  Nothing is disclosed past what `ContactProjector` would tell that seat: at a detection's tier that is a sector and a
  band.
- **The console.** SHIPS is the left card's first tab, and the one it opens on. Row `n` is key `40 + n` (40 to 47),
  and the hologram card's SHIPS label opens the tab.
- **Return fire, examined.** Return fire answers only contacts its own seat's sensors hold (ADR-0106). A crew member
  who takes Tactical from it holds the same contacts, because crew knowledge is shared and roles see the same returns
  (`EngageAllIntegrationTest.aCrewMemberWhoTakesTacticalFromReturnFireHoldsTheShipItWasAnswering`). Nothing in the
  server's picture differs between the two. What a player does not see is the automation's seat itself: a server seat's
  picture is never sent to a screen (ADR-0096). The owner is asked for the case they saw.
- **Proof in process:**
  - `TransportDestinationShipsTest`: only what her sensors hold; no pads needed; each reason; order, one row a ship,
    and the cap;
  - `TransporterSensedShipsIntegrationTest`, through the real sweep, ledger, discovery and power:
    - with nobody seated, only her own ship, though a padded friend is live and in reach;
    - seated, all three contacts, nearest first;
    - a row for a pad, a row for a site, and a row refused with its reason;
  - `TransporterConsoleViewTest`: version 11, and the whole view full within 6,144 bytes.
- **Not yet, and not claimed:** the tab in a real client (PR-G and the hardware issue).

## Amendment 25 (2026-11-07, phase T13's remaining tools, [#583](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/583))

Plan section 17.2's `transporter_targets` is built, and the ship computer can now choose any destination its console
can. Before this amendment it could pair two pads of its own ship and nothing else.

- **`transporter_targets`** (READ, TRANSPORTER) lists the console's view of the ship's first installation as tokens
  with labels (`TransporterTargetTokens`):
  - `ship n`: Amendment 24's ships, by bearing and distance or by sector and band;
  - `marker n`: the chosen ship's landing sites, by room and colour;
  - `station n` and `site n`: stations and the chosen station's sites;
  - `beacon n`: beacons.

  Each entry carries why it cannot be chosen when it cannot. Never a coordinate or a ship's key.
- **`transporter_choose`** (ACTION, TRANSPORTER) takes a token and presses the console key that row is, at the first
  installation (`TransporterConsoles.Source.computerPress`, anchored on that installation's core). So the computer
  can choose only what the console offers, and is refused in the same words:
  - an unknown token names `transporter_targets`;
  - an unavailable row gives its reason;
  - a key that does nothing now says so.
- **Proof in process:**
  - `TransporterTargetTokensTest`: every kind of row, its label, its reason, its key; nothing for a token the view
    lacks.
  - `LumenTransporterToolsTest`: the row's own key pressed, the hostile row refused with its reason, an unknown token
    refused, nothing pressed for either.
  - `TransporterSensedShipsIntegrationTest`: the computer's view is the console's. Its `ship 2` key goes through the
    station pipeline and the operation locks on the padded ship. That rig moves nobody, since it has no players.
- The scenario harness's transport operations now hold the rig's live ships, as production's always did, so another
  ship can be a destination there.
- **Not yet, and not claimed:**
  - the `lumenLiveEval` order "beam me over to the Strake's pad", which needs a model key;
  - the `verification/lumen-live` transporter beat (PR-G and the hardware issue);
  - the plan's in-process recall of a crew member by Lumen through a real computer seat.

  The seat machinery and its consent rules are `TransporterRecallIntegrationTest`'s; the tool around them is
  `LumenTransporterToolsTest`'s.

## Amendment 26 (2026-11-07, found by the real-client transporter tour, [#574](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/574))

`verification/transporter-tour/capture.sh` found a ship-to-ship lock that stayed LOCKING with no fault. The Strake was
chosen 180 m out, on the Endeavour's LIGHT core, and the lock sat at 0.53.

- **The cause.** The locks on another ship, on open space and on a station or beacon scored `rangeFactor` against the
  core's effective reach (`LockQualityMath.effectiveRange`), not against its nominal range as plan section 10.5 says
  and the recall's lock already did. The effective reach is where that factor has already fallen to 0.75, so range
  was counted twice.
- **The fix.** All three locks now score range against the nominal range. A pad with an emitter is stable out to the
  effective reach, as section 10.5 states.
- **Landing sites.** A landing site, open space, a station's site and a beacon have no emitter over them
  (`NO_EMITTER_FACTOR`, 0.85), so their locks are stable only nearer in: about 124 m for LIGHT, 500 m for STANDARD and
  1,990 m for CAPITAL, or 145, 580 and 2,315 m with a pattern buffer. Between that and the reach the lock is unstable,
  and ENERGIZE waits, as section 10.5 intends.
- **The console says why.** While a lock under 75% holds at LOCKING, the console's next-step line says so: "the lock is
  under 75%: close the range, or land on a pad" (Amendment 27's workflow guide).
- **Proof.** `TransporterSensedShipsIntegrationTest.aSiteWellInsideReachLocksStable` lands on a bare ship's site 130 m
  out with a LIGHT core and buffer. That lock reaches LOCKED at 0.77, where before this fix it held at about 0.69. The
  tour now spawns the Strake nearer and clicks the nearest green landing marker.

## Amendment 27 (2026-11-07, the owner's playtest: the destination workflow, [#576](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/576))

The owner asked for a clear workflow: detect, select, inspect, choose, give the reason, lock, energize.

- **The steps.** The console's title bar shows the step the operator is on, `STEP n/5`:
  1. WHERE TO
  2. LANDING
  3. LOCK
  4. ENERGIZE
  5. BEAMING
- **The next key.** The sequence card adds a line naming the next key that moves the transport on.
- **The guide (`TransporterWorkflow`).** It reads only the view the server sent and decides nothing. These are its
  hints:

  | Situation | Hint |
  |---|---|
  | Nothing held yet | her sensors must find a ship |
  | Ships held, none choosable | the SHIPS tab says why |
  | A ship can be chosen | click it on the SHIPS tab or on the ring |
  | A padless ship with no site chosen | choose a green landing marker |
  | A landing place is chosen | LOCK |
  | Locking on a lock under 75% | close the range, or land on a pad |
  | Locked | ENERGIZE, or ENERGIZE SELF and step onto the pad |
  | ENERGIZE SELF pressed | the countdown in seconds |
  | Under way | stay on the pad |
  | Offline or on standby | why, with no step shown |

- **A shield face in the way is named before ENERGIZE.** When the view's shield path crosses a face that is shut, the
  guide names it at LOCK and at ENERGIZE. The REQUEST WINDOW key is offered as soon as the path shows that, rather than
  only after ENERGIZE was refused by it. Pressing the key was always allowed; only when it is shown changed.
- **Amendment 26's line moved.** Its separate "Lock under 75%" line is folded into the guide.
- **Proof.**
  - `TransporterWorkflowTest` covers every step and hint. With the shut face's hint removed (seeded), it fails.
  - The real-client tour logs the guide at each beat, and its judge checks the order and the named shut face.

## Amendment 28 (2026-11-07, the final reviews' findings, [#574](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/574), [#579](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/579), [#585](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/585))

Two independent reviews of the whole transporter stack found these. Each is fixed here and re-run by its tests.

- **The SHIPS tab tells no more than the sensors do (Amendment 24).**
  - Every reason is decided from what the crew are told. OUT OF RANGE comes from the contact's disclosed position or,
    without one, the near edge of its disclosed range band. It never comes from the true distance, which told whether a
    contact known only by its band was inside reach.
  - A decoy is listed. Before, a contact whose key nothing resolves (`DecoyIdentity`) was dropped for want of a true
    distance, so a decoy was the one contact Tactical showed and the transporter did not.
  - A decoy is listed as a hostile contact, and boards under the rules of the real hostiles the crew hold.
  - **What remains.** The relation on a row (OWN, FRIENDLY, HOSTILE) is the crew's own affiliation, not a sensor field:
    the crew know their side.
  - **Proof.** `TransportDestinationShipsTest.reasonsFromDisclosureNotTruth` and `decoysAreListedLikeShips`.
- **A row key presses the row the operator saw.** The SHIPS, STATIONS and BEACONS keys used to name an index into a list
  rebuilt at the press. A contact closing or a beacon placed between the view and the press could reorder that list, so
  EXTRACT could beam up someone the operator had not chosen.
  - The console source now keeps, for each core, the keys of the rows its last view showed, and resolves a press
    against those.
  - The key a row names is then checked against what is offered now; one no longer offered is refused.
  - What is left is the one view in flight between the server and the screen.
- **A world beacon belongs to its placer's crew ship.** That is a ship they crew by her claim or their match side, before
  one open to everyone only because she is unclaimed (`TransportCrew.namedCrew`). Of those, it is the nearest to them.
  Before, it was the lowest-numbered ship the placer was crew of, which could be any open unclaimed ship.
- **A station or world beacon costs one landing's energy.** It used to cost one landing for each of the source's pads.
- **Clocks.** The beacons' saves and the views' and statuses' stamps use the simulation tick, which windows and countdowns
  keep (ADR-0059). Before, slow motion skewed them.
- **Appearance shells stop with the entitlement.** When the operator is no longer entitled to a shell, the chunks still
  queued are not sent. The client is told by an empty `voidcraft:hull_appearance` message to drop every shell it holds.
- **Smaller fixes.**
  - A seat left pending at a console that unloads before its next tick is left at the unload (`setRemoved`).
  - A broken ship beacon's cell is forgotten.
  - A broken world beacon's cell is remembered by dimension and position.
  - The inhibitor ripple's first walk no longer overflows.
  - Another ship's beacon is named "ANOTHER SHIP", never by her key.
- **The tick timer's scope is written down.** `TransporterTickTimer` counts the P3, P6, P7 and P8 calls only. The console
  views, the command ingest and the work after P8 are not in it.

## Amendment 29 (2027-01-02, the beam as light: what the client is given, [#1114](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1114))

The beam becomes a volume of light drawn by `TransporterLook` (the plan is
`docs/superpowers/plans/2027-01-02-transporter-beam-look.md`). This amendment records the logic half: what the server
sends, and what the client hands whoever draws the beam. The server's sequence is unchanged: 60 ticks, the commit at
32, the passenger hidden from 31 to 33.

- **Wire version 4.** Each end of a leg is an `End(at, deck)`. `at` is the feet in the world, as before. `deck`, for an
  end on a ship, is `Deck(ship, x, y, z)`: the engine's id for her, as every other packet names a ship, and the feet in
  her own model space, the coordinates her model-to-world transform takes. An end in the open world, or on a ship the
  engine has no id for, has no deck. Every event also says whether the passengers were moved (`committed`).
  - `MAX_BYTES` is 2,091: sixteen legs with both ends on decks. Decoding refuses another version, a number that is not
    finite, a deck for an end the leg does not name, a committed flag other than 0 or 1, and too many bytes.
  - **Disclosure (Amendment 12 still holds).** `seenFrom` drops an end a viewer is not near whole, its ship with it.
    `TransportCycleEventTest.theFarEndsShipIsNotTold` checks that neither the far end's place nor its ship's id is in
    the bytes that viewer is sent.
- **The clock holds at the commit.** `TransportRun` keeps one transport's clock. It starts at the server's sequence
  tick, runs with the client's ticks, is set again more than 3 ticks off, and does not run while the game is paused.
  Until the server reports the move it holds at the commit tick, fraction included, so a lagging server never has the
  passenger drawn arriving, or back at the source, before they moved. A client that first hears of a transport after
  its commit reads `committed` from that event; before version 4 it took such a transport for one still charging. A
  transport the server says nothing of for 100 ticks is dropped. An event's `committed` is taken before the clock is
  held, so a client first hearing of a transport at tick 33 to 35 is not pulled back to 32. A transport first heard of
  through anything but its START plays only the cues still to come (`lastCueTick` starts at the tick heard), never a
  burst of the ones already past.
- **Timeline by fractions; an abort only fades.** `TransportEffectTimeline`'s curves take the tick with its fraction
  and keep their whole-tick values. After an abort the source column, its ring, its ribbons, the dissolve, the anchor
  and the destination column keep the value they had at the cut and fall with `cutShare` (1 at the cut, a smoothstep to
  0 twelve ticks later). Before, an abort dropped the column and the body back at once and then, from tick 32, brought
  the column back at 0.80 and the ring at full. The plan names the source column, ring, ribbons and dissolve; the anchor
  and the destination column, which an abort used to drop to 0 at once, follow the same rule.
- **Scenes.** `TransportEffects.scenes(camera, partialTick)` answers one `TransportScene` a transport: the 16 nearest
  and of their stands the 24 nearest. `TransportRun.scene` builds every stand it can place (32 at most, sixteen legs)
  and only `nearest` cuts them, so a sixteen-passenger transport seen from its last pad keeps the stands beside the
  camera, not the first 24 built. An end with a deck is placed through `ClientShips.engine().renderShipToWorld`
  this frame and its up turned with her; on a ship `hides` keeps out of the frame it has no stand; whose ship this
  client does not hold it stands at `at`, moved smoothly between updates (`TransportEndTrack`, snapping past 16 m), with
  the world's up, and is left out once the server has been quiet for 10 ticks, so an unloaded ship leaves nothing in the
  air. `BeamDeck` reads, once a tick, up to 7 cells of the level's stored blocks over each end: an emitter facing down
  gives its lens (the cell's top less its plate), otherwise the first block with collision, otherwise 7 m. An end on a
  deck whose ship's blocks are here is searched in her own coordinates; every other end at the `at` the server last
  gave, never the smoothed place, so a frame finds the tick's search by the same key. `BeamDeck.Overhead` names the
  cell found, and `TransportEffects.beamAt(emitter)` says whether this tick's searches found that emitter: its cell as
  the level stores it, as a block entity's position is (a ship's own coordinates are hers alone). Asking for scenes
  changes nothing, so a viewscreen's pass may ask.
- **The body.** `Dissolve` is `(progress, leaving, seed, edge, scene, others)`, and `dissolveOf` answers for the whole
  time a transport carries the passenger, also while `progress` is 0, so light can gather on them before the dissolve.
  When two carry one passenger (an abort's fade and a new ENERGIZE on the same pad) `scene` is the one that has
  dissolved them further, so neither jumps, and `others` the rest, whose light falls on the body too; nearly always
  there are none, and then it is the shared empty list. The stand's up is in each scene, so `Dissolve` no longer
  repeats it. `hides` is unchanged.
- **The plain beam.** What was drawn before moves to `PlainTransportBeam`, drawn only while `TransporterLook.loaded()`
  is false, along each stand's own up. Its particles ride their stand, 64 alive for each passenger and 512 in all; the
  budget used to be 64 for each transport, shared by its passengers.
- **Proof.** `TransportCycleEventTest`, `TransportCycleBroadcasterTest`, `TransportEffectTimelineTest`
  (`anAbortOnlyFades`, `wholeTicksUnchanged`), `TransportEndTrackTest`, `TransportRunTest` (a commit, an abort, a late
  join, the held clock, quiet ends, the limits, an abort and a new transport on one passenger, a late joiner's cues,
  sixteen passengers seen from the last pad, first heard at 33 to 35, the other transports carrying one body),
  `BeamDeckTest` (with the cell found) and `PlainTransportBeamTest`. What the beam looks like is judged in a real client by `verification/transporter-beam/`.
