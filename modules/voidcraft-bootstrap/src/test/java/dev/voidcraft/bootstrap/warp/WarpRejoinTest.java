package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.internal.UnsafeAllocator;
import com.mojang.authlib.GameProfile;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityServerMoves;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.bootstrap.presentation.WarpCoilProjection;
import dev.voidcraft.bootstrap.presentation.WarpCoreProjection;
import dev.voidcraft.bootstrap.presentation.WarpScannerProjection;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.persistence.warp.WarpSaveCodec;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.FutureTask;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0171 D6. Return a player to their ship in her current dimension after an offline warp. */
class WarpRejoinTest {

    static {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final DimensionKey GROUND = new DimensionKey("minecraft", "overworld");
    private static final ModelPoint FEET = new ModelPoint(10.5, 9, 3.5);
    private static final UUID WHO = new UUID(0, 1);

    @TempDir
    private Path world;

    private boolean weightless;
    private WarpRuntime current;
    private ShipKey vessel;
    private ShipFrame deck;
    private ShipFrame turned;
    private PlayerList online;
    private final ConcurrentLinkedQueue<TickTask> queue = new ConcurrentLinkedQueue<>();

    /** She warped to a planet and was taken down to it: her place is over the ground, not at those numbers in space. */
    @Test
    void whoComesBackToAShipThatWarpedAndThenLandedIsPutAboardHerThere() throws IOException {
        assertEquals("minecraft:overworld", rejoined(GROUND).in);
    }

    /** She flies on at once, and their client takes a second or more to be told of her deck. */
    @Test
    void whoIsPutAboardIsKeptThereUntilTheirClientIsReady() throws IOException {
        Returning player = rejoined(SPACE);
        assertEquals("voidcraft:space", player.in);
        assertEquals(List.of(FEET + " at " + player.position()), kept);
    }

    @Test
    void theInitialLoginPositionBeforeRegistrationCannotCancelAnOwedLanding() throws IOException {
        initialPosition = true;
        Returning player = rejoined(GROUND);
        assertEquals(List.of(FEET + " at " + player.position()), kept);
    }

    @Test
    void gravityCatchingUpAfterRegistrationLeavesTheWarpReturnDue() throws IOException {
        initialPosition = true;
        catchUp = true;
        Returning player = rejoined(SPACE);
        assertEquals(List.of(FEET + " at " + player.position()), kept);
    }

    private boolean catchUp;
    private boolean initialPosition;
    private final List<String> kept = new ArrayList<>();

    /** Somebody back in the game aboard a ship that made a warp move while they were away and is in {@code now}. */
    private Returning rejoined(DimensionKey now) throws IOException {
        return rejoined(now, false);
    }

    @Test
    void aNewerPlanetPlacementWinsEvenWhenSheIsBackInSpace() throws IOException {
        Returning player = rejoined(SPACE, true);
        assertEquals(List.of(), kept);
        assertEquals(new Vec3(100, 101, 102), player.position());
    }

    private Returning rejoined(DimensionKey now, boolean planet) throws IOException {
        return rejoined(now, planet, WarpJournal.Stage.NONE);
    }

    @Test
    void aLogoutWhileArrivalIsBeingWrittenStillPrecedesTheMove() throws IOException {
        rejoined(SPACE, false, WarpJournal.Stage.PLACE_INTENT);
        assertEquals(1, kept.size());
    }

    @Test
    void aLogoutWhileDepartureIsBeingWrittenStillPrecedesTheMove() throws IOException {
        rejoined(SPACE, false, WarpJournal.Stage.CORRIDOR_INTENT);
        assertEquals(1, kept.size());
    }

    @Test
    void afterAServerRestartTheSameCorridorMoveNeedsItsCrewBack() throws IOException {
        rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        assertEquals(1, kept.size());
    }

    @Test
    void aCommandWhileTheEngineIsMovingHerTakesThePlayerOffTheRoster() throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        set(WarpRuntime.class, current, "settling", java.util.Collections.singletonMap(vessel, null));
        Vec3 target = player.position().add(8_000, 0, 0);
        set(Entity.class, player, "position", target);
        current.serverTeleport(player);
        set(WarpRuntime.class, current, "settling", Map.of());
        finishMove();
        assertEquals(target, player.position());
    }

    @Test
    void aPlayerWhoChangedWorldDoesNotComeBackWithTheDeck() throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        set(Entity.class, player, "level", level(GROUND));
        player.in = "minecraft:overworld";
        finishMove();
        assertEquals("minecraft:overworld", player.in);
    }

    @Test
    void aPlayerWhoDiedDuringTheMoveIsNotRepositioned() throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        player.died = true;
        Vec3 death = player.position().add(0, 0, 3);
        set(Entity.class, player, "position", death);
        finishMove();
        assertEquals(death, player.position());
    }

    @Test
    void aSnappedEngageTurnCarriesTheBowFacingOfALooseRider() throws Exception {
        assertAlignment(90, true, -90);
    }

    @Test
    void aCancelledEngageStillTurnsTheRiderIfTheDeckActuallyTurned() throws Exception {
        assertAlignment(90, false, -90);
    }

    @Test
    void aSmallAlignmentAlreadyDraggedByTheEngineDoesNotTurnTwice() throws Exception {
        assertAlignment(15, true, 0);
    }

    private void assertAlignment(double degrees, boolean engaging, float addedYaw) throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        weightless = true;
        // FakeShipWorld puts the plate at +90 degrees. Turn relative to that pose.
        Rotation after = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2 + Math.toRadians(degrees));
        turned = new ShipFrame(SPACE, deck.modelAnchor(), deck.worldAnchor(), after, deck.scale());
        Class<?> alignment = Class.forName(WarpRuntime.class.getName() + "$Aligning");
        var make = alignment.getDeclaredConstructor(ShipHandle.class, Rotation.class, int[].class);
        make.setAccessible(true);
        var pending = make.newInstance(null, deck.rotation(), new int[1]);
        set(WarpRuntime.class, current, "aligning", new java.util.HashMap<>(Map.of(vessel, pending)));
        WarpRecord record = new WarpRecord(vessel, engaging ? Warp.State.ENGAGING : Warp.State.COOLDOWN, 1, 0,
                current.recordOf(vessel).leg(), 0, 0, 0, 0, true, 0, 400, 0, Warp.DropCause.NONE, Warp.Refusal.NONE, 0,
                Optional.empty());
        set(WarpRuntime.class, current, "records", new java.util.HashMap<>(Map.of(vessel, record)));
        var settle = WarpRuntime.class.getDeclaredMethod("settleAligning");
        settle.setAccessible(true);
        player.facing = Float.NaN;
        settle.invoke(current);
        assertEquals(addedYaw, player.facing, 0.001f);
    }

    private void finishMove() throws ReflectiveOperationException {
        var place = WarpRuntime.class.getDeclaredMethod("placeRiders", ShipKey.class, ShipFrame.class, Rotation.class);
        place.setAccessible(true);
        place.invoke(current, vessel, deck, deck.rotation());
    }

    @Test
    void aCommandWhileWaitingForTheDeckSurvivesTheDelayedJoinAndNextMove() throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR, WhileAway.COMMAND);
        finishMove();
        assertEquals(new Vec3(9000, 120, 8000), player.position());
        assertEquals(List.of(), kept);
    }

    @Test
    void deathWhileWaitingForTheDeckCancelsTheDelayedReturn() throws IOException {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR, WhileAway.DEATH);
        player.died = false;
        current.onJoin(player);
        current.placeRejoined();
        assertEquals(List.of(), kept);
    }

    @Test
    void aPlayerRejoiningDuringAnInPlaceTurnWaitsForTheTurnEvenBeforeACorridorMove() throws IOException {
        rejoined(SPACE, false, WarpJournal.Stage.NONE, WhileAway.TURN);
        assertEquals(1, kept.size());
    }

    @Test
    void theCurrentRosterWinsOnceOverAnOlderLoginPosition() throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        kept.clear();
        var record = new WarpJournal.CrewRecord(WHO, vessel, 3, 4, 5, 1);
        set(WarpRuntime.class, current, "crewRecords", new java.util.HashMap<>(Map.of(WHO, record)));
        current.onJoin(player);
        finishMove();
        Vec3 latest = player.position();
        current.placeRejoined();
        assertEquals(latest, player.position());
        assertEquals(List.of(), kept);
    }

    @Test
    void aRiderFloatingAboveTheRoofStillComesBackAtTheirLatestFeet() throws IOException {
        checkFloatingReturn(14, 1);
    }

    @Test
    void somebodyWhoFloatedOutsideTheBubbleHasNoReturn() throws IOException {
        checkFloatingReturn(25, 0);
    }

    @Test
    void aNetworkCloseSavesTheFencedRiderOnTheServerThread() throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        kept.clear();
        set(WarpRuntime.class, current, "settling", java.util.Collections.singletonMap(vessel, null));
        closeOnNetworkThread(player);
        assertEquals(1, queue.size());
        queue.remove().run();
        set(WarpRuntime.class, current, "settling", Map.of());
        set(Entity.class, player, "position", Vec3.ZERO);
        current.onJoin(player);
        current.placeRejoined();
        current.placeRejoined();
        assertEquals(List.of(FEET + " at " + player.position()), kept);
    }

    @Test
    void ordinaryRemovalBeforeTheDisconnectTaskKeepsTheFloatingRider() throws Exception {
        floatingAfterRemoval(false, 1);
    }

    @Test
    void aDeadRiderRemovedBeforeTheDisconnectTaskHasNoReturn() throws Exception {
        floatingAfterRemoval(true, 0);
    }

    private void floatingAfterRemoval(boolean died, int expected) throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        weightless = true;
        kept.clear();
        WorldPoint above = ShipCrewCarrier.standingAt(deck, new ModelPoint(8, 14, 8), player.getEyeHeight());
        set(Entity.class, player, "position", new Vec3(above.x(), above.y(), above.z()));
        player.died = died;
        closeOnNetworkThread(player);
        set(Entity.class, player, "removalReason", Entity.RemovalReason.UNLOADED_WITH_PLAYER);
        set(PlayerList.class, online, "playersByUUID", Map.of());
        queue.remove().run();
        set(WarpRuntime.class, current, "journals", Map.of(vessel,
                new WarpJournal(vessel, 1, WarpJournal.Stage.NONE, -1, Optional.empty(), 3)));
        Returning next = unmade(Returning.class);
        set(Entity.class, next, "uuid", WHO);
        set(Entity.class, next, "level", player.level());
        set(Entity.class, next, "position", Vec3.ZERO);
        set(Player.class, next, "gameProfile", player.getGameProfile());
        set(PlayerList.class, online, "playersByUUID", Map.of(WHO, next));
        current.onJoin(next);
        current.placeRejoined();
        assertEquals(expected, kept.size());
        assertEquals(died ? Vec3.ZERO : new Vec3(above.x(), above.y(), above.z()), next.position());
    }

    @Test
    void aLateCloseCannotRemoveTheNextVisitFromTheRoster() throws Exception {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        set(WarpRuntime.class, current, "settling", java.util.Collections.singletonMap(vessel, null));
        closeOnNetworkThread(player);
        Returning next = unmade(Returning.class);
        set(Entity.class, next, "uuid", WHO);
        set(Entity.class, next, "level", player.level());
        set(Entity.class, next, "position", Vec3.ZERO);
        set(Player.class, next, "gameProfile", player.getGameProfile());
        set(PlayerList.class, online, "playersByUUID", Map.of(WHO, next));
        current.onJoin(next);
        assertEquals(1, queue.size());
        queue.remove().run();
        set(WarpRuntime.class, current, "settling", Map.of());
        finishMove();
        assertEquals(player.position(), next.position());
    }

    private void closeOnNetworkThread(Returning player) throws Exception {
        FutureTask<Void> close = new FutureTask<>(() -> current.onDisconnect(player), null);
        new Thread(close, "connection-close").start();
        close.get();
    }

    @Test
    void aShutdownBeforeDisconnectSavesFloatingFeetInsideTheBubble() throws IOException {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        weightless = true;
        ModelPoint feet = new ModelPoint(8, 14, 8);
        WorldPoint above = ShipCrewCarrier.standingAt(deck, feet, player.getEyeHeight());
        set(Entity.class, player, "position", new Vec3(above.x(), above.y(), above.z()));
        current.shutdown();
        WarpSaveCodec.Saved saved = WarpSaveCodec.decode(Files.readAllBytes(world.resolve("voidcraft/warp/warp.dat")));
        assertEquals(List.of(new WarpJournal.CrewRecord(WHO, vessel, 8, 14, 8, 2)), saved.crew());
    }

    @Test
    void aShutdownDuringAnUnsettledTurnKeepsTheDeckReturnDueOnReload() throws IOException {
        rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        set(WarpRuntime.class, current, "journals", Map.of(vessel,
                new WarpJournal(vessel, 1, WarpJournal.Stage.NONE, -1, Optional.empty(), 2)));
        set(WarpRuntime.class, current, "aligning", java.util.Collections.singletonMap(vessel, null));
        current.shutdown();
        WarpSaveCodec.Saved saved = WarpSaveCodec.decode(Files.readAllBytes(world.resolve("voidcraft/warp/warp.dat")));
        assertEquals(2, saved.crew().get(0).moveGeneration());
        assertEquals(3, saved.ships().get(0).journal().moveGeneration());
    }

    @Test
    void returningDuringAReservationThatExpiresDoesNotTriggerATeleport() throws Exception {
        Returning player = rejoined(SPACE);
        kept.clear();
        reserveDeparture();
        var record = new WarpJournal.CrewRecord(WHO, vessel, 3, 4, 5, 2);
        set(WarpRuntime.class, current, "crewRecords", new java.util.HashMap<>(Map.of(WHO, record)));
        current.onJoin(player);
        Vec3 before = player.position();
        expireDeparture();
        current.placeRejoined();
        assertEquals(List.of(), kept);
        assertEquals(before, player.position());
    }

    @Test
    void aTimedOutCorridorThatNeverMovedCannotConsumeAGeneration() throws Exception {
        rejoined(SPACE);
        reserveDeparture();
        expireDeparture();
    }

    private void expireDeparture() throws Exception {
        Class<?> move = Class.forName(WarpRuntime.class.getName() + "$PendingMove");
        var make = move.getDeclaredConstructor(ShipKey.class, long.class, long.class, Motion.class,
                boolean.class, Warp.DropCause.class);
        make.setAccessible(true);
        var timeout = WarpRuntime.class.getDeclaredMethod("standDownUnmoved", move, int.class);
        timeout.setAccessible(true);
        Motion target = new Motion(deck, WorldVector.ZERO, WorldVector.ZERO);
        timeout.invoke(current, make.newInstance(vessel, 1L, 3L, target, true, Warp.DropCause.NONE), 3600);
        assertEquals(new WarpJournal(vessel, 0, WarpJournal.Stage.NONE, -1, Optional.empty(), 2),
                current.journalOf(vessel));
    }

    @Test
    void aRestartAtTheSourceDoesNotCountAReservedDepartureAsACompletedMove() throws Exception {
        rejoined(SPACE);
        reserveDeparture();
        set(WarpRuntime.class, current, "recovering", new java.util.HashMap<>(Map.of(vessel, true)));
        var recover = WarpRuntime.class.getDeclaredMethod("recover");
        recover.setAccessible(true);
        recover.invoke(current);
        assertEquals(new WarpJournal(vessel, 0, WarpJournal.Stage.NONE, -1, Optional.empty(), 2),
                current.journalOf(vessel));
    }

    private void reserveDeparture() {
        var intent = new WarpJournal(vessel, 1, WarpJournal.Stage.CORRIDOR_INTENT, 4,
                Optional.of(WorldPoint.ORIGIN), 3);
        set(WarpRuntime.class, current, "journals", new java.util.HashMap<>(Map.of(vessel, intent)));
    }

    private void checkFloatingReturn(double y, int expected) throws IOException {
        Returning player = rejoined(SPACE, false, WarpJournal.Stage.IN_CORRIDOR);
        weightless = true;
        kept.clear();
        WorldPoint above = ShipCrewCarrier.standingAt(deck, new ModelPoint(8, y, 8), player.getEyeHeight());
        Vec3 floating = new Vec3(above.x(), above.y(), above.z());
        set(Entity.class, player, "position", floating);
        current.onDisconnect(player);
        set(WarpRuntime.class, current, "journals", Map.of(vessel,
                new WarpJournal(vessel, 1, WarpJournal.Stage.NONE, -1, Optional.empty(), 3)));
        set(Entity.class, player, "position", Vec3.ZERO);
        current.onJoin(player);
        current.placeRejoined();
        assertEquals(expected, kept.size());
        assertEquals(expected == 0 ? Vec3.ZERO : floating, player.position());
    }

    @Test
    void refusingToDepartAfterAWorldChangeReleasesTheReservedSlotAndMoveNumber() throws Exception {
        rejoined(GROUND);
        var intent = new WarpJournal(vessel, 1, WarpJournal.Stage.CORRIDOR_INTENT, 4,
                Optional.of(WorldPoint.ORIGIN), 3);
        set(WarpRuntime.class, current, "journals", new java.util.HashMap<>(Map.of(vessel, intent)));
        Class<?> move = Class.forName(WarpRuntime.class.getName() + "$PendingMove");
        var make = move.getDeclaredConstructor(ShipKey.class, long.class, long.class, Motion.class,
                boolean.class, Warp.DropCause.class);
        make.setAccessible(true);
        var enter = WarpRuntime.class.getDeclaredMethod("enter", move);
        enter.setAccessible(true);
        Motion target = new Motion(deck, WorldVector.ZERO, WorldVector.ZERO);
        enter.invoke(current, make.newInstance(vessel, 1L, 3L, target, true, Warp.DropCause.NONE));
        assertEquals(new WarpJournal(vessel, 1, WarpJournal.Stage.NONE, -1, Optional.empty(), 2),
                current.journalOf(vessel));
    }

    private enum WhileAway {
        NONE, COMMAND, DEATH, TURN
    }

    private Returning rejoined(DimensionKey now, boolean planet, WarpJournal.Stage stage) throws IOException {
        return rejoined(now, planet, stage, WhileAway.NONE);
    }

    private Returning rejoined(DimensionKey now, boolean planet, WarpJournal.Stage stage, WhileAway away)
            throws IOException {
        FakeShipWorld fleet = new FakeShipWorld();
        ShipKey ship = fleet.addPlateShip(now, new WorldPoint(150_900, 100, 4_250), 1.0);
        Path file = world.resolve("voidcraft/warp/warp.dat");
        Files.createDirectories(file.getParent());
        boolean inTransit = stage == WarpJournal.Stage.IN_CORRIDOR;
        WarpLeg leg = new WarpLeg(new CelestialKey("voidcraft", "lane/test"), new CelestialKey("voidcraft", "sol"),
                new CelestialKey("voidcraft", "centauri"), 1, 1e12, 0, "Sol", "Centauri");
        WarpRecord record = inTransit ? new WarpRecord(ship, Warp.State.TRANSIT, 1, 0, Optional.of(leg),
                0, 0, 0, 0, true, 0, 400, 0, Warp.DropCause.NONE, Warp.Refusal.NONE, 0,
                Optional.empty()) : WarpRecord.idle(ship);
        WarpJournal journal = new WarpJournal(ship, 1, stage, stage == WarpJournal.Stage.NONE ? -1 : 0,
                stage == WarpJournal.Stage.NONE ? Optional.empty() : Optional.of(WorldPoint.ORIGIN), 2);
        Files.write(file, WarpSaveCodec.encode(new WarpSaveCodec.Saved(0,
                List.of(new WarpSaveCodec.ShipEntry(record, journal)),
                List.of(new WarpJournal.CrewRecord(WHO, ship, FEET.x(), FEET.y(), FEET.z(),
                        inTransit || away == WhileAway.TURN ? 2 : 0)))));
        ServerLevel space = level(SPACE);
        Returning player = unmade(Returning.class);
        set(Entity.class, player, "uuid", WHO);
        set(Player.class, player, "gameProfile", new GameProfile(WHO, "crew"));
        set(Entity.class, player, "level", space);
        PlayerList players = unmade(DedicatedPlayerList.class);
        set(PlayerList.class, players, "playersByUUID", Map.of(WHO, player));
        MinecraftServer server = unmade(DedicatedServer.class);
        online = players;
        set(PlayerList.class, players, "players", List.of(player));
        set(MinecraftServer.class, server, "serverThread", Thread.currentThread());
        set(BlockableEventLoop.class, server, "pendingRunnables", queue);
        set(MinecraftServer.class, server, "playerList", players);
        set(MinecraftServer.class, server, "levels", Map.of(key(SPACE), space, key(GROUND), level(GROUND)));
        ShipMoves ships = (ShipMoves) Proxy.newProxyInstance(ShipMoves.class.getClassLoader(),
                new Class<?>[] {ShipMoves.class}, (self, method, args) -> switch (method.getName()) {
                    case "state" -> fleet.state();
                    case "directory" -> fleet.directory();
                    case "blocks" -> fleet.blocks();
                    case "holdStill" -> true;
                    case "settleWarpMove" -> Optional.of(turned);
                    case "shipMountedBy" -> weightless ? Optional.empty() : Optional.of(ship);
                    case "shipCarrying" -> Optional.empty();
                    default -> null;
                });
        WarpRuntime runtime = WarpRuntime.start(server, ships, unmade(WarpCoilProjection.class),
                unmade(WarpCoreProjection.class), unmade(WarpScannerProjection.class),
                new WarpRuntime.Sources(unmade(ComponentRegistry.class),
                        unmade(PowerAllocationSystem.class), unmade(ReactorThermalSystem.class),
                        unmade(ShipConditionSystem.class), unmade(ShipCombatStatusSystem.class), Optional::empty,
                        unmade(HelmSystem.class), key -> List.of(), key -> false, key -> List.of(),
                        (key, message) -> { }, key -> { }, (key, alarm) -> { }, who -> Optional.empty()),
                world, WarpConfig.defaults());
        current = runtime;
        vessel = ship;
        deck = fleet.frameOf(ship);
        runtime.useCrewReturn((one, aboard, feet) -> kept.add(feet + " at " + one.position()));

        if (stage == WarpJournal.Stage.PLACE_INTENT || stage == WarpJournal.Stage.CORRIDOR_INTENT) {
            WorldPoint deck = ShipCrewCarrier.standingAt(fleet.frameOf(ship), FEET, player.getEyeHeight());
            set(Entity.class, player, "position", new Vec3(deck.x(), deck.y(), deck.z()));
            runtime.onDisconnect(player);
            // Settle while the player is away. The journal keeps the reserved number.
            set(WarpRuntime.class, runtime, "journals", Map.of(ship,
                    new WarpJournal(ship, 1, WarpJournal.Stage.NONE, -1, Optional.empty(), 2)));
        }
        set(Entity.class, player, "position", new Vec3(100, 101, 102));
        if (away != WhileAway.NONE) {
            set(WarpRuntime.class, runtime, "aligning", java.util.Collections.singletonMap(ship, null));
        }
        if (initialPosition) {
            set(PlayerList.class, players, "playersByUUID", Map.of());
        }
        runtime.onJoin(player);
        if (initialPosition) {
            // Fabric JOIN, vanilla placeNewPlayer's first position, then UUID registration.
            runtime.serverTeleport(player);
            set(PlayerList.class, players, "playersByUUID", Map.of(WHO, player));
        }
        if (catchUp) {
            List<Boolean> moves = new ArrayList<>();
            CrewGravityServerMoves.listen((moved, correction) -> {
                moves.add(correction);
                if (!correction) {
                    runtime.serverTeleport(moved);
                }
            });
            try {
                CrewGravityServerMoves.catchUp(player, () -> CrewGravityServerMoves.moved(player, false));
                assertEquals(List.of(true), moves);
                runtime.placeRejoined();
                CrewGravityServerMoves.moved(player, false);
                assertEquals(List.of(true, false), moves);
            } finally {
                CrewGravityServerMoves.clear();
            }
        }
        if (away != WhileAway.NONE) {
            runtime.placeRejoined();
            assertEquals(List.of(), kept);
            if (away == WhileAway.COMMAND) {
                set(Entity.class, player, "position", new Vec3(9000, 120, 8000));
                runtime.serverTeleport(player);
            } else if (away == WhileAway.DEATH) {
                player.died = true;
            }
            set(WarpRuntime.class, runtime, "aligning", Map.of());
        }
        if (planet) {
            runtime.planetReturned(player);
        }
        runtime.placeRejoined();
        if (planet || away == WhileAway.COMMAND || away == WhileAway.DEATH) {
            return player;
        }
        assertEquals(now.namespace() + ":" + now.path(), player.in, "in her actual dimension");

        WorldPoint standing = ShipCrewCarrier.standingAt(fleet.frameOf(ship), FEET, player.getEyeHeight());
        assertEquals(new Vec3(standing.x(), standing.y(), standing.z()), player.position(), "on her deck");
        return player;
    }

    /** A player whose client is somewhere else: the server's copy goes where it is sent. */
    private static final class Returning extends ServerPlayer {

        private String in;
        private boolean died;
        private float facing;

        private Returning(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile);
        }

        @Override
        public void resetFallDistance() {
            // This player has no fall statistics.
        }

        @Override
        public boolean isAlive() {
            return !died && !isRemoved();
        }

        @Override
        public boolean isDeadOrDying() {
            return died;
        }

        @Override
        public void teleportTo(ServerLevel level, double x, double y, double z, float yaw, float pitch) {
            facing = yaw;
            in = level.dimension().location().toString();
            set(Entity.class, this, "position", new Vec3(x, y, z));
        }

        @Override
        public void setDeltaMovement(double x, double y, double z) {
            // Whatever they moved with is gone.
        }
    }

    private static ResourceKey<Level> key(DimensionKey dimension) {
        return ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path()));
    }

    private static ServerLevel level(DimensionKey dimension) {
        ServerLevel level = unmade(ServerLevel.class);
        set(Level.class, level, "dimension", key(dimension));
        set(ServerLevel.class, level, "players", List.of());
        return level;
    }

    /** An object of a class no server is there to construct: every field is zero until the test sets it. */
    private static <T> T unmade(Class<T> type) {
        try {
            return UnsafeAllocator.INSTANCE.newInstance(type);
        } catch (Exception failure) {
            throw new IllegalStateException("cannot make a " + type.getName(), failure);
        }
    }

    private static void set(Class<?> owner, Object target, String name, Object value) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("cannot set " + owner.getName() + "." + name, failure);
        }
    }
}
