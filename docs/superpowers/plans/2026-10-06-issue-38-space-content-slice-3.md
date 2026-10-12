# Space Content Framework, Slice 3 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development
> (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use
> checkbox (`- [ ]`) syntax for tracking.

**Goal:** Hidden content is discovered per player and never reaches a player who has not found it. The ion-current
anomaly pushes weightless players at 0.3 m/s^2 inside a 96 m field. A vessel is a tracked reference to a ship that
already exists, shown in the sky within 20,000 m to everyone but the crew aboard it. Discoveries and bindings persist in
`space-objects.dat` schema 3, and two real clients on one server see different skies by what each has found.

**Architecture:** Pure code decides everything. `DiscoveryLedger` and `VesselRegistry` (domain) hold the durable pairs and
bindings under the one `RecordCap` the object state already obeys. `ContentInterest` takes a per-observer `Visibility`
(what that player discovered, which ship they are aboard) so the decision is made before projection; the projector's
coalescing key gains that player's visibility version, and a discovery is sent at once. `IonCurrent` is arithmetic in the
model; its push is applied from inside the crew life-support hook, after the drift check, through `WeightlessDriftCheck.accelerate`
so the check keeps policing the player instead of being blinded. `VesselPoses` reads a ship's place and extent through the Ship
API ports only.

**Tech Stack:** Java 17 (JDK 17 only), Gradle 8.12 with Fabric Loom 1.10.5, JUnit 5, Gson (platform modules only), Fabric API
0.92.6, Minecraft 1.20.1, Valkyrien Skies 2.4.11 behind the Ship API.

**Spec:** [`docs/decisions/0109-space-content-framework.md`](../../decisions/0109-space-content-framework.md), D1 (slice 3 row),
D9, D10, D11, D8 (schema 3), D12. Slices 1 and 2's plans and ledgers hold every convention inherited here. The follow-up that
consumes the tracked-vessel reference is Issue #414 (`docs/decisions/0111-production-vessel-spawning-from-content.md` in its own
worktree); the names it assumes are used where they cost nothing.

## Global Constraints

- **JDK 17 only.** `export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH` before every Gradle
  command. Inward modules are subprojects (`./gradlew :voidcraft-domain:test --tests '...'`); the six platform modules are source
  roots of the root project (`./gradlew :test --tests '...'`, never bare `test`). **Quote every `--tests` pattern** (zsh).
- **No new dependency, never `--write-locks`, `--refresh-dependencies` or `--write-verification-metadata`.**
- **Module edges (ADR-0002):** `model` uses nothing; `contract` uses `model`; `domain` uses `model`; `application` uses `model`,
  `contract`, `domain`; `persistence` and `replication` use `model`, `contract`, `domain`; `adapter-fabric` uses `model`, `contract`,
  `application` (**not** `domain`); `bootstrap` uses everything and **may not touch `net.minecraft.network`** (a chat or action-bar
  message is sent through an `adapter-fabric` helper). **Inward modules name only `java.*`** and their allowed modules, and compile
  with `-Werror -Xlint:all`.
- **Format (`checkFormat`):** 120 columns, no tabs, UTF-8, LF, no trailing whitespace, final newline. Run it often.
- **Enums written by ordinal are append-only** (`SpaceLod`, `CelestialKind`, `SkyAppearance`, `ContentClass`).
- **No placeholder constants, fields, causes or config keys.** Each class, kind, appearance, fault code and limit lands with the
  code that produces and reads it.
- **Approved values (provisional until slice 4 measures them, and every doc says so):** ion current **0.3 m/s^2**, **96 m** field,
  hidden until entered, discovered per player; vessel naked-eye range **20,000 m** by default (configurable with a hard ceiling,
  validated like the other caps; beyond it detection belongs to the sensor system, Issue #35). Slice 2's values are unchanged:
  player trigger 192 m, release 256 m, 10 s grace, hull trigger 320 m, 32 active objects (ceiling 64), 2,048 blocks a tick (ceiling
  4,096), 65,536 durable records (ceiling 262,144), 512 ticketed chunks (ceiling 2,048).
- **Server authority is the long-term invariant.** No client-to-server space channel is added; `SpaceChannelsAreClientboundOnlyTest`
  stays green. A client never dictates discovery, existence, coordinates, activation or an outcome, and **no coordinate reaches a
  client**: a vessel's direction and apparent size are derived on the server from the ship's authoritative frame and extent.
- **A refused value is reported, never clamped.** `CelestialKey.isReplicable` means printable ASCII. Operator text that reaches a log or
  a chat line goes through `LogText.safe`. Diagnostics never change what they report (`PlannedCells.quietly`).
- **Keep VS behind the Ship API.** A ship is read only through `ShipDirectory`, `ShipStatePort` and `ShipBlockPort`; nothing writes
  Valkyrien Skies state; hull effects of the ion current are deferred because hull forces go through the Ship API.
- **Vessels are never spawned in production here** (Issue #414). Do not edit `VISION.md` or `docs/GITHUB_PROJECT_PLAN.md`, and add no
  issue link to them. Never push, open a PR or file an issue. Commit locally; every commit message ends with
  `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>` and
  `Claude-Session: https://claude.ai/code/session_01Ujz9iwAjhrdDDcd1owo1aC` (pass the message with `git commit -F -`).
- **Gameplay values are rulings.** Anything the ADR does not rule on goes in the ADR and the guide and in the ledger as
  `Ruling: GAMEPLAY-VALUE ...`. Slice 2's code is the base; an edit to its behaviour is made only where slice 3 needs a hook and is
  ledgered as a `Ruling:`.

## Review Focus

Failure modes the spec implies that a happy path would not catch, most likely first. The task named owns the test.

1. **A hidden anomaly's entry on the wire to a player who has not discovered it.** Never, asserted on the *encoded bytes* a second
   observer is sent (the key's ASCII never appears), across a reconnect, a restart (the ledger restored), two players entering the
   field together (each discovers, each is told, a third is not), and a coalescing key that would otherwise hide a change. (Task 5,
   `SpaceSkyServiceDiscoveryTest.Wire`; Task 11.)
2. **A discovery swallowed.** It is sent on the tick it is made, not at the next refresh bucket, not after the 10-tick gap, and not
   held back by the byte budget even when the last sky drained it; the cost is bounded because each (player, object) pair is
   discovered once. (Task 5, `SkyProjectorTest.Discovery`.)
3. **The ion push applied wrongly.** Only to a weightless player who is touching nothing, exactly once per tick, as a `hurtMarked`
   server velocity after the drift check; never to a gravity-bound, spectator, creative or dead player; never to a player one metre
   outside the field; summed once for two fields; and the drift check is **not blinded by it** (a cheating client in the field is still
   rewound) and **not rewound for it** (an honest one never is, over 12,000 ticks). A velocity change that is not told to the check
   *is* rewound after three strikes in ten seconds, so the ordering and the flag are pinned both ways. (Task 7.)
4. **Packet timing moving the player.** The push drives the client from the server's own line, never from one tick's observed
   displacement, so a stalled or bunched movement packet cannot change the player's speed. (Task 7, `WeightlessPushTest.Bunching`.)
5. **The push direction depends on anything but the seed.** A pure, unit, horizontal vector, identical across runs and a restart,
   pinned by a golden value. (Task 1, `IonCurrentTest`.)
6. **The ship a player is aboard sent to them.** Never; and a vessel whose bounding sphere holds an observer who is not aboard is
   `SIMULATED`, never a glyph that covers the sky. (Task 4, `ContentInterestTest.Vessels`; Task 5.)
7. **A bound vessel's ship goes away.** Unloaded, destroyed, retired, moved to another dimension, outside the +/-6.5M m envelope or
   unbound: the entry is omitted, the binding is kept (except by an explicit unbind), nothing throws, and it returns when the ship
   does. (Task 3, `VesselRegistryTest`; Task 8, `VesselPosesTest`; Task 11.)
8. **The naked-eye boundary.** A ship 19,999 m away is told and one 20,001 m away is not; 20,000 m exactly is told; the range is a
   limit with a ceiling that falls back to its default with a warning. (Task 4, Task 2.)
9. **Schema 2 migrating to 3** with the pin and slice 2's object state intact and a hand-built schema 2 file as input; a corrupt file
   and a file of a newer schema (4) left byte for byte. (Task 6.)
10. **The durable cap with discoveries and bindings.** All three kinds of record count against `durable_state_records`; at the cap a new
    discovery is refused (`STATE_CAP`) and says so once, a new realization defers, a bind is refused, and nothing already recorded is
    lost; a file already past it is kept whole. (Task 3, Task 5.)
11. **Identity through LOD transitions.** One key and exactly one entry in every sky from afar to realized and back, for an asteroid, a
    station, a wreck, a vessel and an anomaly, with no duplicate and no gap. (Task 11.)
12. **No coordinate reaches a client** and no serverbound channel exists. (Task 4 reflection guard; the tripwire test stays green.)
13. **A pack edit.** Removing an anomaly or a vessel declaration keeps its discoveries and its binding (inert, counted, reported);
    disabling the anomaly's type switches off its push and its glyph together; an anomaly or vessel in a distribution is refused. (Task 2,
    Task 5.)
14. **Operator text in new output.** A hostile key in a pack, a bind command or a log line carries no control character into a
    line. (Task 2, Task 9.)

## File Structure

Create (`M` = `modules`):

| Path | Responsibility |
|---|---|
| `M/voidcraft-model/.../model/content/IonCurrent.java` | The approved strength, the field test and the seed's direction |
| `.../content/VesselDeclaration.java`, `VesselPose.java`, `TrackedVessel.java`, `Discovery.java`, `VesselBinding.java` | Value types |
| `M/voidcraft-domain/.../domain/content/RecordCap.java`, `DiscoveryLedger.java`, `VesselRegistry.java`, `VesselView.java`, `Visibility.java` | The shared cap, the per-player ledger, bindings and tracking, what interest asks, what one player may see |
| `M/voidcraft-application/.../application/lifesupport/WeightlessPush.java` | The pure per-player push step and its echo bookkeeping |
| `M/voidcraft-application/.../application/space/VesselPoses.java` | A ship's place and extent through the Ship API |
| `M/voidcraft-bootstrap/.../bootstrap/space/SpaceDiscoveryReport.java` | The report lines for discoveries and vessels |
| `M/voidcraft-adapter-fabric/.../adapter/fabric/space/SpaceMessages.java` | The one message a discovering player sees |
| `scripts/space-discovery-smoke.sh`, `scripts/space-discovery-judge.py`, `verification/issue-38-space-content/SpaceDiscoveryWitness.java.txt` | The live proof with two clients |

Modify: `ContentClass`, `ContentType`, `ContentLimits`, `ContentContents`, `CelestialKind`, `SkyAppearance`, `SpaceFaultCode`,
`ContentCatalog`, `ContentInterest`, `ObjectStateTable`, `ActivationManager`, `SpaceInterestManager`, `SkyProjector`,
`SpaceSkyService`, `ContentInspector`, `SkyProjectionCodec`, `SpaceObjectsSnapshot`, `SpaceObjectsCodec`, `WeightlessDriftCheck`,
`CrewLifeSupportHook`, `SpaceContentFiles`, `SpaceRuntime`, `SpaceDevCommands`, `SpaceDiagnostics`, `VoidcraftBootstrap`,
`SkyScene`, `SkyDraw`, `SkyPalette`, `SpaceSkyRenderer`, `default-pack.json`, `en_us.json`, `docs/space-content.md`,
`docs/dev-commands.md`, `AGENTS.md`, ADR-0109, `scripts/space-content-smoke.sh` and `scripts/space-realization-smoke.sh` (their
pack-count assertions only).

Commands used throughout (after exporting `JAVA_HOME`): inward test
`./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.IonCurrentTest'`; platform test
`./gradlew :test --tests 'dev.voidcraft.bootstrap.space.SpaceContentFilesTest'`. Redirect long output to a file and read its tail:
`./gradlew ... --console=plain > /tmp/x.log 2>&1; grep -E 'Test.* > .*FAILED|AssertionFailedError|error:|^BUILD' /tmp/x.log`.

---

### Task 1: The model: the classes, the looks, the limits, the ion current's arithmetic

**Files:**
- Create: `IonCurrent`, `VesselDeclaration`, `VesselPose`, `TrackedVessel`, `Discovery`, `VesselBinding` under
  `M/voidcraft-model/src/main/java/dev/voidcraft/model/content/`
- Modify: `ContentClass`, `ContentType`, `ContentLimits`, `ContentContents`, `CelestialKind`, `SkyAppearance`
- Test: new `IonCurrentTest`, `VesselRecordsTest`; edit `ContentClassTest`, `ContentTypeTest`, `ContentRecordsTest`,
  `SkyAppearanceTest`, `CelestialKindTest`

**Interfaces:**
- Produces:
  - `ContentClass.ANOMALY(CelestialKind.ANOMALY, 1, false)` and `VESSEL(CelestialKind.VESSEL, 1, false)`, appended after `DERELICT`;
    the enum gains a third constructor argument and `boolean blockBuilt()` (true for the three slice 1 and 2 classes). Its reader is
    activation (Task 4) and the catalog (Task 2). `ContentType` refuses `VESSEL` (`IllegalArgumentException`: a vessel is declared
    under `vessels`, not as a type).
  - `CelestialKind.ANOMALY`, `VESSEL` appended; `SkyAppearance.ION_CURRENT("ion_current")`, `VESSEL_HULL("vessel_hull")` appended;
    `defaultFor(ANOMALY)` is `ION_CURRENT`, `defaultFor(VESSEL)` is `VESSEL_HULL`.
  - `ContentLimits` gains, after `durableStateRecords`: `int maxVessels` (default **32**, `CEILING_VESSELS` **256**) and
    `int nakedEyeRangeMetres` (default **20,000**, `CEILING_NAKED_EYE_RANGE_METRES` **100,000**). The 8-argument and 13-argument
    constructors stay and delegate with the new defaults (tests build limits from both).
  - `record VesselDeclaration(CelestialKey key, SkyAppearance appearance)` (key replicable); `ContentContents` gains
    `List<VesselDeclaration> vessels` as its last component, copied, and the nine-argument constructor stays (twenty-four call
    sites) delegating with `List.of()`.
  - `record VesselPose(WorldPoint centre, double radiusMetres)` (radius positive and finite, centre finite);
    `record TrackedVessel(CelestialKey key, ShipKey ship, VesselPose pose, SkyAppearance appearance)`;
    `record Discovery(ActorKey player, CelestialKey object)` (object replicable);
    `record VesselBinding(CelestialKey vessel, ShipKey ship)` (vessel replicable, ship not in the reserved band).
  - `final class IonCurrent`: `STRENGTH_METRES_PER_SECOND_SQUARED = 0.3`, `STRENGTH_PER_TICK_SQUARED = 0.3 / 400.0`
    (0.00075), `WorldVector direction(long seed)` (unit, horizontal: `(cos p, 0, sin p)` with `p = 2 pi * unit(mix(seed ^ SALT))`
    by `StrictMath`), `WorldVector accelerationPerTick(long seed)` (`direction` times the per-tick strength),
    `boolean contains(WorldPoint centre, long radiusMetres, WorldPoint point)` (distance **at most** the radius).

- [ ] **Step 1: Write the failing tests.** `IonCurrentTest`: the strength constant is exactly `0.3 / 400`; for 10,000 seeds the
  direction has length 1 within 1e-12 and `y == 0.0`; the same seed twice is bit-identical; **a golden**: seed 12345 gives a pinned
  `(x, z)` to 1e-12 (record the value from the first run, then it is the pin) and seeds 1 and 2 differ; directions over 10,000 seeds
  are spread (each quadrant holds at least 20%); `accelerationPerTick(s).length()` is `0.00075` within 1e-15; `contains` is true at the
  centre, true at exactly 96 m, true at 95.999, **false at 96.001 and false at 97 m** (the metre-outside case) in each axis, and
  treats a point of `NaN` as outside. `VesselRecordsTest`: every record refuses a null, a non-replicable key, a zero or `NaN` radius,
  a reserved ship key, a non-positive actor. `ContentClassTest`: `ANOMALY` and `VESSEL` are not `blockBuilt`, the three older are, their
  kinds map, and ordinals 0 to 2 are unchanged. `ContentTypeTest`: a `VESSEL` type is refused, an `ANOMALY` type of radius 96 is
  accepted. `ContentRecordsTest`: both new limits reject 0 and ceiling + 1 and accept the ceiling, `standard()` carries 32 and 20,000,
  and the 8- and 13-argument constructors carry the same two defaults. `SkyAppearanceTest`/`CelestialKindTest`: the new ids and
  ordinals (appended, older ordinals unchanged), `fromId("ion_current")`, `defaultFor`.
- [ ] **Step 2: Run them to confirm they fail** (compile failure: the types do not exist yet; that is the expected first state).
  Run: `./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.*' --tests 'dev.voidcraft.model.celestial.*'`
- [ ] **Step 3: Implement.** The enums append; `ContentLimits` adds `requireWithin` for the two and the ceilings; `ContentContents` adds
  the component and keeps the old constructor.
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test classes testClasses checkFormat --console=plain`.
  Expected: PASS (the domain tests prove the delegating constructors kept every call site compiling).
- [ ] **Step 5: Mutation-check:** make `contains` use `<` (the exact-radius case fails); give `direction` a `y` component (the horizontal
  test fails); change the salt (the golden fails); drop `nakedEyeRangeMetres`'s ceiling check (the ceiling test fails). Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: the anomaly and vessel classes, their looks and caps, and the ion current's arithmetic`.

---

### Task 2: Admission, the pack format and the default pack

**Files:**
- Modify: `ContentCatalog`, `SpaceFaultCode` (`CLASS_NOT_DISTRIBUTABLE`), `SpaceContentFiles`, `default-pack.json`
- Test: `ContentCatalogTest` (nested `Anomaly`, `Vessels`), `SpaceContentFilesTest`, `SectorLayoutTest`

**Interfaces:**
- Consumes: Task 1.
- Produces:
  - `ContentCatalog.vessels()` (`List<VesselDeclaration>`, admission order) and `vessel(CelestialKey)` (`Optional`). Admission:
    a curated object of a **non-block-built** class is not slab-checked: its `y` must lie inside the lattice's envelope like `x`
    and `z` (`OUTSIDE_ENVELOPE`), and the minimum radius of its class applies; a **distribution naming a type of a non-block-built
    class** is refused with the new `SpaceFaultCode.CLASS_NOT_DISTRIBUTABLE` (`DEGRADED`; producer `ContentCatalog`); a vessel
    declaration is refused for a non-replicable key, a repeated key, a key that names a registry body, has the generated shape, or
    names a region or a curated object (`DUPLICATE_KEY`, vessels are checked last), and past `limits.maxVessels` (`REGISTRY_FULL`).
    The fingerprint folds vessels only when there are some, so a catalog without any fingerprints as it did.
  - Parser: `types[].class` accepts `anomaly`; `vessel` is dropped by name ("a vessel is declared under `vessels`, not as a type");
    a new array `vessels`: `{"id": "namespace:path", "appearance": "vessel_hull"}` (`appearance` optional, default
    `vessel_hull`); unknown key refuses the file; a repeated id keeps the first and names the later; every field's shape is read
    before any value is judged (slice 1's rule). `limits` gains `max_vessels` and `naked_eye_range_m` (out of range: a warning and the
    default, never clamped). `overlay` replaces vessels by key. `ROOT_KEYS` gains `vessels`.
  - Default pack: type `voidcraft:ion_current` (`anomaly`, radius 96 to 96, appearance `ion_current`, `individual_range_m` 8,000)
    and the curated `voidcraft:cradle_current` at `[150000, 128, 400]` radius 96, reachable by a dev teleport like the Cradle's other
    objects. No vessel is declared in the default pack (a ship should not be claimed by default).

- [ ] **Step 1: Write the failing tests.** `ContentCatalogTest.Anomaly`: an anomaly type with a curated instance at `y = 5,000,000`
  (far above the slab) is admitted; at `y = 7,000,000` it is `OUTSIDE_ENVELOPE`; a station at `y = 5,000,000` is still `NOT_IN_SLAB`;
  a distribution of an anomaly type is `CLASS_NOT_DISTRIBUTABLE` and a distribution of a rock is not. `Vessels`: two vessels admitted
  in order; a repeat is `DUPLICATE_KEY`; one named like a body, a region, a curated object or the generated shape is refused; the
  33rd of 32 is `REGISTRY_FULL`; a key with a control character is `KEY_NOT_REPLICABLE`; the fingerprint of a catalog with no vessel
  equals the slice 2 value computed without the new term, and one vessel changes it. `SpaceContentFilesTest`: `class: "anomaly"`
  parses; `class: "vessel"` drops the element by name; `vessels` with `id` alone gets the default look; an unknown key in a vessel, or
  `vessels` not an array, refuses the file and a wrong-shape `appearance` is not hidden by a bad `id` (the existing five-case
  pattern); a repeated vessel id is named; `max_vessels` 257 and `naked_eye_range_m` 100,001 are warnings naming the key that fall
  back to 32 and 20,000, and both at their ceilings parse clean; **a vessel id carrying a newline is escaped in the error text**;
  the default pack's shape counts are types 4, regions 9, distributions 10, curated 4, vessels 0 (edit the count in the existing
  pack-shape test first and watch it fail). `SectorLayoutTest.codeSetIsPinned` gains `CLASS_NOT_DISTRIBUTABLE` with its producer named.
- [ ] **Step 2: Run them to confirm they fail.** `./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.ContentCatalogTest'
  :voidcraft-model:test --tests 'dev.voidcraft.model.space.SectorLayoutTest'` and
  `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.SpaceContentFilesTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the catalog changes, the parser (`vessels` through the existing `elements` helper, `contentClass` switch,
  `limits` keys), the overlay and the default pack.
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test classes testClasses checkFormat --console=plain`, then
  `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.*'`. Expected: PASS.
- [ ] **Step 5: Mutation-check:** apply the slab check to anomalies (the far-up case fails); drop the class check from distributions;
  drop the vessel-versus-region check; clamp `naked_eye_range_m` instead of defaulting; skip `LogText.safe` on a vessel error. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: admit anomalies and vessels, the pack format, and the Cradle's ion current`.

---

### Task 3: The ledgers: the shared cap, discoveries, vessel bindings

**Files:**
- Create: `RecordCap`, `DiscoveryLedger`, `VesselRegistry`, `VesselView`, `Visibility` under `M/voidcraft-domain/.../domain/content/`
- Modify: `ObjectStateTable` (a constructor over a `RecordCap`)
- Test: `RecordCapTest`, `DiscoveryLedgerTest`, `VesselRegistryTest`, `ObjectStateTableTest` (shared cap)

**Interfaces:**
- Produces:
  - `RecordCap(int capacity)`: `add(IntSupplier holder)`, `setCapacity(int)` (at least 1), `capacity()`, `used()` (the sum of the
    holders), `hasRoom()`. `ObjectStateTable(RecordCap)` registers its own size and `canCreate()` is `cap.hasRoom()`; the `int`
    constructor builds its own cap, so every existing call site is unchanged and `setCapacity`/`capacity` route to it.
  - `DiscoveryLedger(RecordCap)`: `enum Outcome { RECORDED, ALREADY, STATE_CAP }`; `record(ActorKey, CelestialKey)` (an existing pair is
    `ALREADY` even at the cap; a new one at the cap is `STATE_CAP` and counted); `discovered(ActorKey, CelestialKey)`;
    `visibilityVersion(ActorKey)` (moves only when that player's set grows; zero for a player with none; **not** moved by `restore`);
    `version()` (every change, `restore` included); `size()`; `refusedAtCap()`; `restore(Collection<Discovery>)` (keeps every record,
    even past the cap; refuses a repeated pair); `snapshot()` (sorted by actor value, then key); `discoveriesOf(ActorKey)` (sorted).
  - `Visibility`: `boolean discovered(CelestialKey)`, `Optional<ShipKey> aboard()`, `long version()`; `Visibility.NONE` (nothing
    discovered, aboard nothing, version 0); `static Visibility of(DiscoveryLedger, ActorKey, Optional<ShipKey> aboard)` (a live view:
    it reads the ledger, so a discovery is seen by the next projection and `version()` is that player's `visibilityVersion`).
  - `VesselView`: `List<TrackedVessel> tracked()` and `long trackingVersion()`.
  - `VesselRegistry(RecordCap) implements VesselView`: `install(Collection<VesselDeclaration>)` (replaces declarations; bindings
    kept, including for a vessel no longer declared); `enum Bind { BOUND, ALREADY_BOUND, UNDECLARED, VESSEL_BOUND_ELSEWHERE,
    SHIP_BOUND_ELSEWHERE, STATE_CAP }`; `bind(CelestialKey, ShipKey)` (idempotent for the same pair; a declared vessel only; a ship
    may be bound to one vessel, so no hull projects twice; rebinding a bound vessel to another ship is refused, unbind first; a new
    binding at the cap is `STATE_CAP`); `unbind(CelestialKey)` (whether it removed one); `boundTo`; `restore(Collection<VesselBinding>)`
    (every record kept); `snapshot()` (sorted by key); `boundShips()`; `update(Map<ShipKey, VesselPose> resolved)` (the poses of the
    bound ships that resolve this pass; a bound ship absent from the map is unresolved); `tracked()` (declared, bound and resolved,
    sorted by key); `version()` (a bind, an unbind or a restore) and `trackingVersion()` (the **set** of tracked vessels changing,
    never a pose changing); `size()`; `status()` (per declared vessel and per bound-but-undeclared key: ship, resolved or not, pose).

- [ ] **Step 1: Write the failing tests.** `RecordCapTest`: `used` sums; `hasRoom` false at capacity and true again after a holder
  shrinks; `setCapacity(0)` refused. `ObjectStateTableTest`: a table sharing a cap with a second holder of 2 records and capacity 3
  admits exactly one `begin` and then `canCreate()` is false; the plain `int` constructor behaves as before (the existing cases).
  `DiscoveryLedgerTest`: record/discovered/idempotent (`ALREADY` leaves `version()` unchanged); two players are independent
  (`discovered(B, x)` stays false after `record(A, x)`); `visibilityVersion(A)` moves on A's discovery, **not on B's**, and not on
  `restore`; at a shared cap of 3 with one other record, two more are recorded, the third is `STATE_CAP`, `refusedAtCap()` is 1, an
  already-recorded pair is still `ALREADY` at the cap and nothing is lost; `restore` of more than the cap keeps all and refuses a
  repeat; `snapshot` order is independent of insertion order. `VesselRegistryTest`: bind needs a declaration (`UNDECLARED`);
  idempotent rebinding; `VESSEL_BOUND_ELSEWHERE` and `SHIP_BOUND_ELSEWHERE`; `unbind` drops it from `tracked()` and `boundShips()`;
  `update` with the pose makes it tracked and with the ship missing makes it untracked **while `snapshot()` still holds the binding**
  (an unloaded ship); a pose change alone leaves `trackingVersion()` alone and a ship appearing or disappearing moves it exactly once;
  `install` without the declaration keeps the binding, untracks it and `status()` names it undeclared; putting the declaration back
  tracks it again; the cap refuses a bind with `STATE_CAP` and leaves earlier bindings; `restore` keeps a binding for an undeclared
  vessel.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.*'`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test classes testClasses checkFormat --console=plain`.
- [ ] **Step 5: Mutation-check:** make `canCreate` ignore the other holders (the shared-cap tests fail); let `restore` bump the
  visibility versions; let `record` at the cap record; let `bind` accept an undeclared vessel; bump `trackingVersion` on every `update`;
  drop the ship-bound-elsewhere check. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: the discovery ledger, vessel bindings and the one durable cap they share`.

---

### Task 4: Visibility in the interest, and activation that ignores what is not blocks

**Files:**
- Modify: `ContentInterest`, `SpaceInterestManager`, `ActivationManager`
- Test: `ContentInterestTest` (nested `Anomalies`, `Vessels`, `Transitions`), `SpaceInterestManagerTest`, `ActivationManagerTest`

**Interfaces:**
- Consumes: Tasks 1 to 3.
- Produces:
  - `ContentInterest.project(WorldPoint, int radiusSectors, Visibility)`; the two-argument form delegates with `Visibility.NONE`.
    `attachVessels(VesselView)`; `coalescingRevision()` also adds `vessels.trackingVersion()`;
    `List<SpaceObject> anomaliesContaining(WorldPoint)` (anomalies of the installed catalog, type not disabled, whose field
    `IonCurrent.contains`, found through the sector index and its one-sector neighbourhood); `boolean hasAnomalies()`.
  - **An anomaly is told only when `visibility.discovered(key)`.** Then, with `d` the distance to its centre and `r` its radius: `d <=
    r` is `SIMULATED` (the field is the world around the observer, so the client draws no glyph; `d == 0` too); otherwise `d` beyond
    its type's `individual_range_m`, or an apparent size under the visibility floor, is not told; else the ordinary level with kind
    `ANOMALY` and the type's appearance. A disabled type is neither told nor found.
  - **A vessel is told when it is tracked, is not the ship the observer is aboard, and `d <= limits.nakedEyeRangeMetres`** (the
    boundary included). Inside that range, `d - radius <= limits.activationRangeMetres` (which includes any `d <= radius`, an
    observer inside the hull's bounding sphere who is not aboard) is `SIMULATED`; else the ordinary level from `atan2(radius, d)`,
    kind `VESSEL`, the declaration's appearance. A vessel's direction is the unit vector from the observer to the pose's centre.
  - `SpaceInterestManager.project(WorldPoint, int, long, Visibility)`; the three-argument form delegates with `Visibility.NONE`.
  - `ActivationManager.update` skips a candidate whose class is not `blockBuilt()` (an anomaly in a player's range is never
    activated, never given a record, never handed to `Blueprints`).

- [ ] **Step 1: Write the failing tests.** `Anomalies`: with nothing discovered the anomaly is absent from the entries at 50 m, 96 m
  and 500 m; once discovered it is `SIMULATED` at 0 m, 50 m and exactly 96 m, `NEAR_FIELD` at 97 m, 400 m and 2,000 m (kind
  `ANOMALY`, appearance `ION_CURRENT`), absent beyond the type's 8,000 m, and **a second observer with a different `Visibility` over
  the same interest still gets nothing** (the same query, two views); a disabled type is absent even when discovered. `Vessels`: with
  `NONE` visibility a tracked vessel at 10,000 m is told (`IMPOSTOR`, `SHELL` or `NEAR_FIELD` by its size) in the declared look; at
  19,999 m told, at 20,000 m told, at 20,001 m not; with a raised `naked_eye_range_m` of 30,000 the 25,000 m ship is told; with
  `aboard` equal to the vessel's ship it is **absent at every distance, 0 m included**, while another observer is told; at `d <=
  radius` and not aboard it is `SIMULATED` and never a glyph; at `d - radius = 192` `SIMULATED` and at 193 not; two vessels give two
  entries with their own keys and never a duplicate; a vessel that stops being tracked disappears and returns when tracked again, and
  `coalescingRevision()` moves exactly when the tracked set does. `Transitions` (the property the brief names, over the five classes):
  an observer walked from 9,000 m to 0 m in 10 m steps and back sees, for an asteroid, a station, a wreck (the realization view
  says they are simulated), a vessel and a discovered anomaly, **exactly one entry for the key at every step where it is told at all,
  the same key throughout, a level sequence that never skips back to a glyph while inside the simulated range, and symmetric levels
  at equal distances out and back**. `noCoordinate`: the record components of `CelestialProjection` are still the five slice 2 plus
  none (the reflection guard in `SpaceInterestManagerTest` is rerun with `ANOMALY` and `VESSEL` entries). `ActivationManagerTest`: a
  player standing in an anomaly's field with the anomaly in the index produces no entry, no record and no placement job, and a rock
  beside it still activates.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.*'
  --tests 'dev.voidcraft.domain.space.*'`).
- [ ] **Step 3: Implement.** The anomaly and vessel branches are two private methods beside `individual`; the sector index for
  anomalies is built in `install` from the curated list.
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test classes testClasses checkFormat --console=plain`.
- [ ] **Step 5: Mutation-check:** tell an undiscovered anomaly (Anomalies fail); `<` for the vessel range (the 20,000 m case fails);
  ignore `aboard`; drop the `d <= radius` SIMULATED branch; let activation take an anomaly (the guard test fails); make the
  coalescing revision ignore the vessel version. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: per-observer visibility in the interest, anomalies and vessels in the sky`.

---

### Task 5: The wire, the projector and the service

**Files:**
- Modify: `SkyProjectionCodec` (`VERSION = 4`), `SkyProjector`, `SpaceSkyService`, `ContentInspector`
- Test: `SkyProjectionCodecTest`, `SkyProjectorTest` (nested `Discovery`), new `SpaceSkyServiceDiscoveryTest` (nested `Wire`, `Cap`,
  `Restore`), new `SpaceSkyServiceVesselTest`, `SpaceSkyServiceContentTest` (existing, still green), `SpaceChannelsAreClientboundOnlyTest`
  (unchanged, must stay green)

**Interfaces:**
- Consumes: Tasks 1 to 4.
- Produces:
  - **Wire 3 becomes 4.** `CelestialKind.ANOMALY`, `VESSEL`, and the two appearances are new ordinals; the codec reads only 4 (a 3 is
    refused for its version). The reasoning and the cost are slice 2's, applied again (see Rulings).
  - `SkyProjector.project(ActorKey, WorldPoint, int radiusSectors, long tick, Visibility)`; the four-argument form delegates with
    `Visibility.NONE`. The coalescing key gains `visibility.version()` and the aboard ship's value. **A change of `version()` is urgent:**
    it bypasses the 10-tick gap and the byte-budget gate, still charging the bucket (which may go negative, so the next ordinary sky
    waits). A change of the aboard ship alone is an ordinary change. Over any window of `t` ticks an observer's bytes are at most
    `2 * BURST_BYTES + SKY_BYTES_PER_TICK * t` plus one `BURST_BYTES` per discovery they made, and a pair is discovered once.
  - `SpaceSkyService`: `observe(ActorKey, WorldPoint, TickStamp, Optional<ShipKey> aboard)` (the three-argument form passes empty) first
    **records the discoveries the position earns** (every anomaly whose field contains it, `DiscoveryLedger.record`), then projects
    with `Visibility.of(...)`; `List<DiscoveryEvent> drainDiscoveries()` where `record DiscoveryEvent(ActorKey player,
    CelestialKey object, DiscoveryLedger.Outcome outcome)` carries a `RECORDED` once and a `STATE_CAP` once per pair per run;
    `trackVessels(Map<ShipKey, VesselPose>, TickStamp)` (drops a pose whose centre `layout.sectorOf` cannot place, so a ship
    outside the envelope is untracked, counted in `vesselsOutsideEnvelope()`); `Set<ShipKey> boundVessels()`;
    `VesselRegistry.Bind bindVessel(CelestialKey, ShipKey)`; `boolean unbindVessel(CelestialKey)`; `boolean trackingVessels()`;
    `WorldVector ionAccelerationAt(WorldPoint)` (the per-tick sum over the fields containing the point; zero outside every field);
    `discoverySnapshot()`, `vesselBindingSnapshot()`; `stateVersion()` is the sum of the three versions;
    `applyContent(ContentContents, ObjectsPin, List<ObjectState>, List<Discovery>, List<VesselBinding>, TickStamp)` (the older
    overloads delegate with empty lists); `vesselStatus()` and `discoveryReport()` for diagnostics. One `RecordCap` is shared by the
    state table, the ledger and the registry, and `installing` a catalog sets its `durableStateRecords`.
  - `ContentInspector`: an anomaly and a vessel are listed by `objects near` and described by `objects inspect`; an anomaly the
    inspecting position has not "discovered" is shown as `hidden until a player enters its field` (the verdict is computed with
    `Visibility.NONE`); a vessel key answers with its binding, resolution and pose.

- [ ] **Step 1: Write the failing tests.** `SkyProjectionCodecTest`: a v4 sky with `ANOMALY`/`VESSEL` kinds and both appearances
  round-trips; a v3 payload is refused for its version; every ordinal decodes; `encodedBytes` equals `encode().length` for such a sky.
  `SkyProjectorTest.Discovery`: an observer whose `visibility.version()` goes 0 to 1 on a tick **inside** the 10-tick gap is sent a sky
  on that tick; the same on a tick in the middle of a refresh bucket; the same **while the bucket is empty** from the previous sky (the
  tokens are negative afterwards and the next ordinary change waits); an unchanged version never causes an extra send; a change of the
  aboard ship alone inside the gap is **not** urgent; the byte bound over 1,200 ticks of a moving observer with three discoveries stays
  within `2 * BURST + rate * t + 3 * BURST`. `SpaceSkyServiceDiscoveryTest.Wire`: a service with the default Cradle anomaly and observers A
  (steps into the field) and B (stays 300 m outside): across 400 ticks every sky either is sent is **encoded with the real codec** and
  the anomaly key's ASCII bytes are searched for; **B's bytes never contain it, A's contain it from the first sky sent on or after the
  tick A entered** (never a refresh later); `A` and `B` entering together are both told and a third observer `C` far away is not; B
  later enters and from then on is told; A `leave`s and re-`observe`s: the very first sky after reconnecting contains it (a full sky,
  from the ledger), while a new observer `D` who reuses nothing of A's does not; **a restart** (a second `SpaceSkyService`, `applyContent`
  with A's `discoverySnapshot`) tells A at once and still not B; reloading content that disables the type tells nobody and removing the
  anomaly keeps A's record (`discoverySnapshot` unchanged, `discoveryReport` counts it as for an object no longer declared) and
  putting the anomaly back tells A again without a second discovery event. `Cap`: with `durable_state_records` 3, one realized
  object and two recorded discoveries the next discovery is `STATE_CAP`, reported once however many ticks the observer stays in the field,
  not sent, and the push (`ionAccelerationAt`) still acts there; an object realization at that moment defers with `STATE_CAP`.
  `SpaceSkyServiceVesselTest`: bind through the service, `trackVessels` with a pose, an observer within 20 km is told and one beyond is
  not, **an observer with `aboard` equal to the ship is never sent it across 200 ticks** (bytes searched), a pose outside the envelope
  (`6_500_001` m) untracks it and `vesselsOutsideEnvelope()` says 1, `unbind` removes it from the next sky promptly (the revision),
  a ship dropping out of `trackVessels` leaves the binding in `vesselBindingSnapshot()`, and a bound vessel on an `applyContent`
  restored from a snapshot is tracked again once its pose arrives. `ionAccelerationAt`: zero at 96.001 m, the seed's vector at 95.999 m,
  the vector sum for two overlapping fields. `ContentInspector` (through the service): `objects near` lists the anomaly with the hidden
  note, never as told.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-contract:test :voidcraft-replication:test`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :voidcraft-contract:test :voidcraft-domain:test :voidcraft-replication:test :voidcraft-client:test
  classes testClasses checkFormat --console=plain`, then `./gradlew :test --tests 'dev.voidcraft.adapter.fabric.client.space.*'`.
- [ ] **Step 5: Mutation-check:** leave `VERSION` at 3 (codec fails); drop the visibility version from the coalescing key (the discovery
  is held until the bucket; `Discovery` and `Wire` fail); leave the urgent bypass of the gap off; leave the urgent bypass of the budget off;
  record the discovery after projecting; project with `Visibility.NONE` always (A never told); skip the aboard filter; let `STATE_CAP`
  record anyway; report `STATE_CAP` every tick. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: sky wire version 4, urgent discovery, and the service that composes it`.

---

### Task 6: Schema 3

**Files:**
- Modify: `SpaceObjectsSnapshot`, `SpaceObjectsCodec`
- Test: `SpaceObjectsPersistenceTest` (nested `Migration2To3`, `Schema3`), `ObjectsPersistenceTest`

**Interfaces:**
- Consumes: Task 1 (`Discovery`, `VesselBinding`).
- Produces:
  - `SpaceObjectsSnapshot` gains `List<Discovery> discoveries` and `List<VesselBinding> bindings` (immutable, sorted: discoveries by
    actor value then key, bindings by key; a repeated pair, a repeated vessel key or a repeated ship refuses the snapshot); the
    five-argument constructor (states only) and the four-argument one stay; `withStates` keeps the other two; new
    `withRecords(List<ObjectState>, List<Discovery>, List<VesselBinding>)`.
  - Codec `CURRENT_VERSION = 3`: after schema 2's states, `int discoveryCount`, then per record `long actor` (positive) and the key's
    two ASCII strings; `int bindingCount`, then per record the key's two ASCII strings and `long ship` (positive, not reserved). The
    decoder reads 1, 2 and 3 and refuses 4 and up (`UnsupportedSpaceSchemaException`); a count over the ceiling, **a total of the three
    sections over `CEILING_DURABLE_STATE_RECORDS`**, a repeated record, a non-positive id, trailing bytes and truncation are
    `CorruptSpaceDataException`. A schema 1 or 2 file migrates by having no discoveries and no bindings, and its next write is schema 3.

- [ ] **Step 1: Write the failing tests.** `Migration2To3`: a **hand-built schema 2 payload** (built in the test with
  `SpaceCodec.frame(2, ...)` exactly as slice 2 wrote one: lattice, seed, generation, a count of 2, two records) decodes to the same
  pin and the same two states with empty discoveries and bindings; **re-encoding it yields schema 3** whose decode equals the original
  plus nothing; adding a discovery and a binding to the decoded snapshot and writing it keeps the pin and both states byte-for-byte in
  their sections; a schema 1 payload does the same. `Schema3`: a snapshot with 1,000 states, 1,000 discoveries (50 actors) and 40
  bindings round-trips; bytes are independent of insertion order; schema 4 is refused with the newer-build message; truncated,
  trailing-byte, repeated-discovery, repeated-binding, repeated-ship, negative-actor, reserved-ship and over-total payloads are
  `CorruptSpaceDataException`; the store leaves a corrupt file and a schema 4 file byte for byte after a failed `load`.
  `ObjectsPersistenceTest`: a schema 4 file and a corrupt file are `usable` false and `submit` leaves their SHA-256 unchanged; a
  schema 2 file loads usable, an **unchanged** schema 2 file stays schema 2 on disk after `close` (nothing was submitted), and a
  submitted snapshot with a discovery lands as schema 3.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.space.*'`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :voidcraft-persistence:test classes testClasses checkFormat --console=plain` and
  `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.ObjectsPersistenceTest'`.
- [ ] **Step 5: Mutation-check:** decode accepts 4 (newer fails); write bindings unsorted (order test fails); skip the total check;
  drop the repeated-ship check; write schema 2 still (migration fails); drop discoveries in `withStates`. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: space-objects.dat schema 3, discoveries and vessel bindings`.

---

### Task 7: The push: the drift check accepts a server acceleration, and a step that applies it

**Files:**
- Modify: `M/voidcraft-application/.../lifesupport/WeightlessDriftCheck.java`
- Create: `M/voidcraft-application/.../lifesupport/WeightlessPush.java`
- Test: `WeightlessDriftCheckTest` (nested `Acceleration`), new `WeightlessPushTest` (nested `Loop`, `Bunching`, `Echo`, `Eligibility`)

**Why this exists (a finding, ledgered as a Ruling).** ADR-0109 D10 says the push is a `hurtMarked` server impulse every tick after
the drift check. Every such impulse reaches the check as `impulse(...)`, which *restarts its window*, so a push each tick means no
window ever reaches the 20 ticks that are judged and a cheating client inside the field is never policed. And the velocity to send
cannot be the player's *observed* one-tick displacement plus the push: a stalled movement packet reads as zero speed and a bunched
one as three times the speed, and an absolute `ClientboundSetEntityMotionPacket` built on it would stop or triple the player. The
step below therefore drives the player from the check's own line and tells the check about the push directly.

**Interfaces:**
- Produces:
  - `WeightlessDriftCheck.accelerate(WorldVector perTickSquared, long tick)` returns `Optional<WorldVector>`: empty unless the check
    is tracking a line (phase `TRACKING`: not in contact, not settling); otherwise the line's velocity gains the acceleration from
    this tick on **without restarting the window**, and the new velocity (metres per tick) is returned. The judged average is
    compared with the line's mean velocity over the window (the reference minus the push's time-weighted share), so a window with no
    push judges exactly as before (`WeightlessDriftCheckTest`'s existing cases pass unchanged) and `rewindTo` is where the
    accelerated line puts the player.
  - `WeightlessPush` (one per player): `boolean ownEcho(Optional<WorldVector> notedImpulse)` (true only when an impulse is noted and
    equals, within 1e-12, the velocity this push last sent and expected back; it always clears the expectation, so a stale one never
    swallows a later real impulse); `Optional<WorldVector> apply(boolean weightless, WeightlessDriftCheck drift, WorldVector
    perTickSquared, WorldVector currentVelocity, boolean impulsePending, long tick)`: empty when not weightless, when the
    acceleration is zero, or when the check is not tracking (and, when an impulse is already pending, it returns
    `currentVelocity + perTickSquared`, leaves the line alone and expects no echo, because the pending impulse will reach the check
    with the push inside it); otherwise `drift.accelerate(...)` and the line's velocity, remembered as the echo to expect.
  - Hook use (Task 9): in `police`, after `drift.observe(...)` and only when the verdict is not `REWIND`:
    `push.apply(weightless, drift, acceleration.at(position), player.getDeltaMovement(), player.hurtMarked, tick)`; when present,
    `setDeltaMovement(v)` and `hurtMarked = true`; and before `observe`, a noted impulse is given to `drift.impulse(...)` only when
    `!push.ownEcho(noted)`.

- [ ] **Step 1: Write the failing tests.** `WeightlessDriftCheckTest.Acceleration`: **equivalence**: 5,000 random honest and dishonest
  tick streams give the identical verdict sequence and `rewindTo` as the unmodified check when `accelerate` is never called (the
  existing cases stand as written); an honest drifting player (position integrated from the line each tick, acceleration
  0.00075 m/tick^2 applied every tick through `accelerate`, the player following the *returned* velocity) over **12,000 ticks** never
  strikes and never rewinds, and `referenceVelocity()` after 400 ticks is 0.3 m/s times 20 s in the pushed direction within 1e-9;
  **the push does not blind the check**: the same player who from tick 3,000 also thrusts an extra 0.08 m per tick is struck at the next
  judged window and rewound after three strikes inside ten seconds; **the flag is needed**: the same honest player given the same
  velocity changes *without* `accelerate` (as an untold server velocity) is struck and rewound after the third strike inside ten
  seconds; `accelerate` in `CONTACT` or `SETTLING` returns empty and changes nothing; an `impulse` after pushing resets the line to
  the impulse. `WeightlessPushTest.Loop` runs the hook's per-tick sequence against a small simulated player and a simulated client that
  follows each velocity it is told: honest player, push every tick, **no rewind and a measured acceleration of 0.3 m/s^2 (0.00075
  m/tick^2) within 1% of the fit over 600 ticks**; the velocity told each tick equals the line's, never the observed displacement.
  `Bunching`: the simulated movement packets are delayed in bursts (a stalled tick, then a tick holding three ticks of movement,
  repeating) and the told velocity is **identical to the unbunched run's**, tick for tick. `Echo`: the echo of the push is ignored by
  `ownEcho` and so never calls `impulse` (the window is never restarted: judged windows keep occurring); an external impulse the same
  tick as a push (pending) is added to, noted back as `knockback + push`, **not** taken as an echo, and resets the line to it; a stale
  expectation never swallows a real impulse the next tick; two ticks of no echo clear the expectation. `Eligibility`: `weightless`
  false gives empty at every phase; zero acceleration gives empty; an untracked check gives empty.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-application:test --tests
  'dev.voidcraft.application.lifesupport.*'`).
- [ ] **Step 3: Implement** `accelerate` (a deficit vector: the sum of each acceleration times the ticks into the window it was
  applied) and `WeightlessPush`.
- [ ] **Step 4: Run** `./gradlew :voidcraft-application:test classes testClasses checkFormat --console=plain`.
- [ ] **Step 5: Mutation-check:** make `accelerate` restart the window (the blinding case fails); not weight the deficit (the 12,000-tick
  honest case strikes); let `ownEcho` return false (the window never reaches 20 ticks, so the cheating case fails to rewind); let
  `apply` ignore `weightless`; build the told velocity from the observed move (Bunching fails); overwrite a pending impulse. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: a server acceleration the drift check understands, and the ion current's push step`.

---

### Task 8: A ship's place and extent through the Ship API

**Files:**
- Create: `M/voidcraft-application/.../application/space/VesselPoses.java`
- Test: `VesselPosesTest` (application, over `voidcraft-adapter-fake`, which the module's tests may use)

**Interfaces:**
- Consumes: `ShipDirectory`, `ShipStatePort`, `ShipBlockPort`, `DimensionKey` (the Ship API ports), Task 1's `VesselPose`.
- Produces: `VesselPoses(ShipDirectory, ShipStatePort, ShipBlockPort, DimensionKey space)`: `boolean exists(ShipKey)` (the ship
  resolves: it is `ACTIVE`); `Optional<VesselPose> poseOf(ShipKey)`: empty unless the ship resolves, its frame is available (a scaled
  ship is refused by the port), the frame's dimension is `space`, and its extent is readable; otherwise the pose is the world
  position of the centre of the ship's block extent (`frame.toWorld`) and half the diagonal of that extent in metres (at least 1);
  `Map<ShipKey, VesselPose> poses(Collection<ShipKey>)` (the ones that resolve, in the order asked, never throwing for a ship that
  does not). It never holds an engine type and never writes a ship.

- [ ] **Step 1: Write the failing tests** over a `FakeShipWorld`: a plate ship in `voidcraft:space` has a pose whose centre is the
  frame's world position of its extent's centre and whose radius is the half diagonal; the same ship moved with `reposition` is where
  it now is (no cached pose); a ship `suspend`ed, `retire`d or never made is absent from `poses` and `exists` is false, nothing
  throws; the same ship after `reload` is back; a ship `moveToDimension` out of space is absent and back is present; a ship whose
  extent the fake cannot read (`withholdPhysicsView` does not affect it; use an unreadable region) is absent; ten ships asked for with
  three missing return seven; the asked order is kept.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-application:test --tests
  'dev.voidcraft.application.space.*'`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :voidcraft-application:test classes testClasses checkFormat checkArchitectureSources --console=plain`.
- [ ] **Step 5: Mutation-check:** report the frame anchor instead of the extent's centre; skip the dimension check; return a pose for an
  `exists` false ship; catch nothing for a missing ship. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: a vessel's pose, read through the Ship API ports`.

---

### Task 9: The runtime, the hook, the commands and the message

**Files:**
- Create: `SpaceDiscoveryReport` (bootstrap), `SpaceMessages` (adapter-fabric)
- Modify: `SpaceRuntime`, `CrewLifeSupportHook`, `VoidcraftBootstrap`, `SpaceDevCommands`, `SpaceDiagnostics`, `en_us.json`
- Test: `SpaceDiscoveryReportTest` (bootstrap), `SpaceDevCommandsTest` (adapter-fabric: a dispatcher over a recording
  `SpaceDiagnostics`, in the manner of `DevCommandsTimescaleTest`), `ClientAssetCompletenessTest` (the new lang key)

**Interfaces:**
- Consumes: Tasks 5 to 8.
- Produces:
  - `SpaceRuntime.start(MinecraftServer, VesselShips)` where `interface VesselShips { Optional<ShipKey> aboard(ServerPlayer);
    boolean exists(ShipKey); Optional<VesselPose> poseOf(ShipKey); }` is implemented in `VoidcraftBootstrap` over the one
    `VsShipAdapter` and a `VesselPoses`. The tick: each observed player is passed `aboard` only while at least one vessel is bound; every
    5 ticks `trackVessels` receives the poses of the bound ships that resolve; each `DiscoveryEvent` is logged (`INFO`, the key and the
    player's name through `LogText.safe`; a `STATE_CAP` as `WARN`) and a `RECORDED` one sends the player one action-bar line through
    `SpaceMessages` (`voidcraft.space.ion_current`, "An ion current pulls at you"); the object state written is the three lists,
    snapshotted when the summed version moved; `ionAcceleration(WorldPoint)` for the hook.
  - `CrewLifeSupportHook` takes an acceleration source `Function<WorldPoint, WorldVector>` (a second constructor; the old one passes
    zero) and follows Task 7's sequence inside `police`, after the drift check, so **weightlessness is decided by the hook's one
    existing rule** (`inSpace && !heldByGravity && !passenger && !fallFlying && !flying && !inWater && !inLava`, and never for a
    spectator, creative player or dead player, who `continue` before `police`), never re-derived.
  - Commands (same flag and permission as the suite): `space discoveries [player]` (counts per player and the list for one, the
    records for objects no longer declared, the refusals at the cap), `space vessels` (each declared vessel: its binding, whether the
    ship resolves, its position and extent, who sees it; each bound-but-undeclared key; the counts), `space vessels bind <key> <ship>`
    (`<key>` a resource location, `<ship>` the number `ship list` prints; the ship must exist now, the vessel must be declared, and
    the verdict names `BOUND`, `ALREADY_BOUND` or the refusal), `space vessels unbind <key>`. Every echo of operator text is
    `LogText.safe`. `SpaceDiagnostics` gains `discoveries(String player)`, `vessels()`, `bindVessel(String, long)`,
    `unbindVessel(String)`.
  - `en_us.json` gains `voidcraft.space.ion_current`.

- [ ] **Step 1: Write the failing tests.** `SpaceDiscoveryReportTest` pins the line formats the live oracle parses (a sample service
  state in, exact lines out: counts, a per-player list, an undeclared record, a bound vessel that resolves, one that does not and why,
  a hostile key escaped). `SpaceDevCommandsTest`: `space vessels bind voidcraft:harness 7` reaches `bindVessel("voidcraft:harness", 7)`,
  `unbind voidcraft:harness` reaches `unbindVessel`, `space discoveries` and `space discoveries Name` route, a bind with a ship of
  `0` or a key without a colon is refused by the parser and calls nothing, all sit behind permission level 4 (a level-2 source does
  not reach the root), and a reply line carrying a newline is printed as one line.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :test --tests 'dev.voidcraft.bootstrap.space.SpaceDiscoveryReportTest'
  --tests 'dev.voidcraft.adapter.fabric.space.*'`).
- [ ] **Step 3: Implement** the runtime wiring, the hook sequence, the commands and the report; every new place a key or a
  player's text reaches a line goes through `LogText.safe`.
- [ ] **Step 4: Run** `./gradlew :test --tests 'dev.voidcraft.bootstrap.*' --tests 'dev.voidcraft.adapter.fabric.*' --tests
  'dev.voidcraft.client.*' checkArchitectureSources checkArchitectureBytecode classes testClasses checkFormat --console=plain`, then
  `scripts/dedicated-server-smoke.sh`. Expected: PASS, and the server boots with the new default pack nothing refused.
- [ ] **Step 5: Mutation-check:** the hook pushes before `observe` (the in-process loop of Task 7 stands in; this step re-runs it after
  editing `police` by hand and confirming the live run, Task 13, is where it bites); drop `LogText.safe` from a bind echo; accept an
  undeclared vessel at the command. Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: the runtime, the hook's push, the discovery and vessel commands`.

---

### Task 10: How a player sees it

**Files:**
- Modify: `SkyDraw` (`Disc` gains `pulses`), `SkyScene`, `SkyPalette`, `SpaceSkyRenderer`
- Test: `SkySceneTest`, `SkyPaletteTest`

**Interfaces:**
- Produces: palette entries for `ION_CURRENT` (normal `0x7C6CFF`, colour-safe `0x56B4E9`) and `VESSEL_HULL` (`0xC9D3DE`, safe
  `0xD7E3EE`), both non-zero. `SkyScene` draws an `ANOMALY` entry as a translucent glowing disc (`Disc` with `glow` true, alpha 0.30, no
  lit side) that **pulses** (`pulses` true) unless the player asked for less motion or less flashing, and a `VESSEL` entry as an ordinary
  lit disc, or a point at `IMPOSTOR`. A `SIMULATED` entry of either draws nothing (slice 2's rule). The renderer modulates a pulsing
  disc's alpha by `0.75 + 0.25 sin(0.9 t)`.

- [ ] **Step 1: Write the failing tests.** `SkySceneTest`: an `ANOMALY` entry at `NEAR_FIELD` draws one `Disc` with `glow` and alpha 0.30
  and `pulses` true; with `motionReduced` it draws the same with `pulses` false, and so with `flashReduced`; an `IMPOSTOR` anomaly is a
  `Point` that does not twinkle under reduced motion; a `SIMULATED` anomaly and a `SIMULATED` vessel draw nothing and are counted in no
  total; a `VESSEL` disc is lit by the nearest star; the colour-safe palette differs from the natural one for both new looks.
  `SkyPaletteTest`: every appearance has a non-zero colour in both palettes (it already does for the old ones; the new two must).
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-client:test --tests 'dev.voidcraft.client.space.*'`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :voidcraft-client:test classes testClasses checkFormat --console=plain` and
  `./gradlew :test --tests 'dev.voidcraft.adapter.fabric.client.space.*'`.
- [ ] **Step 5: Mutation-check:** pulse under reduced motion (fails); draw a `SIMULATED` anomaly (fails); give the anomaly an alpha of 1.
  Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 3: the ion current's glow and the vessel's hull in the sky`.

---

### Task 11: The whole chain in process: transitions, reconnect, restart, two observers

**Files:**
- Test: new `SpaceDiscoveryIntegrationTest` in `M/voidcraft-replication/src/test/.../space/`; extend `SpaceContentIntegrationTest`

**Interfaces:** consumes the service and a fake realization world (`RecordingRealizationWorld`). Produces tests only.

- [ ] **Step 1: Write the tests (they should pass at once after Tasks 1 to 9; any that does not is a defect).** The default pack's
  Cradle (the real file through `SpaceContentFiles.defaultPack()` is in bootstrap, so the test builds the same station, wreck, rock and
  anomaly) with a pinned seed:
  - *Lod transitions for five classes through the service*: an observer approaches each of the station, the wreck, the rock, a bound
    vessel (pose fed by the test) and the anomaly (discovered first) from 9 km to 0 m and back, with `contentTick` running against the
    fake world; for each key the test records every sky sent and asserts **exactly one entry for the key in every sky that has it, the same
    key from first to last, `SIMULATED` only inside the simulated range and only once the object is realized, and no sky between two
    that told it that omits it** (no gap); the realization wrote exactly the blueprint's cell count once.
  - *Reconnect*: A discovers, `leave`s, `observe`s again: full sky with the anomaly on the first send, B's skies identical to a run in
    which A never existed.
  - *Restart*: persist the three lists through `SpaceObjectsCodec` bytes, build a new service from the decoded snapshot, and A is told at
    once, B is not, the bound vessel is tracked on its next pose, the realized station is not built again.
  - *Two observers entering together*, *the byte budget*: A and B moving at 100 m/s through a crowded belt with the anomaly and a
    vessel for 2,400 ticks stay within `2 * BURST + rate * t + discoveries * BURST` each.
  - *A ship that goes away*: the vessel's pose stops arriving (unloaded), returns, is unbound, is rebound: the entry's presence follows
    and nothing throws; the binding survives the pose's absence.
- [ ] **Step 2: Run** `./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.space.*' --console=plain`. Expected: PASS.
- [ ] **Step 3: Mutation-check** the properties these tests own, one each: duplicate the entry (a vessel told twice); drop a vessel's
  entry for one tick when its pose is refreshed (gap); let `restore` of the ledger bump the visibility version (no harm to bytes but the
  reconnect test would see a duplicate urgent send: assert it does not); forget the ledger on `leave`. Restore.
- [ ] **Step 4: Run** `./gradlew :voidcraft-replication:test classes testClasses checkFormat --console=plain`.
- [ ] **Step 5: Commit** `Issue #38 slice 3: the whole chain in process, transitions, reconnect, restart and two observers`.

---

### Task 12: The documentation

**Files:** `docs/space-content.md`, `docs/dev-commands.md`, `AGENTS.md`, ADR-0109, `verification/issue-38-space-content/README.md`.

- [ ] **Step 1:** write from the code as it is. The guide describes slices 1 to 3 (the anomaly and vessel in the pack format, the new
  caps `max_vessels` 32 / 256 and `naked_eye_range_m` 20,000 / 100,000, schema 3, what each player is and is not told, the ion current's
  effect and its limits, the commands). ADR-0109: D9, D10 and D11 are marked built, Status line says slices 1 to 3 are built and 4
  remains, a section "Slice 3 as built: rulings and gaps" in slice 2's table style with every Ruling and its cost, the limits table
  gains `maxVessels` and `nakedEyeRangeMetres`, D5's wire paragraph says version 4, Verification lists the slice 3 suites.
  `docs/dev-commands.md` gains the commands and how to read them; `AGENTS.md` gains one entry in "Developer tooling" and the gate row
  for the new script.
- [ ] **Step 2:** a throwaway grep of every number the docs state (0.3, 96, 20,000, 100,000, 32, 256, 65,536, schema 3, version 4)
  against the constants in the source; fix any mismatch. Verify the guide's and the ADR's tables agree with each other.
- [ ] **Step 3: Run** `./gradlew checkFormat --console=plain`. **Commit** `Issue #38 slice 3: the guide, the dev-command rows and ADR-0109's slice 3 record`.

---

### Task 13: The live proof with two real clients

**Files:** `scripts/space-discovery-smoke.sh`, `scripts/space-discovery-judge.py`,
`verification/issue-38-space-content/SpaceDiscoveryWitness.java.txt`, `verification/issue-38-space-content/pr3/*`.

Modelled on `scripts/space-realization-smoke.sh` and `scripts/space-content-smoke.sh` (copied, never edited): a dedicated server on a
fresh flat world, **two Xvfb clients on `:97` (A, `SpaceWitnessA`) and `:95` (B, `SpaceWitnessB`)**, each with its own game directory and
control file, the witness copied into the client source for the run and restored on exit, and a Python oracle printing `PASS`/`FAIL` per
assertion and exiting non-zero on any failure. The witness reports what each client *actually holds*: every sky it receives (the count of
skies received, the keys by kind and level in the sky it holds, and whether any sky it ever received held a key of kind `ANOMALY`),
its position and velocity from its own player, its game mode and health, and screenshots.

Stages and what each decides:
1. **Stage A, fresh world, both clients.** Both join as spectators and stand 400 m from the Cradle's anomaly: neither sky holds it, the
   server's `space discoveries` is empty, and `space objects near` from the console lists it as hidden. **A is moved into the field**
   (`tp` to a point 20 m from its centre): the server logs the discovery within a tick or two, A's witness holds the anomaly's key at
   `SIMULATED`, **B's witness has never held it** (a missed-sky counter of 0 proves no sky was skipped by the polling), and the server's
   count of discoveries is 1 for A and 0 for B. A is moved to 600 m out: A's sky holds the anomaly at `NEAR_FIELD` or `SHELL`, B's still
   does not, and a screenshot of A shows the glow. **The push:** A is put in survival in a full four-piece space suit (given with
   `item replace`, the tank filled by standing 25 s in the flat world's air first, the standard way ADR-0107's live run did it), moved to
   the field's centre at rest; the oracle samples `data get entity SpaceWitnessA Pos` with `time query gametime` in one batch each
   second for 15 s and fits `p(t) = p0 + v0 t + a t^2 / 2` along the seed's direction (the direction is printed by `space objects
   inspect`): **the fitted acceleration is 0.3 m/s^2 within 20%**, health stays 20, the server log has **no "rewound" line for the whole
   run**, and a control sample of the same player outside the field drifts at a constant velocity. **The gravity-bound player:** B is put
   in survival and suit, inside a glass box of water built with `fill` in the field: `isInWater` makes B not weightless; over 12 s B's
   position changes by less than 0.5 m (B was never discovered at a distance; entering the field discovers it **after** the assertion that
   it never held the entry, and then B's witness holds it). **The vessel:** a fixture ship is made (`execute in voidcraft:space run
   voidcraftdev ship spawnfixture`) and bound with `space vessels bind voidcraft:harness_vessel <ship>` (declared in an operator
   `space-content.json` written before the server starts); A and B are placed 19,980 m from it, A's sky holds it (`IMPOSTOR` or
   larger), then A is placed 20,040 m away and it is gone; A is placed on the plate (`shipCarrying` is position-based) and its sky has
   **never held the key while aboard** while B's does; the ship is unbound and gone from B's next sky, rebound and back.
   **Reconnect:** A's client is stopped and started again with the same name: the server logs it joined, the witness of the new session
   holds the anomaly on its first sky once in range, and B's witness is unchanged. Stage A ends with a graceful stop.
2. **Stage B, the same world restarted, both clients.** `space discoveries` lists A's discovery from the file; `space vessels` shows the
   binding and that the ship resolves again; A is told the anomaly at once; B is not until it enters the field itself; the file's
   discovery and binding counts are what Stage A ended with.
3. **Stage C, three worlds, no client.** A corrupt `space-objects.dat`, one of schema 4 (newer), each left **byte for byte**, procedural
   off, the curated anomaly still listed, the server up. A third world holds a hand-built **schema 2** file with one object state: it
   boots, `space activity` reports the record, and the file is **byte for byte unchanged** (nothing changed, so nothing was written).

- [ ] **Step 1:** write the witness (the slice 2 witness plus: a per-tick poll recording every distinct sky received, `anomaly`
  tracking, velocity from the player, and `report`), the script and the oracle; run it; read every screenshot and describe what a player
  sees in the evidence README. If the scene is not convincing (a glow too faint to see, a push that does nothing visible) change the
  look or the scene and re-run; do not edit the oracle to match.
- [ ] **Step 2:** `SPACE_DISCOVERY_EVIDENCE=1 scripts/space-discovery-smoke.sh` until every assertion passes; commit the evidence. Also
  re-run `scripts/space-content-smoke.sh` and `scripts/space-realization-smoke.sh` (their pack-count assertions are updated for the new
  curated object and type; each must still pass) and `scripts/dedicated-server-smoke.sh`.

---

### Task 14: Self-review, the whole build, the report

- [ ] Re-read the whole diff adversarially against the Review Focus list; list every mutation checked in the ledger.
- [ ] `./gradlew build --console=plain` green after the last code change; record the test count.
- [ ] `git status` clean; the evidence committed; the ledger complete.
