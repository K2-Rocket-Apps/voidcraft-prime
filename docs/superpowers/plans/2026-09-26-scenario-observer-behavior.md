# One-Command Scenario Observer Behavior Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development
> (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use
> checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stop `/voidcraftdev scenario dogfight|ambush|damage-control` from forcing the player who
started it into spectator mode and scripting their camera. The player who typed the command stays a
normal free-flying Creative observer: never moved, never targeted, and (best effort) unable to
accidentally break/place blocks on or operate the consoles of the scenario's own ships while it runs.
Their original game mode is restored when the scenario ends or is stopped.

**Architecture:** The existing `ScenarioStage` port (`voidcraft-application`) already separates "what
a scenario needs from Minecraft" from the engine-agnostic script framework in
`voidcraft-bootstrap.scenario`. Four new port methods are added — `secureObserver`,
`restoreObserverGameMode`, `guardFromObserver`, `clearObserverGuard` — implemented once in
`FabricScenarioStage` (real server) and once in `FakeScenarioStage` (tests). `ScenarioManager.start()`
calls `secureObserver` and registers its undo through the existing `ScenarioResources` RAII stack;
`ScenarioBuild.survey()`'s step calls `guardFromObserver` the moment the arena's volume is known, with
its own `ScenarioResources` undo. The existing camera-director machinery (`ScenarioBuild.watch`,
`ScenarioBuild.watchRunning`, `CombatSteps.cut`, and `ScenarioStage.placeObserver` /
`captureObserver` / `restoreObserver`) is untouched — it stays fully working, callable code — but the
three scenario scripts (`DogfightScenario`, `AmbushScenario`, `DamageControlScenario`) stop adding
those steps to their run, so nothing invokes it automatically any more.

**Tech Stack:** Java 17, Fabric API (`fabric-events-interaction-v0`, already a dependency), JUnit 5.
All six platform modules (including `voidcraft-adapter-fabric` and `voidcraft-bootstrap`) compile as
one Gradle project; the module boundary is enforced by
`verification/issue-2-architecture/rules/module-rules.txt` and the bytecode boundary check, not by
separate classpaths.

**Spec:** the user's request in this conversation (no separate spec file); acceptance criteria are
the seven numbered steps under "Acceptance test" there. Executors should re-read that message.

## Global Constraints

- Do not change `ScriptedCrew`, server-origin station seats, `StationGateway`, combat/domain logic,
  or authoritative simulation. Every change here lives in `voidcraft-application` (one new port
  surface), `voidcraft-adapter-fabric` (its implementation), and `voidcraft-bootstrap.scenario` (the
  engine-agnostic script framework and the three scenario scripts).
- `dev.voidcraft.bootstrap.scenario.*` must not import `net.minecraft`/`net.fabricmc`/`com.mojang` —
  not because the bytecode boundary check forbids it (it doesn't; `voidcraft-bootstrap` is a
  Minecraft-permitted module), but because every existing file in that package is deliberately
  Minecraft-free so it stays testable over `FakeScenarioStage`. Keep that convention.
- `voidcraft-adapter-fabric` may only reference `voidcraft-model`, `voidcraft-contract`,
  `voidcraft-application`, plus `net.minecraft`/`net.fabricmc`/`com.mojang`
  (`verification/issue-2-architecture/rules/module-rules.txt` lines 96-98, 192-194). It must not
  import anything from `voidcraft-bootstrap` — there is no `allow` edge for that direction, and one
  already exists the other way. This is why the new observer-guard and secure/restore state lives
  *inside* `FabricScenarioStage` (which `voidcraft-bootstrap` already holds and calls into), not in a
  callback supplied the other way.
- No new command-line flag. The camera director stays reachable only by code that calls
  `ScenarioBuild.watch`/`watchRunning` or `ScenarioStage.placeObserver` directly (as
  `ScenarioFrameworkTest.stopSaysSoWhenAShipWouldNotDeleteOrTheObserverIsOffline` already does) — not
  through any of the three shipped scenarios or a player-facing switch.
- Never teleport the player and never force spectator mode as part of the default scenario run.
  `secureObserver`/`restoreObserverGameMode` only ever call `ServerPlayer.setGameMode`, never
  `teleportTo`.
- The observer-ship guard covers the surveyed arena's volume (`ArenaSite.volume()`), not a
  per-ship VS lookup — see Review Focus below for why, and its limits.
- "The observer must not be considered a combat target" is already true today and no task changes
  it: `CombatSteps.designate`/`awaitLock` only ever designate a specific `ShipKey` the script names,
  never a nearby entity, and `CombatSteps.claims()` already scopes each side's damage claims to "the
  gunners of the other team, and nobody else — not its own side, not a player" (its own javadoc, in
  `CombatSteps.java`). Creative mode's own damage invulnerability (Task 2/3's `secureObserver`) is
  the belt-and-suspenders on top of that, for anything not routed through a damage claim at all (an
  explosion's blast, for instance). No task adds target-exclusion logic because none is missing.
- No task adds an `AttackEntityCallback` guard. Ships in this codebase are composed of ordinary
  blocks (consoles, hull, armour) through the physics engine, not attackable `Entity` objects a
  player could melee the way they would a mob, so there is nothing for it to protect that
  `PlayerBlockBreakEvents`/`AttackBlockCallback`/`UseBlockCallback` do not already cover. If a future
  scenario ever gives a ship an attackable entity component, that is new territory this plan does not
  anticipate and a reviewer should ask for it explicitly rather than assume Task 2 forgot it.

## Review Focus

- **Disconnect/reconnect while secured.** A player who disconnects mid-run must not be saved in
  Creative mode forever, and one who is offline when `/voidcraftdev scenario stop` runs must get
  their mode back on rejoin, not lost. Covered by mirroring the existing `observing`/`pendingRejoin`
  offline handling for the new `securing`/`pendingSecureRejoin` maps (Task 2), and exercised in Task 7's
  new `ScenarioFrameworkTest` case.
- **Console-take-over race before `ScriptedCrew` boards.** Between a ship's `-fit`/`-discovered` steps
  and its `board` step, its consoles exist but no crew has leased them yet; only the guard (active from
  the moment the arena is surveyed, before any ship exists) stops the observer from sitting down there
  first. Covered by Task 5 registering the guard as the very first thing after `survey()`, before any
  ship is built.
- **A second scenario run without a restart.** `ScenarioManager` allows starting again right after a
  stop; the guard and the secured game mode must both be cleared by the first run's cleanup so the
  second run's own `secureObserver`/`guardFromObserver` calls are not fighting stale state. Covered by
  Task 7's existing two-runs-back-to-back assertion in `DogfightScenarioIntegrationTest`, extended to
  check game mode and guard state after each stop.
- **The console-only case (no player).** `/voidcraftdev scenario dogfight 0 -60 0` from the server
  console has no player at all (`request.player()` is empty). `secureObserver`/`guardFromObserver`
  must not be called, and nothing must NPE. Covered by the existing `Optional::ifPresent` guard in
  Tasks 3 and 5 and exercised by `ScenarioFrameworkTest`'s existing console-request tests (no player
  UUID), which must keep passing unmodified.
- **The guard is coarse (arena volume, not ship-precise).** It also blocks the observer from
  breaking/placing the packed-ice pads and bare terrain inside the arena footprint, and it does
  nothing for a ship that (hypothetically) drifts outside the surveyed volume mid-fight. This is a
  documented, deliberate simplification (see Architecture) given VS ship-block ownership resolution
  lives in `voidcraft-adapter-vs`, which `voidcraft-adapter-fabric` may not depend on. Documented in
  the new `ScenarioStage.guardFromObserver` javadoc (Task 1) and in `docs/quick-combat-scenarios.md`
  (Task 8), not silently assumed.

---

## Task 1: `ScenarioStage` port — four new methods

**Files:**
- Modify: `modules/voidcraft-application/src/main/java/dev/voidcraft/application/scenario/ScenarioStage.java`

**Interfaces:**
- Produces: `Optional<ObserverSnapshot> secureObserver(UUID player)`,
  `boolean restoreObserverGameMode(ObserverSnapshot snapshot)`,
  `void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume)`,
  `void clearObserverGuard()` — every later task's implementer and caller uses exactly these four
  signatures.

- [ ] **Step 1: Add the four method declarations**

Insert immediately after the existing `restoreObserver` method (after the closing brace of the method
whose javadoc ends `@return true when they are back (now or earlier), false when it waits on their
rejoining`), and before the `announce` method:

```java
    /**
     * Captures a player's game mode and switches them to Creative, without moving them: a normal
     * free-flying observer who takes no fall, explosion or combat damage and cannot be knocked into
     * anything. Unlike {@link #placeObserver}, this never teleports and never sets Spectator.
     *
     * @param player the player
     * @return the snapshot to give to {@link #restoreObserverGameMode}, or empty when offline
     */
    Optional<ObserverSnapshot> secureObserver(UUID player);

    /**
     * Puts back only the game mode a snapshot recorded, and never moves the player. A player who is
     * offline now is put back when they rejoin, exactly as {@link #restoreObserver} does for its own
     * bookkeeping; the two are independent and a player may be tracked by at most one of them at a
     * time under how the scenario framework calls this port today.
     *
     * @param snapshot the snapshot {@link #secureObserver} returned
     * @return true when they are back (now or earlier), false when it waits on their rejoining
     */
    boolean restoreObserverGameMode(ObserverSnapshot snapshot);

    /**
     * Keeps one player from breaking or placing a block, or using a console, anywhere in a volume,
     * for as long as the guard stands. At most one guard is active at a time; a new one replaces
     * whatever the last one covered without needing a {@link #clearObserverGuard} first.
     *
     * <p>The volume is deliberately coarse — a run's whole surveyed arena, not a per-ship lookup —
     * because resolving "which physics-engine ship owns this block" is knowledge this stage does not
     * have and must not gain: {@link dev.voidcraft.application.scenario.ScenarioShipFactory} is
     * already the seam that keeps Valkyrien Skies types out of it. A ship that ends up outside the
     * guarded volume is not protected by it.
     *
     * @param player the player to keep out
     * @param dimension where the volume is
     * @param volume the block volume, inclusive on every face
     */
    void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume);

    /** Lifts whatever {@link #guardFromObserver} last set. Safe to call when nothing is guarded. */
    void clearObserverGuard();

```

- [ ] **Step 2: Add the `BlockRegion` import**

`BlockRegion` is not yet imported in this file (only `BlockTypeId`, `ShipKey`, `DimensionKey`,
`WorldPoint` are, from `dev.voidcraft.model.space`/`dev.voidcraft.model.block`/`dev.voidcraft.model.ship`).
Add, keeping the existing alphabetical import block:

```java
import dev.voidcraft.model.space.BlockRegion;
```

- [ ] **Step 3: Compile the module to check for errors**

Run (all Gradle/build commands in this plan go through the VM's routed execution — see the session's
own tool notes, not a plain local shell):

```bash
./gradlew :voidcraft-application:compileJava --console=plain -q
```

Expected: fails, because nothing implements the four new abstract methods yet — `FabricScenarioStage`
and `FakeScenarioStage` are compiled together with the platform sources, so the failure surfaces as
"is not abstract and does not override abstract method" on both. That is expected until Tasks 2 and 3
land; do not treat it as this task's own failure. Confirm specifically that the *only* new errors
name `FabricScenarioStage`/`FakeScenarioStage` missing the four new methods, and that
`ScenarioStage.java` itself has no syntax error reported against it.

- [ ] **Step 4: Commit**

```bash
git add modules/voidcraft-application/src/main/java/dev/voidcraft/application/scenario/ScenarioStage.java
git commit -m "scenario: add observer-securing and ship-guard port methods"
```

---

## Task 2: `FabricScenarioStage` — implement the four methods

**Files:**
- Modify: `modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/scenario/FabricScenarioStage.java`

**Interfaces:**
- Consumes: `ScenarioStage.ObserverSnapshot(UUID player, DimensionKey dimension, WorldPoint position, float yaw, float pitch, String gameMode)` (existing record).
- Produces: the four `ScenarioStage` methods from Task 1, fully working against a real server.

- [ ] **Step 1: Extract the existing snapshot-building code into a private helper**

This is a pure refactor — same behavior, so `captureObserver`'s existing callers and tests are
unaffected. Replace the current `captureObserver` method body:

```java
    @Override
    public Optional<ObserverSnapshot> captureObserver(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return Optional.empty();
        }
        ResourceLocation dimension = online.serverLevel().dimension().location();
        ObserverSnapshot snapshot = new ObserverSnapshot(player,
                new DimensionKey(dimension.getNamespace(), dimension.getPath()),
                new WorldPoint(online.getX(), online.getY(), online.getZ()),
                online.getYRot(), online.getXRot(), online.gameMode.getGameModeForPlayer().getName());
        observing.put(player, snapshot);
        return Optional.of(snapshot);
    }
```

with:

```java
    @Override
    public Optional<ObserverSnapshot> captureObserver(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return Optional.empty();
        }
        ObserverSnapshot snapshot = snapshotOf(online);
        observing.put(player, snapshot);
        return Optional.of(snapshot);
    }

    private static ObserverSnapshot snapshotOf(ServerPlayer online) {
        ResourceLocation dimension = online.serverLevel().dimension().location();
        return new ObserverSnapshot(online.getUUID(),
                new DimensionKey(dimension.getNamespace(), dimension.getPath()),
                new WorldPoint(online.getX(), online.getY(), online.getZ()),
                online.getYRot(), online.getXRot(), online.gameMode.getGameModeForPlayer().getName());
    }
```

- [ ] **Step 2: Add the two new observer-tracking maps, next to `observing`/`pendingRejoin`**

Change:

```java
    /** Observers being moved, by player: what to put back. */
    private final Map<UUID, ObserverSnapshot> observing = new HashMap<>();

    /** Observers who were offline when the run was stopped: put back when they rejoin. */
    private final Map<UUID, ObserverSnapshot> pendingRejoin = new HashMap<>();
```

to:

```java
    /** Observers being moved, by player: what to put back. */
    private final Map<UUID, ObserverSnapshot> observing = new HashMap<>();

    /** Observers who were offline when the run was stopped: put back when they rejoin. */
    private final Map<UUID, ObserverSnapshot> pendingRejoin = new HashMap<>();

    /** Observers whose game mode alone is being kept safe, by player: what to put back. */
    private final Map<UUID, ObserverSnapshot> securing = new HashMap<>();

    /** Secured observers who were offline when the run stopped: put back when they rejoin. */
    private final Map<UUID, ObserverSnapshot> pendingSecureRejoin = new HashMap<>();

    /** The one active ship guard, if any. */
    private volatile Guard guard;

    /** One player kept off one volume. */
    private record Guard(UUID player, DimensionKey dimension, BlockRegion volume) {
    }
```

- [ ] **Step 3: Extend `leaving`/`joined` to also cover the secured (game-mode-only) tracking**

Replace the existing `leaving`/`joined` methods:

```java
    private void leaving(ServerPlayer player) {
        ObserverSnapshot snapshot = observing.remove(player.getUUID());
        if (snapshot != null && apply(player, snapshot)) {
            LOGGER.info("scenario observer {} left; put back where they were before they are saved",
                    player.getGameProfile().getName());
        }
    }

    private void joined(ServerPlayer player) {
        ObserverSnapshot snapshot = pendingRejoin.remove(player.getUUID());
        if (snapshot == null) {
            return;
        }
        // JOIN fires inside placeNewPlayer, before the player is added to their level; moving them
        // across dimensions there would add them to two. Do it once the join has finished.
        server.execute(() -> {
            ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
            if (online != null && apply(online, snapshot)) {
                online.sendSystemMessage(Component.literal("The scenario you were watching was stopped; you are"
                        + " back where you were when it started."));
            }
        });
    }
```

with:

```java
    private void leaving(ServerPlayer player) {
        ObserverSnapshot snapshot = observing.remove(player.getUUID());
        if (snapshot != null && apply(player, snapshot)) {
            LOGGER.info("scenario observer {} left; put back where they were before they are saved",
                    player.getGameProfile().getName());
        }
        ObserverSnapshot secured = securing.remove(player.getUUID());
        if (secured != null) {
            applyGameMode(player, secured);
            LOGGER.info("scenario observer {} left; game mode put back before they are saved",
                    player.getGameProfile().getName());
        }
    }

    private void joined(ServerPlayer player) {
        ObserverSnapshot snapshot = pendingRejoin.remove(player.getUUID());
        if (snapshot != null) {
            // JOIN fires inside placeNewPlayer, before the player is added to their level; moving
            // them across dimensions there would add them to two. Do it once the join has finished.
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
                if (online != null && apply(online, snapshot)) {
                    online.sendSystemMessage(Component.literal("The scenario you were watching was stopped; you are"
                            + " back where you were when it started."));
                }
            });
        }
        ObserverSnapshot secured = pendingSecureRejoin.remove(player.getUUID());
        if (secured != null) {
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(secured.player());
                if (online != null) {
                    applyGameMode(online, secured);
                    online.sendSystemMessage(Component.literal("The scenario you were watching was stopped; your"
                            + " game mode is back to what it was."));
                }
            });
        }
    }
```

- [ ] **Step 4: Implement the four new methods**

Add after `restoreObserver` (after its closing brace, before the private `apply` helper):

```java
    @Override
    public Optional<ObserverSnapshot> secureObserver(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return Optional.empty();
        }
        ObserverSnapshot snapshot = snapshotOf(online);
        securing.put(player, snapshot);
        online.setGameMode(GameType.CREATIVE);
        return Optional.of(snapshot);
    }

    @Override
    public boolean restoreObserverGameMode(ObserverSnapshot snapshot) {
        if (securing.remove(snapshot.player()) == null) {
            // Put back already, when they left.
            return true;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
        if (online == null) {
            pendingSecureRejoin.put(snapshot.player(), snapshot);
            return false;
        }
        applyGameMode(online, snapshot);
        return true;
    }

    @Override
    public void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume) {
        guard = new Guard(player, dimension, volume);
    }

    @Override
    public void clearObserverGuard() {
        guard = null;
    }

```

- [ ] **Step 5: Add the `applyGameMode` helper next to the existing `apply` helper**

Change:

```java
    private boolean apply(ServerPlayer player, ObserverSnapshot snapshot) {
        ServerLevel level = level(snapshot.dimension());
        if (level == null) {
            return false;
        }
        GameType mode = GameType.byName(snapshot.gameMode(), GameType.SURVIVAL);
        player.teleportTo(level, snapshot.position().x(), snapshot.position().y(), snapshot.position().z(),
                snapshot.yaw(), snapshot.pitch());
        player.setGameMode(mode);
        return true;
    }
```

to (unchanged, plus the new helper immediately after it):

```java
    private boolean apply(ServerPlayer player, ObserverSnapshot snapshot) {
        ServerLevel level = level(snapshot.dimension());
        if (level == null) {
            return false;
        }
        GameType mode = GameType.byName(snapshot.gameMode(), GameType.SURVIVAL);
        player.teleportTo(level, snapshot.position().x(), snapshot.position().y(), snapshot.position().z(),
                snapshot.yaw(), snapshot.pitch());
        player.setGameMode(mode);
        return true;
    }

    private static void applyGameMode(ServerPlayer player, ObserverSnapshot snapshot) {
        player.setGameMode(GameType.byName(snapshot.gameMode(), GameType.SURVIVAL));
    }
```

- [ ] **Step 6: Register the block/console guard's Fabric callbacks**

Add these imports, alongside the existing `net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents`
import:

```java
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
```

(`BlockPos`, `GameType`, `BlockRegion`, `DimensionKey` are already imported.)

Change `registerHooks()` from:

```java
    private static synchronized void registerHooks() {
        if (hooksRegistered) {
            return;
        }
        hooksRegistered = true;
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            FabricScenarioStage stage = current;
            if (stage != null && stage.server == server) {
                stage.leaving(handler.getPlayer());
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            FabricScenarioStage stage = current;
            if (stage != null && stage.server == server) {
                stage.joined(handler.getPlayer());
            }
        });
    }
```

to:

```java
    private static synchronized void registerHooks() {
        if (hooksRegistered) {
            return;
        }
        hooksRegistered = true;
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            FabricScenarioStage stage = current;
            if (stage != null && stage.server == server) {
                stage.leaving(handler.getPlayer());
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            FabricScenarioStage stage = current;
            if (stage != null && stage.server == server) {
                stage.joined(handler.getPlayer());
            }
        });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> !guarded(level, player, pos));
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) ->
                guarded(level, player, pos) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) ->
                guarded(level, player, hitResult.getBlockPos()) ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    /**
     * Whether a scenario is guarding this exact position from this exact player right now.
     *
     * <p>Checked directly against the current server's stage rather than through any scenario
     * object, because these are global Fabric callbacks registered once per process: any world
     * event, on any server this process ever hosts, runs through here.
     */
    private static boolean guarded(Level level, Player player, BlockPos pos) {
        FabricScenarioStage stage = current;
        if (stage == null || level.isClientSide() || !(level instanceof ServerLevel serverLevel)
                || serverLevel.getServer() != stage.server) {
            return false;
        }
        Guard active = stage.guard;
        if (active == null || !active.player().equals(player.getUUID())) {
            return false;
        }
        ResourceLocation here = serverLevel.dimension().location();
        if (!here.getNamespace().equals(active.dimension().namespace())
                || !here.getPath().equals(active.dimension().path())) {
            return false;
        }
        BlockCell min = active.volume().min();
        BlockCell max = active.volume().max();
        return pos.getX() >= min.x() && pos.getX() <= max.x()
                && pos.getY() >= min.y() && pos.getY() <= max.y()
                && pos.getZ() >= min.z() && pos.getZ() <= max.z();
    }
```

- [ ] **Step 7: Compile**

```bash
./gradlew :voidcraft-adapter-fabric:compileJava --console=plain -q
```

Expected: still fails on `FakeScenarioStage` (Task 3 not done yet) but no longer on
`FabricScenarioStage`. If `PlayerBlockBreakEvents`, `AttackBlockCallback` or `UseBlockCallback`
cannot be resolved, check the exact package — they are all
`net.fabricmc.fabric.api.event.player.*` in this Fabric API version; do not guess a different
package.

- [ ] **Step 8: Commit**

```bash
git add modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/scenario/FabricScenarioStage.java
git commit -m "scenario(fabric): secure/restore observer game mode and guard scenario ships"
```

---

## Task 3: `FakeScenarioStage` — test-double implementation

**Files:**
- Modify: `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/scenario/FakeScenarioStage.java`

**Interfaces:**
- Consumes: same `ScenarioStage` contract as Task 2.
- Produces: `String gameModeOf(UUID player)`, `boolean observerGuarded(UUID player)`,
  `Optional<BlockRegion> guardVolume()` — query helpers Task 7's tests call.

- [ ] **Step 1: Add the new fields**

Change:

```java
    private final Map<UUID, ObserverSnapshot> observers = new HashMap<>();
    private final Map<UUID, WorldPoint> placed = new HashMap<>();
```

to:

```java
    private final Map<UUID, ObserverSnapshot> observers = new HashMap<>();
    private final Map<UUID, WorldPoint> placed = new HashMap<>();
    private final Map<UUID, String> gameModes = new HashMap<>();
    private final Map<UUID, ObserverSnapshot> securing = new HashMap<>();
    private final Map<UUID, ObserverSnapshot> pendingSecureRejoin = new HashMap<>();
    private Guard guard;

    /** One player kept off one volume, mirroring {@code FabricScenarioStage.Guard}. */
    private record Guard(UUID player, DimensionKey dimension, BlockRegion volume) {
    }
```

- [ ] **Step 2: Extend `comeOnline` to also settle a pending secured rejoin**

Change:

```java
    void comeOnline(UUID player) {
        offline.remove(player);
        ObserverSnapshot pending = pendingRejoin.remove(player);
        if (pending != null) {
            placed.remove(player);
        }
    }
```

to:

```java
    void comeOnline(UUID player) {
        offline.remove(player);
        ObserverSnapshot pending = pendingRejoin.remove(player);
        if (pending != null) {
            placed.remove(player);
        }
        ObserverSnapshot pendingSecure = pendingSecureRejoin.remove(player);
        if (pendingSecure != null) {
            gameModes.put(player, pendingSecure.gameMode());
        }
    }
```

- [ ] **Step 3: Implement the four new port methods**

Add after `restoreObserver` (after its closing brace, before `announce`):

```java
    @Override
    public Optional<ObserverSnapshot> secureObserver(UUID player) {
        if (offline.contains(player)) {
            return Optional.empty();
        }
        String before = gameModes.getOrDefault(player, "survival");
        ObserverSnapshot snapshot = new ObserverSnapshot(player, FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, SURFACE_Y + 1, 0.5), 0f, 0f, before);
        securing.put(player, snapshot);
        gameModes.put(player, "creative");
        return Optional.of(snapshot);
    }

    @Override
    public boolean restoreObserverGameMode(ObserverSnapshot snapshot) {
        if (securing.remove(snapshot.player()) == null) {
            return true;
        }
        if (offline.contains(snapshot.player())) {
            pendingSecureRejoin.put(snapshot.player(), snapshot);
            return false;
        }
        gameModes.put(snapshot.player(), snapshot.gameMode());
        return true;
    }

    @Override
    public void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume) {
        guard = new Guard(player, dimension, volume);
    }

    @Override
    public void clearObserverGuard() {
        guard = null;
    }

```

- [ ] **Step 4: Add the query helpers, next to `observerMoved`/`observerAt`**

Change:

```java
    boolean observerMoved(UUID player) {
        return placed.containsKey(player);
    }

    Optional<WorldPoint> observerAt(UUID player) {
        return Optional.ofNullable(placed.get(player));
    }
```

to:

```java
    boolean observerMoved(UUID player) {
        return placed.containsKey(player);
    }

    Optional<WorldPoint> observerAt(UUID player) {
        return Optional.ofNullable(placed.get(player));
    }

    String gameModeOf(UUID player) {
        return gameModes.getOrDefault(player, "survival");
    }

    boolean observerGuarded(UUID player) {
        return guard != null && guard.player().equals(player);
    }

    Optional<BlockRegion> guardVolume() {
        return Optional.ofNullable(guard).map(Guard::volume);
    }
```

- [ ] **Step 5: Compile and run the existing bootstrap scenario tests**

```bash
./gradlew :voidcraft-bootstrap:compileTestJava --console=plain -q
./gradlew :voidcraft-bootstrap:test --tests "dev.voidcraft.bootstrap.scenario.*" --console=plain -q
```

Expected: compiles clean. Tests should all still pass at this point — Tasks 1-3 only add unused
capability; nothing calls `secureObserver`/`guardFromObserver` yet, so no existing scenario's
behavior has changed.

- [ ] **Step 6: Commit**

```bash
git add modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/scenario/FakeScenarioStage.java
git commit -m "scenario(test): fake stage support for secured game mode and ship guards"
```

---

## Task 4: `ScenarioManager` — secure the observer at start, restore at cleanup

**Files:**
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/ScenarioManager.java`

**Interfaces:**
- Consumes: `ScenarioStage.secureObserver(UUID)` → `Optional<ObserverSnapshot>`,
  `ScenarioStage.restoreObserverGameMode(ObserverSnapshot)` (Task 1), `ScenarioResources.hold(String, Runnable)`
  (existing).

- [ ] **Step 1: Secure the observer right after the run begins**

Change, in `start(String id, ScenarioStartRequest request)`:

```java
        runs++;
        ScenarioContext context = new ScenarioContext(
                runs, "scenario-" + runs + "-" + definition.id(), systems, stage, request);
        ScenarioRun run = new ScenarioRun(definition, context, systems.now().tick());
        run.begin();
        active = run;
```

to:

```java
        runs++;
        ScenarioContext context = new ScenarioContext(
                runs, "scenario-" + runs + "-" + definition.id(), systems, stage, request);
        ScenarioRun run = new ScenarioRun(definition, context, systems.now().tick());
        run.begin();
        active = run;
        request.player().ifPresent(player -> stage.secureObserver(player).ifPresent(before ->
                context.resources().hold("observer game mode (" + before.gameMode() + ")",
                        () -> stage.restoreObserverGameMode(before))));
```

- [ ] **Step 2: Reword the cleanup summary line so it no longer claims the camera moved**

Change, in `cleanUp(ScenarioRun run)`:

```java
        if (failures.isEmpty()) {
            lines.add("Cleanup complete: ships, pads, force-loads and the camera were returned.");
        } else {
```

to:

```java
        if (failures.isEmpty()) {
            lines.add("Cleanup complete: ships, pads, force-loads and the observer were returned.");
        } else {
```

(This keeps the `"Cleanup complete: ships, pads"` prefix `scripts/combat-scenarios-live.sh` greps
for — only the tail changes.)

- [ ] **Step 3: Run the bootstrap scenario tests**

```bash
./gradlew :voidcraft-bootstrap:test --tests "dev.voidcraft.bootstrap.scenario.*" --console=plain -q
```

Expected: still all green. `request.player()` is present in every existing scenario test that names
`PLAYER`, so `secureObserver` now fires for them too, setting `FakeScenarioStage`'s simulated game
mode to `"creative"` — no existing assertion checks game mode yet, so nothing should fail. If
something does fail, read the failure before assuming it is spurious: it most likely means an
existing test's `manager.stop()` path is not reaching `cleanUp` (e.g. a test that never stops), which
would also have been true before this change.

- [ ] **Step 4: Commit**

```bash
git add modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/ScenarioManager.java
git commit -m "scenario: secure the observer's game mode for the run's lifetime"
```

---

## Task 5: `ScenarioBuild.survey()` — guard the arena the moment it is known

**Files:**
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/ScenarioBuild.java`

**Interfaces:**
- Consumes: `ScenarioStage.guardFromObserver(UUID, DimensionKey, BlockRegion)`,
  `ScenarioStage.clearObserverGuard()` (Task 1), `ArenaSite.volume()` (existing),
  `ScenarioContext.dimension()`/`request()`/`resources()` (existing).

- [ ] **Step 1: Register the guard right after the site is recorded**

Change, inside `survey()`'s poll function:

```java
                    ctx.site(site.orElseThrow());
                    run.beat("Arena: " + site.orElseThrow() + " (" + plan.spanX() + " x " + plan.spanZ()
                            + " blocks, pads at y=" + site.orElseThrow().padY() + "; " + loading.value.chunks().size()
                            + " chunks kept loaded)");
                    return StepOutcome.DONE;
```

to:

```java
                    ctx.site(site.orElseThrow());
                    ctx.request().player().ifPresent(player -> {
                        ctx.stage().guardFromObserver(player, ctx.dimension(), site.orElseThrow().volume());
                        ctx.resources().hold("observer ship guard", () -> ctx.stage().clearObserverGuard());
                    });
                    run.beat("Arena: " + site.orElseThrow() + " (" + plan.spanX() + " x " + plan.spanZ()
                            + " blocks, pads at y=" + site.orElseThrow().padY() + "; " + loading.value.chunks().size()
                            + " chunks kept loaded)");
                    return StepOutcome.DONE;
```

- [ ] **Step 2: Run the bootstrap scenario tests**

```bash
./gradlew :voidcraft-bootstrap:test --tests "dev.voidcraft.bootstrap.scenario.*" --console=plain -q
```

Expected: still all green (nothing yet asserts on the guard).

- [ ] **Step 3: Commit**

```bash
git add modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/ScenarioBuild.java
git commit -m "scenario: guard the surveyed arena from its observer as soon as it exists"
```

---

## Task 6: Stop the three scenarios from scripting the camera automatically

**Files:**
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/DogfightScenario.java`
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/AmbushScenario.java`
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/DamageControlScenario.java`

**Interfaces:**
- Consumes: nothing new. `ScenarioBuild.watch`, `CombatSteps.cut`, `FleetGeometry` are all left
  exactly as they are — this task only removes call sites, not the methods themselves.

- [ ] **Step 1: `DogfightScenario.java` — remove the four automatic camera steps**

Remove this line (right after `steps.add(ScenarioBuild.survey());`):

```java
        steps.add(ScenarioBuild.watch("watch-build",
                r -> centreOf(r.context().requireSite().cell(-34, 22, -38)),
                r -> centreOf(r.context().requireSite().cell(0, 8, 0))));
```

Remove this line (right after the `"raider-arrives"` beat step):

```java
        steps.add(CombatSteps.cut("watch-raider", raider, resolute, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

Remove this line (right after `steps.add(CombatSteps.launch("resolute-torpedo", resolute, raider));`):

```java
        steps.add(CombatSteps.cut("watch-resolute", resolute, raider, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

Remove this line (right before the `"volley"` step, after the damage-control step):

```java
        steps.add(CombatSteps.cut("watch-raider-again", raider, resolute, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

After these four removals, `fleet` has no other reader in this file (confirmed by grepping `fleet` in
`DogfightScenario.java` before writing this plan: its only uses are the three removed `cut(...)`
calls). Remove its declaration line too:

```java
        List<CrewedShip> fleet = List.of(resolute, raider);
```

Do not remove `resolute`/`raider` themselves; both are used by the surrounding
board/designate/fire/launch/repair steps that stay.

- [ ] **Step 2: `AmbushScenario.java` — remove its four automatic camera steps**

Remove (right after `steps.add(ScenarioBuild.survey());`):

```java
        steps.add(ScenarioBuild.watch("watch-build",
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(-34, 22, -38)),
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(0, 8, 0))));
```

Remove (right before `steps.add(CombatSteps.awaitContact("warden-sees-a", warden, raiderA, ScanTier.DEEP));`):

```java
        steps.add(CombatSteps.cut("watch-warden", warden, raiderB, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

Remove (right before `steps.add(CombatSteps.designate("warden-designate-a", warden, raiderA));`):

```java
        steps.add(CombatSteps.cut("watch-a", raiderA, warden, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

Remove (right before `steps.add(CombatSteps.designate("warden-designate-b", warden, raiderB));`):

```java
        steps.add(CombatSteps.cut("watch-b", raiderB, warden, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

`fleet` has no other reader in this file either (confirmed by grepping `fleet` in
`AmbushScenario.java`: only the three removed `cut(...)` calls use it — `peakInFlight`'s monitor loop
reads `r.context().ships()`, not `fleet`). Remove its declaration line too:

```java
        List<CrewedShip> fleet = List.of(warden, raiderA, raiderB);
```

- [ ] **Step 3: `DamageControlScenario.java` — remove its three automatic camera steps**

Remove (right after `steps.add(ScenarioBuild.survey());`):

```java
        steps.add(ScenarioBuild.watch("watch-build",
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(-34, 22, -38)),
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(0, 8, 0))));
```

Remove (right before `steps.add(CombatSteps.awaitContact("raider-sensors", raider, resolute, ScanTier.DEEP));`):

```java
        steps.add(CombatSteps.cut("watch-resolute", resolute, raider, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

Remove (right before `steps.add(CombatSteps.awaitContact("resolute-sensors", resolute, raider, ScanTier.DEEP));`):

```java
        steps.add(CombatSteps.cut("watch-raider", raider, resolute, fleet, CombatSteps.SHOT_HOLD_TICKS));
```

`fleet` has no other reader in this file (confirmed by grepping `fleet` in
`DamageControlScenario.java`: only these two removed `cut(...)` calls use it). Remove its declaration
line too:

```java
        List<CrewedShip> fleet = List.of(resolute, raider);
```

- [ ] **Step 4: Compile**

```bash
./gradlew :voidcraft-bootstrap:compileJava --console=plain -q
```

Expected: clean compile. An "unused variable" is a warning, not a compile error, in this codebase's
javac configuration — but remove any `fleet` that Steps 1-3 identified as now-dead rather than leaving
it, per the project's own no-dead-code convention.

- [ ] **Step 5: Run the bootstrap scenario tests — expect exactly one new failure per scenario, and read why**

```bash
./gradlew :voidcraft-bootstrap:test --tests "dev.voidcraft.bootstrap.scenario.*" --console=plain -q
```

Expected: `DogfightScenarioIntegrationTest`, `AmbushScenarioIntegrationTest`,
`DamageControlScenarioIntegrationTest` should all still report `COMPLETED`/the right outcome — the
camera cuts never gated any combat step, they only moved the fake stage's `placed` map, so removing
them must not change when sensors resolve, locks settle or damage lands. If any of the three now
fails or times out, stop and diagnose before continuing (systematic-debugging territory): it means a
camera step was incidentally providing timing this plan did not account for, which the next task's
tests must then capture correctly rather than paper over.

- [ ] **Step 6: Commit**

```bash
git add modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/DogfightScenario.java \
        modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/AmbushScenario.java \
        modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/DamageControlScenario.java
git commit -m "scenario: stop scripting the observer's camera during the default run"
```

---

## Task 7: Focused tests — prove the new observer behavior directly

**Files:**
- Modify: `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/scenario/DogfightScenarioIntegrationTest.java`
- Modify: `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/scenario/ScenarioFrameworkTest.java`

**Interfaces:**
- Consumes: `FakeScenarioStage.gameModeOf(UUID)`, `observerGuarded(UUID)`, `guardVolume()` (Task 3).

- [ ] **Step 1: Strengthen `DogfightScenarioIntegrationTest`'s shared cleanup assertion**

Change `assertNothingLeft`:

```java
    static void assertNothingLeft(
            ScenarioHarness harness, FakeScenarioStage stage, List<CrewSeat> seats, java.util.UUID player) {
        assertEquals(0, stage.forcedChunks(), "force-loads");
        assertEquals(0, stage.padsStanding(), "pads");
        assertEquals(0, stage.worldBlocks(), "pad blocks");
        assertEquals(0, stage.liveShips(), "ships");
        assertFalse(stage.observerMoved(player), "the observer is back where they were");
        assertEquals(0, harness.roster.size(), "enlisted crew");
        assertEquals(0, harness.protection.scoped().size(), "scoped damage claims");
        assertEquals(0, harness.scenarioDamage.size(), "damage watches");
        assertFalse(seats.isEmpty());
        for (CrewSeat seat : seats) {
            assertFalse(harness.stationGateway.sessionInContext(seat.session()), "seat " + seat + " still open");
        }
    }
```

to:

```java
    static void assertNothingLeft(
            ScenarioHarness harness, FakeScenarioStage stage, List<CrewSeat> seats, java.util.UUID player) {
        assertEquals(0, stage.forcedChunks(), "force-loads");
        assertEquals(0, stage.padsStanding(), "pads");
        assertEquals(0, stage.worldBlocks(), "pad blocks");
        assertEquals(0, stage.liveShips(), "ships");
        assertFalse(stage.observerMoved(player), "the observer is back where they were");
        assertEquals("survival", stage.gameModeOf(player), "the observer's game mode is back to survival");
        assertFalse(stage.observerGuarded(player), "the ship guard is lifted");
        assertEquals(0, harness.roster.size(), "enlisted crew");
        assertEquals(0, harness.protection.scoped().size(), "scoped damage claims");
        assertEquals(0, harness.scenarioDamage.size(), "damage watches");
        assertFalse(seats.isEmpty());
        for (CrewSeat seat : seats) {
            assertFalse(harness.stationGateway.sessionInContext(seat.session()), "seat " + seat + " still open");
        }
    }
```

- [ ] **Step 2: Assert the observer was actually secured and guarded while the fight ran**

In `theDogfightRunsFromOneCommandToADisabledRaider()`, immediately after the existing line
`harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());` add nothing there (the run has
already ended by then — too late to see the mid-run state). Instead, add a second, earlier wait right
before that line. Change:

```java
        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
```

to:

```java
        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        assertEquals("creative", stage.gameModeOf(PLAYER), "secured to Creative as soon as the run starts");
        harness.runUntil(manager, 400, () -> run.context().site().isPresent());
        assertTrue(stage.observerGuarded(PLAYER), "the arena is guarded once it is surveyed");
        assertFalse(stage.observerMoved(PLAYER), "surveying the arena never moves the observer");
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
        assertFalse(stage.observerMoved(PLAYER), "the whole run never moved the observer");
```

- [ ] **Step 3: Add a focused `ScenarioFrameworkTest` case for the offline/rejoin edge of the secured
  (not the director's) flow**

Find `stopSaysSoWhenAShipWouldNotDeleteOrTheObserverIsOffline` in
`modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/scenario/ScenarioFrameworkTest.java`
and add a new test directly after it (same file, same class):

```java
    @Test
    void securedGameModeSurvivesADisconnectAndIsRestoredOnRejoin() {
        ScenarioManager manager = manager(script("secured", run -> List.of(ScenarioBuild.survey(),
                ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""))));
        manager.start("secured", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20, () -> run.context().site().isPresent());
        assertEquals("creative", stage.gameModeOf(PLAYER));
        assertTrue(stage.observerGuarded(PLAYER));

        stage.goOffline(PLAYER);
        manager.stop();
        assertEquals("creative", stage.gameModeOf(PLAYER), "still creative: put back only when they rejoin");
        assertFalse(stage.observerGuarded(PLAYER), "the guard lifts immediately even though they are offline");

        stage.comeOnline(PLAYER);
        assertEquals("survival", stage.gameModeOf(PLAYER), "put back on rejoin");
    }
```

Confirm `request()` (the test class's existing helper building a default `ScenarioStartRequest`) uses
`PLAYER` as its player and `FakeShipWorld.OVERWORLD` as its dimension — read the existing
`request()`/`manager(ScenarioDefinition)` helpers in this file before adding the test, since this new
test reuses them exactly as `stopSaysSoWhenAShipWouldNotDeleteOrTheObserverIsOffline` does.

- [ ] **Step 4: Run the full bootstrap test suite**

```bash
./gradlew :voidcraft-bootstrap:test --console=plain -q
```

Expected: all green, including the three scenario integration tests and both `ScenarioFrameworkTest`
cases from this task.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/scenario/DogfightScenarioIntegrationTest.java \
        modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/scenario/ScenarioFrameworkTest.java
git commit -m "scenario(test): cover secured game mode, ship guard, and their offline/rejoin edges"
```

---

## Task 8: Update the two living docs that describe the old behavior

**Files:**
- Modify: `docs/quick-combat-scenarios.md`
- Modify: `docs/dev-commands.md`

**Interfaces:** none (prose only).

- [ ] **Step 1: `docs/quick-combat-scenarios.md` — the opening paragraph**

Change:

```
Start a server with `-Dvoidcraft.devCommands=true`, stand somewhere with open sky, and type one
command. The scenario surveys an empty arena beside you, builds the ships, seats scripted crews at
their consoles, puts you in spectator mode where you can see the fight, and runs the engagement to
an outcome it reads from committed server state. Nothing else needs typing, pasting or scripting.
```

to:

```
Start a server with `-Dvoidcraft.devCommands=true`, stand somewhere with open sky, and type one
command. The scenario surveys an empty arena beside you, builds the ships, seats scripted crews at
their consoles, and runs the engagement to an outcome it reads from committed server state. You stay
exactly where you are, in Creative, free to fly and watch from anywhere; nothing else needs typing,
pasting or scripting.
```

- [ ] **Step 2: the "gives back everything" paragraph**

Change:

```
The suite needs permission level 4 (`/op`). One scenario runs at a time. A finished or failed
scenario leaves its battlefield standing so you can look at it with the rest of `/voidcraftdev` —
`inspect shield`, `inspect power`, `inspect component <ship> <type>` all work on its ships, whose
ids `status` prints. `stop` removes the ships, the ice pads and the force-loads, closes the crews'
seats, revokes the damage claims it granted, and puts you back where you were, in the game mode you
were in. You can start again straight away; no restart is needed.
```

to:

```
The suite needs permission level 4 (`/op`). One scenario runs at a time. A finished or failed
scenario leaves its battlefield standing so you can look at it with the rest of `/voidcraftdev` —
`inspect shield`, `inspect power`, `inspect component <ship> <type>` all work on its ships, whose
ids `status` prints. `stop` removes the ships, the ice pads and the force-loads, closes the crews'
seats, revokes the damage claims it granted, and puts your game mode back to what it was before you
started. You are never moved, so there is nowhere to put back. You can start again straight away; no
restart is needed.
```

- [ ] **Step 3: replace the whole "What you see" section**

Change:

```
## What you see

You are switched to spectator mode and moved to a vantage point. The camera cuts to whichever ship
is about to act or be hit, and back to a wide shot for exchanges. Every cut keeps every ship within
120 m of you, because the client only receives ships within Valkyrien Skies' default 128 m load
distance and a beam is drawn from its mount on a ship the client must have. Progress arrives as
chat lines tagged with the scenario, one per event that matters — a shield collapsing, a conduit
destroyed, an alert raised or cleared, a repair finished — never one per tick.
```

to:

```
## What you see

You are switched to Creative where you stand — never moved, never spectator — so you can fly freely
and watch both ships from any angle you like; you take no fall, explosion or combat damage while a
scenario is loose in the world. Nothing about you is used by the fight: you are never seated at a
console and never a target. While the arena stands, you cannot break or place a block, or open a
console, anywhere inside it — a best-effort guard against bumping the scenario's own ships and
consoles by accident, not a precise per-ship check, so it also covers the ice pads and bare ground
inside the arena's footprint. Everything outside that footprint works normally. Progress arrives as
chat lines tagged with the scenario, one per event that matters — a shield collapsing, a conduit
destroyed, an alert raised or cleared, a repair finished — never one per tick.

A scripted camera director exists in the code (`ScenarioBuild.watch`/`watchRunning`,
`CombatSteps.cut`) and still works if something calls it directly, but none of the three shipped
scenarios do; it is not wired to any command.
```

- [ ] **Step 4: the "Things worth knowing" bullets**

Change:

```
- The pads are packed ice, which is opaque: while a battlefield stands, the ground under it is
  dark. A pad can float well above a base when the footprint has something tall in it.
- A dogfight holds about 130 chunks force-loaded for the arena and 49 for each ship's shipyard; an
  ambush about 340 in all. They are released on `stop`. `forceload query` lists them.
- Until you `stop`, every camera cut moves you again; you are a spectator for the whole run.
- If you disconnect while watching, you are put back where you started, in your own game mode,
  before the server saves you. If you were offline when someone else stopped the scenario, you are
  put back when you rejoin.
- A server crash mid-scenario cannot run the cleanup. Afterwards, the ships are the ones whose slug
  starts `voidcraft-scenario-` (`/vs delete @v[slug=...]`), `forceload query` shows the forced
  chunks, and the observer may need `/gamemode`.
```

to:

```
- The pads are packed ice, which is opaque: while a battlefield stands, the ground under it is
  dark. A pad can float well above a base when the footprint has something tall in it.
- A dogfight holds about 130 chunks force-loaded for the arena and 49 for each ship's shipyard; an
  ambush about 340 in all. They are released on `stop`. `forceload query` lists them.
- You stay in Creative and are never moved for the whole run; the arena stays guarded against your
  own accidental block edits and console use until you `stop`.
- If you disconnect while a scenario has you secured, your game mode is put back before the server
  saves you. If you were offline when someone else stopped the scenario, you are put back when you
  rejoin.
- A server crash mid-scenario cannot run the cleanup. Afterwards, the ships are the ones whose slug
  starts `voidcraft-scenario-` (`/vs delete @v[slug=...]`), `forceload query` shows the forced
  chunks, and the observer may need `/gamemode`.
```

- [ ] **Step 5: the "What is real, and what is substituted" table's observer row**

Change:

```
| — | You are moved in spectator mode; nothing about you is used by the fight |
```

to:

```
| — | You stay in Creative where you already are; nothing about you is used by the fight |
```

- [ ] **Step 6: `docs/dev-commands.md` — the `stop` row**

Find, in the command table:

```
| `/voidcraftdev scenario stop` | Cancels the scenario if it is still running and gives back everything it took, newest first: seats, scoped damage claims, damage watches, the observer's position and game mode, ships, pads and force-loads. Reports any release that failed. |
```

Change to:

```
| `/voidcraftdev scenario stop` | Cancels the scenario if it is still running and gives back everything it took, newest first: seats, scoped damage claims, damage watches, the observer's game mode, ships, pads and force-loads. Reports any release that failed. |
```

- [ ] **Step 7: Commit**

```bash
git add docs/quick-combat-scenarios.md docs/dev-commands.md
git commit -m "docs: describe the free-flying Creative observer, not spectator mode"
```

---

## Task 9: Full verification — build, focused tests, and a real client/server run

**Files:** none (verification only).

- [ ] **Step 1: Full module test run**

```bash
./gradlew :voidcraft-application:test :voidcraft-adapter-fabric:test :voidcraft-bootstrap:test --console=plain -q
```

Expected: all green. (`voidcraft-adapter-fabric` has no scenario-specific unit tests today, so this
mainly re-checks it still compiles and its existing suite is untouched.)

- [ ] **Step 2: The architecture boundary check, since new imports were added to an "open" module**

```bash
./gradlew :voidcraft-build-tools:test --tests "*BytecodeBoundaryCheckTest*" --console=plain -q
```

Expected: green. This is the gate that would catch an accidental `voidcraft-bootstrap` import inside
`voidcraft-adapter-fabric`, or a stray `net.minecraft` reference inside
`dev.voidcraft.bootstrap.scenario`.

- [ ] **Step 3: A real dedicated server + real client run, per the user's own acceptance test**

```bash
scripts/combat-scenarios-live.sh dogfight --stop-restart
```

Expected: exit 0, with every `PASS` line, including "the scenario COMPLETED from the player's one
command", "the second start from the same server COMPLETED", "both stops reported a complete
cleanup", "no ship left after either stop", "no chunk left force-loaded". Read
`build/reports/combat-scenarios/dogfight/server.log` afterward and confirm by eye:

- No line reports the observer's game mode as `SPECTATOR` at any point (the log does not print game
  mode directly, but `grep -i spectator build/reports/combat-scenarios/dogfight/server.log` should
  find nothing scenario-related).
- The `Cleanup complete:` lines now end "...and the observer were returned." (Task 4's reworded
  text), confirming the new code path is what actually ran on a live server, not just in the fake
  adapter's tests.

- [ ] **Step 4: Also run the ambush and damage-control live scripts, without `--stop-restart` (faster
  smoke of the other two scenarios' removed camera steps)**

```bash
scripts/combat-scenarios-live.sh ambush
scripts/combat-scenarios-live.sh damage-control
```

Expected: exit 0 for both.

- [ ] **Step 5: If everything above is green, this plan's implementation is verified.** Report the
  three `build/reports/combat-scenarios/<name>/<name>.mp4` recordings and the checks above as the
  "real client/server verification" the user asked for; nothing further to commit from this task.

---

## Task 10: Branch, push, open the PR against `main`

**Files:** none.

- [ ] **Step 1: Confirm the working tree is exactly the ten commits above, on a feature branch off
  the freshly-pulled `main` (already fast-forwarded to `c5409084` at the start of this session)**

```bash
git status
git log --oneline main..HEAD
```

- [ ] **Step 2: Push and open the PR**

```bash
git push -u origin HEAD
gh pr create --base main --title "Scenario observer: free-flying Creative, no scripted camera" --body "$(cat <<'EOF'
## Summary
- The observer who runs `/voidcraftdev scenario dogfight|ambush|damage-control` is no longer forced
  into spectator mode or moved by a scripted camera. They stay exactly where they are, switched to
  Creative for the run's duration, and are switched back to their original game mode when the
  scenario ends or is stopped.
- Their own arena is guarded for that same duration: they cannot break/place a block or open a
  console anywhere inside the surveyed volume, best-effort (arena-volume-coarse, not per-ship).
- ScriptedCrew, StationGateway, combat/domain logic and authoritative simulation are unchanged. The
  camera director (`ScenarioBuild.watch`/`watchRunning`, `CombatSteps.cut`,
  `ScenarioStage.placeObserver`/`captureObserver`/`restoreObserver`) is untouched and still callable
  directly; the three shipped scenarios simply stopped calling it.

## Test plan
- [x] `voidcraft-bootstrap` scenario unit/integration tests updated and green (game mode secured on
  start, guard registered once the arena is surveyed, both cleared and the mode restored on stop,
  including the offline/rejoin edge).
- [x] Architecture boundary check green (no new cross-module leak).
- [x] Real dedicated server + real client run: `scripts/combat-scenarios-live.sh dogfight
  --stop-restart`, `ambush`, `damage-control` — all exit 0.
- [x] `docs/quick-combat-scenarios.md` and `docs/dev-commands.md` updated to match.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
)"
```

- [ ] **Step 3: Report the PR URL to the user.**
