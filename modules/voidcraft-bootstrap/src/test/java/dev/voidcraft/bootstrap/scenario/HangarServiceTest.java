package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.tractor.TractorDocks;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.hangar.HangarAction;
import dev.voidcraft.model.hangar.HangarBayState;
import dev.voidcraft.model.hangar.HangarFault;
import dev.voidcraft.model.hangar.HangarPanel;
import dev.voidcraft.model.hangar.HangarResponse;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/**
 * ADR-0076 in-process: {@code scenario hangar} builds the Tender over the fake adapter with every
 * production system composed, and her two bays are launched from, recovered into, refused and
 * cleaned up through the real {@link HangarService}, exactly as her consoles ask it.
 */
class HangarServiceTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000b282");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-0000-0000-00000000b283");
    private static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    /** The in-process server with the Tender built, both bays docked and a player at neither console yet. */
    private static final class Rig {
        final ScenarioHarness harness = new ScenarioHarness();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final Set<UUID> permitted = new HashSet<>(Set.of(PLAYER));
        boolean devTools = true;
        final HangarService hangars;
        final ScenarioManager manager;
        final ScenarioRun run;
        final int shuttleBay;
        final int podBay;

        Rig() {
            this(HangarService.MAX_CRAFT_OUT);
        }

        /** A server that allows fewer craft out than a real one, so two bays can reach the limit. */
        Rig(int craftLimit) {
            this(craftLimit, false);
        }

        /**
         * @param craftLimit the most craft out at once
         * @param blockInertia whether every hull turns with its own blocks' inertia, as a beam that turns
         *     a craft needs (ADR-0081 D3), rather than the fake's one-metre-cube default
         */
        Rig(int craftLimit, boolean blockInertia) {
            harness.blockInertia = blockInertia;
            hangars = new HangarService(harness.systems, stage, harness.world.locator(), harness.world.proximity(),
                    () -> devTools, permitted::contains, craftLimit);
            harness.hangars = hangars;
            manager = new ScenarioManager(new ScenarioRegistry().register(new HangarScenario(hangars)),
                    harness.systems, stage);
            harness.step(null);
            manager.start("hangar", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
            run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript());
            assertEquals(2, hangars.bays().size(), "the Tender registers her two bays");
            shuttleBay = hangars.bays().get(0);
            podBay = hangars.bays().get(1);
        }

        ScenarioShip carrier() {
            return run.context().ship(HangarScenario.CARRIER);
        }

        ScenarioReadouts read() {
            return new ScenarioReadouts(harness.systems);
        }

        HangarSite site(HangarSite hull) {
            return hull.at(carrier().hullOrigin());
        }

        /** Stands a player one cell in front of a console, as a player using it would. */
        void standAt(UUID player, BlockCell console) {
            harness.world.placeActor(carrier().key(), ActorKeys.fromUuid(player),
                    carrier().local(console.offset(0, 0, -1)));
        }

        HangarResponse press(UUID player, BlockCell console, HangarAction action) {
            return hangars.request(player, PlacedBlock.host(FakeShipWorld.OVERWORLD, carrier().local(console)), action);
        }

        void runUntil(int ticks, BooleanSupplier done) {
            harness.runUntil(manager, ticks, done);
        }

        HangarBayState state(int bay) {
            return hangars.state(bay).orElseThrow();
        }

        String transcript() {
            return String.join("\n", stage.announcements());
        }

        ShipFrame frame(ScenarioShip ship) {
            return read().frame(ship).orElseThrow();
        }

        /** Launches a bay's craft from its console and runs until it is out. */
        ScenarioShip launch(int bay, BlockCell console, HangarAction action) {
            standAt(PLAYER, console);
            HangarResponse response = press(PLAYER, console, action);
            assertInstanceOf(HangarResponse.Accepted.class, response, response.toString());
            assertEquals(HangarBayState.LAUNCHING, state(bay));
            runUntil(2_400, () -> state(bay) != HangarBayState.LAUNCHING);
            assertEquals(HangarBayState.OUT, state(bay), transcript());
            return hangars.craft(bay).orElseThrow();
        }

        /** Puts a shuttle where her shell was docked, as a pilot flying her in would. */
        void flyIntoTheBay(ScenarioShip shuttle) {
            ShipFrame carrier = frame(carrier());
            ShipFrame craft = frame(shuttle);
            WorldPoint dock = carrier.toWorld(site(TenderHull.SHUTTLE_BAY).dock().cornerInModel());
            WorldPoint anchor = dock.plus(new WorldVector(
                    craft.modelAnchor().x() - shuttle.hullOrigin().x(),
                    craft.modelAnchor().y() - shuttle.hullOrigin().y(),
                    craft.modelAnchor().z() - shuttle.hullOrigin().z()));
            harness.world.reposition(shuttle.key(), anchor, craft.rotation());
        }

        /** Opens every leaf of the pod bay's launch hatch through the decompression system's door request. */
        void openPodHatch() {
            ShipHandle handle = carrier().handle(harness.systems.directory()).orElseThrow();
            List<ComponentRecord> leaves = hatch();
            assertEquals(TenderHull.POD_HATCH.size(), leaves.size());
            for (ComponentRecord leaf : leaves) {
                assertTrue(harness.decompression.requestDoor(handle, leaf.key(), DoorControlCommand.OPEN,
                        harness.tick()).fault().isEmpty(), "the hatch leaf opens: vacuum on both sides");
            }
            runUntil(400, () -> hatch().stream().allMatch(HangarServiceTest::open));
            assertTrue(hatch().stream().allMatch(HangarServiceTest::open), "both hatch leaves opened");
        }

        List<ComponentRecord> hatch() {
            return TenderHull.POD_HATCH.stream()
                    .map(cell -> read().componentAt(carrier().key(), AtmosphereTypes.DOOR, carrier().local(cell)))
                    .flatMap(Optional::stream).toList();
        }
    }

    private static boolean open(ComponentRecord door) {
        return door.extension().filter(DoorExtension.class::isInstance).map(DoorExtension.class::cast)
                .map(DoorExtension::open).orElse(false);
    }

    /** Every non-air block a ship holds, by its ship-local cell. */
    private static Map<BlockCell, BlockTypeId> blocks(Rig rig, ScenarioShip ship) {
        ShipHandle handle = ship.handle(rig.harness.systems.directory()).orElseThrow();
        BlockRegion extent = rig.harness.systems.blocks().extentOf(handle).orElseThrow();
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (BlockSample sample : rig.harness.systems.blocks().sampleRegion(handle, extent).orElseThrow()) {
            if (!BlockTypeId.AIR.equals(sample.type())) {
                blocks.put(sample.cell(), sample.type());
            }
        }
        return blocks;
    }

    private static void assertRefused(HangarFault fault, HangarResponse response) {
        HangarResponse.Refused refused = assertInstanceOf(HangarResponse.Refused.class, response, response.toString());
        assertEquals(fault, refused.fault(), refused.detail());
    }

    private static int count(Rig rig, ScenarioShip ship, ComponentTypeId type) {
        return rig.read().components(ship.key(), type).size();
    }

    // ------------------------------------------------------------------ the round trip

    @Test
    void aShuttleLaunchesFromItsShellFlysBackAndIsStowedWithNothingLeftOver() {
        Rig rig = new Rig();
        ScenarioShip carrier = rig.carrier();
        HangarSite bay = rig.site(TenderHull.SHUTTLE_BAY);
        Map<BlockCell, BlockTypeId> before = blocks(rig, carrier);
        bay.shellBlocks().forEach((cell, placement) -> assertEquals(placement.type(), before.get(cell),
                "the docked shell stands in the bay at " + cell));
        int ships = rig.stage.liveShips();
        int forced = rig.stage.forcedChunks();
        int worldBlocks = rig.stage.worldBlocks();

        ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);

        // The shell is stowed: exactly its blocks left the carrier, and nothing else did.
        Map<BlockCell, BlockTypeId> stowed = blocks(rig, carrier);
        for (BlockCell cell : bay.shellBlocks().keySet()) {
            assertFalse(stowed.containsKey(cell), "a shell block is left at " + cell);
        }
        assertEquals(before.size() - bay.shellBlocks().size(), stowed.size());
        assertEquals(ships + 1, rig.stage.liveShips(), "the shuttle is a ship of her own");
        assertTrue(rig.stage.nameOf(shuttle.key()).startsWith("voidcraft-hangar-"), rig.stage.nameOf(shuttle.key()));

        // Discovery authored every system from her blocks, all light class, and her Helm is bound.
        assertEquals(ShuttleHull.LIFT_ENGINES.size(), count(rig, shuttle, ThrusterTypes.LIFT_ENGINE));
        assertEquals(ShuttleHull.MAIN_ENGINES.size(), count(rig, shuttle, ThrusterTypes.MAIN_ENGINE));
        assertEquals(ShuttleHull.SIDE_THRUSTERS.size() + ShuttleHull.REVERSE_THRUSTERS.size()
                + ShuttleHull.DOWN_THRUSTERS.size(), count(rig, shuttle, ThrusterTypes.MANEUVERING_THRUSTER));
        assertEquals(1, count(rig, shuttle, PowerTypes.GENERATOR));
        assertEquals(1, count(rig, shuttle, PowerTypes.STORAGE));
        assertEquals(1, count(rig, shuttle, AtmosphereTypes.LIFE_SUPPORT));
        assertEquals(1, count(rig, shuttle, AtmosphereTypes.AIRLOCK_CONTROLLER));
        assertEquals(4, count(rig, shuttle, AtmosphereTypes.DOOR));
        assertEquals(1, count(rig, shuttle, GravityGeneratorTypes.GENERATOR));
        assertEquals(ComponentGrade.LIGHT, rig.read().generators(shuttle.key()).get(0).grade());
        assertFalse(rig.harness.stations.stationsOf(shuttle.key(), StationRoles.HELM).isEmpty(), "her Helm is bound");

        // Her power network forms: her reactor generates onto it, and the allocation serves every
        // continuous load aboard — each engine and the gravity generator — none of them isolated.
        ComponentRecord core = rig.read().generators(shuttle.key()).get(0);
        assertTrue(rig.read().generationServing(shuttle.key(), core.key()) > 0, "her reactor generates");
        for (ComponentTypeId type : List.of(ThrusterTypes.LIFT_ENGINE, ThrusterTypes.MAIN_ENGINE,
                ThrusterTypes.MANEUVERING_THRUSTER, GravityGeneratorTypes.GENERATOR)) {
            for (ComponentRecord record : rig.read().components(shuttle.key(), type)) {
                var share = rig.read().share(shuttle.key(), record.key());
                assertTrue(share.isPresent() && share.orElseThrow().served() > 0,
                        type + " " + record.placement().cell() + " is served: " + share);
            }
        }
        assertTrue(rig.read().starved(shuttle.key()).isEmpty(), "no engine is starved");
        assertEquals(Optional.empty(), rig.hangars.powered(shuttle));
        // ADR-0136 (the Lumen computer fit-out): the shuttle's core in her belly and the Tender's in her pod bay's
        // deck are both served; neither has a bridge, so neither carries a Computer Station.
        ShipComputerFit.assertFitted(rig.harness, shuttle.key(), "the shuttle", 1, 0);
        ShipComputerFit.assertFitted(rig.harness, carrier.key(), "the Tender", 1, 0);

        // She stands about ten metres astern of the bay mouth, bow out.
        ShipFrame carrierFrame = rig.frame(carrier);
        double mouthFace = carrierFrame.toWorld(new ModelPoint(bay.mouth().x() + 0.5, bay.mouth().y() + 0.5,
                bay.mouth().z())).z();
        BlockRegion hull = HangarCraft.SHUTTLE.boundsToward(BlockFacing.NORTH);
        double nearEnd = rig.frame(shuttle).toWorld(new ModelPoint(0, 0,
                shuttle.hullOrigin().z() + hull.max().z() + 1.0)).z();
        double gap = mouthFace - nearEnd;
        assertTrue(gap >= 9.5 && gap <= 11.0, "the shuttle's near end is " + gap + " m off the mouth");

        // Flown back in, at rest, with nobody at her Helm: recovered.
        rig.flyIntoTheBay(shuttle);
        HangarResponse recover = rig.press(PLAYER, TenderHull.SHUTTLE_CONSOLE, HangarAction.RECOVER);
        assertInstanceOf(HangarResponse.Accepted.class, recover, recover.toString());
        assertEquals(HangarBayState.RECOVERING, rig.state(rig.shuttleBay));
        rig.runUntil(800, () -> rig.state(rig.shuttleBay) != HangarBayState.RECOVERING);
        assertEquals(HangarBayState.DOCKED, rig.state(rig.shuttleBay), rig.transcript());

        // Exactly the carrier she started with, and nothing anywhere else.
        assertEquals(before, blocks(rig, carrier), "the carrier's blocks after a round trip");
        assertEquals(ships, rig.stage.liveShips(), "the shuttle ship is gone");
        assertEquals(1, rig.stage.deleted, "deleted through the engine's own deletion");
        assertNotEquals(ShipLifecycleState.ACTIVE,
                rig.harness.systems.directory().stateOf(shuttle.key()).value().orElse(ShipLifecycleState.RETIRED));
        assertEquals(forced, rig.stage.forcedChunks(), "her shipyard force-load was released");
        assertEquals(worldBlocks, rig.stage.worldBlocks(), "no block was left in the world");
        assertTrue(rig.hangars.craft(rig.shuttleBay).isEmpty());
        DogfightScenarioIntegrationTest.assertBeats(rig.stage, "Shuttle launched from Shuttle Bay",
                "Shuttle recovered");

        // And she launches again, fitted fresh.
        ScenarioShip again = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
        assertNotEquals(shuttle.key(), again.key(), "a relaunch is a new ship");
    }

    @Test
    void issue664ALaunchAndARecoveryAreSoftOnlyAgainstHerCarrierAndOnlySlowly() {
        dev.voidcraft.domain.collision.ContactEpisodeBook book =
                new dev.voidcraft.domain.collision.ContactEpisodeBook(1, Set.of());
        Rig rig = new Rig();
        java.util.function.LongSupplier now = () -> rig.harness.systems.now().tick();
        dev.voidcraft.bootstrap.collision.SoftContactGrants.install(() -> Optional.of(book), now);
        try {
            var grants = book.authorizations();
            ScenarioShip carrier = rig.carrier();
            ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
            assertTrue(grants.grantsOf(shuttle.key(), now.getAsLong()).stream().anyMatch(grant -> grant.cause()
                    == dev.voidcraft.model.collision.ContactAuthorization.Cause.BAY_LAUNCH),
                    grants.grantsOf(shuttle.key(), now.getAsLong()).toString());
            assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.RECOVERY,
                    grants.classify(shuttle.key(), Optional.of(carrier.key()), 3.0, now.getAsLong()).kind(),
                    "settling out of the bay she was built in");
            assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.IMPACT,
                    grants.classify(shuttle.key(), Optional.of(carrier.key()), 60.0, now.getAsLong()).kind(),
                    "a 60 m/s launch into her own bay wall is a ram");
            assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.IMPACT,
                    grants.classify(shuttle.key(), Optional.empty(), 3.0, now.getAsLong()).kind(),
                    "the launch covers her carrier, not the world");

            rig.flyIntoTheBay(shuttle);
            HangarResponse recover = rig.press(PLAYER, TenderHull.SHUTTLE_CONSOLE, HangarAction.RECOVER);
            assertInstanceOf(HangarResponse.Accepted.class, recover, recover.toString());
            rig.runUntil(1, () -> false);
            java.util.OptionalDouble level = java.util.OptionalDouble.of(0.0);
            assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.CONTROLLED,
                    grants.classify(shuttle.key(), Optional.of(carrier.key()), 2.0, level, now.getAsLong()).kind(),
                    "a recovery flown in slowly and level is a controlled contact");
            // Her launch's settling grant (any tilt, her carrier) and any settling grant from being built would
            // cover the next contacts by themselves; in play they end once she is seen quiet, which this harness
            // never reports. End them here, so what is left is the recovery's dock alone.
            for (dev.voidcraft.model.collision.ContactAuthorization.Cause cause
                    : dev.voidcraft.model.collision.ContactAuthorization.Cause.values()) {
                if (cause.kind() == dev.voidcraft.model.collision.ContactAuthorization.Kind.RECOVERY) {
                    grants.revoke(shuttle.key(), cause);
                    grants.revoke(carrier.key(), cause);
                }
            }
            assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.CONTROLLED,
                    grants.classify(shuttle.key(), Optional.of(carrier.key()), 2.0, level, now.getAsLong()).kind(),
                    "the recovery's own dock still holds her, level");
            assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.IMPACT,
                    grants.classify(shuttle.key(), Optional.of(carrier.key()), 2.0,
                            java.util.OptionalDouble.of(45.0), now.getAsLong()).kind(),
                    "rolled 45 degrees into the bay it is not a dock");
            assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.IMPACT,
                    grants.classify(carrier.key(), Optional.of(new dev.voidcraft.model.ship.ShipKey(987_654L)), 2.0,
                            level, now.getAsLong()).kind(),
                    "the carrier gains nothing against a third ship");
            rig.runUntil(800, () -> rig.state(rig.shuttleBay) != HangarBayState.RECOVERING);
            assertEquals(HangarBayState.DOCKED, rig.state(rig.shuttleBay), rig.transcript());
        } finally {
            dev.voidcraft.bootstrap.collision.SoftContactGrants.install(Optional::empty, () -> 0);
        }
    }

    // ------------------------------------------------------------------ launch preconditions

    @Test
    void aLaunchIsRefusedForTheFlagPermissionReachSpeedDoorAndSiteAndWhileTheBayIsBusyOrOut() {
        Rig rig = new Rig();
        BlockCell shuttleConsole = TenderHull.SHUTTLE_CONSOLE;

        assertRefused(HangarFault.OUT_OF_REACH, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH));
        rig.standAt(PLAYER, shuttleConsole);
        rig.standAt(STRANGER, shuttleConsole);
        assertRefused(HangarFault.NOT_PERMITTED, rig.press(STRANGER, shuttleConsole, HangarAction.LAUNCH));
        rig.devTools = false;
        assertRefused(HangarFault.DEV_TOOLS_DISABLED, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH));
        rig.devTools = true;
        assertRefused(HangarFault.NOT_OFFERED, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH_POD));
        assertRefused(HangarFault.NOT_OUT, rig.press(PLAYER, shuttleConsole, HangarAction.RECOVER));

        rig.harness.world.setVelocities(rig.carrier().key(), new WorldVector(1.5, 0, 0), WorldVector.ZERO);
        assertRefused(HangarFault.CARRIER_MOVING, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH));
        rig.harness.world.setVelocities(rig.carrier().key(), WorldVector.ZERO, WorldVector.ZERO);

        // Somebody standing where she would be built.
        WorldPoint mouth = rig.frame(rig.carrier()).toWorld(
                rig.site(TenderHull.SHUTTLE_BAY).mouth().centreInModel());
        BlockRegion astern = BlockRegion.between(
                new BlockCell((int) mouth.x() - 12, FakeScenarioStage.SURFACE_Y, (int) mouth.z() - 40),
                new BlockCell((int) mouth.x() + 12, FakeScenarioStage.SURFACE_Y + 12, (int) mouth.z() - 2));
        rig.stage.occupy(astern, "1 entity, first minecraft:zombie");
        assertRefused(HangarFault.SITE_OBSTRUCTED, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH));
        rig.stage.vacate(astern);

        // The pod bay's hatch is closed when she is built.
        rig.standAt(PLAYER, TenderHull.POD_CONSOLE);
        assertRefused(HangarFault.DOOR_CLOSED, rig.press(PLAYER, TenderHull.POD_CONSOLE, HangarAction.LAUNCH_POD));
        assertEquals(HangarBayState.DOCKED, rig.state(rig.podBay), "a refusal changes nothing");

        // The panel says the same things the refusals do.
        HangarPanel panel = rig.hangars.panel(PLAYER, PlacedBlock.host(FakeShipWorld.OVERWORLD,
                rig.carrier().local(TenderHull.POD_CONSOLE))).value().orElseThrow();
        assertEquals("Pod Bay", panel.bay());
        assertEquals(List.of(HangarAction.LAUNCH_POD), panel.actions());
        assertTrue(panel.lines().contains("Exterior door: CLOSED (2 of 2 leaves)"), panel.lines().toString());
        assertTrue(panel.lines().contains("Craft out on this server: 0 of " + HangarService.MAX_CRAFT_OUT),
                panel.lines().toString());

        // Accepted, then busy while it builds, then out: one craft per bay.
        rig.standAt(PLAYER, shuttleConsole);
        assertInstanceOf(HangarResponse.Accepted.class, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH));
        assertRefused(HangarFault.BAY_BUSY, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH));
        assertRefused(HangarFault.BAY_BUSY, rig.press(PLAYER, shuttleConsole, HangarAction.RECOVER));
        rig.runUntil(2_400, () -> rig.state(rig.shuttleBay) != HangarBayState.LAUNCHING);
        assertEquals(HangarBayState.OUT, rig.state(rig.shuttleBay), rig.transcript());
        assertRefused(HangarFault.NOT_DOCKED, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH));
        assertRefused(HangarFault.NOT_DOCKED, rig.press(PLAYER, shuttleConsole, HangarAction.LAUNCH_AND_BOARD));
    }

    @Test
    void aLaunchIsRefusedWhileTheServerHasAsManyCraftOutAsItAllows() {
        // A server allows MAX_CRAFT_OUT; this one allows one, so the Tender's two bays can reach it.
        Rig rig = new Rig(1);
        ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
        int ships = rig.stage.liveShips();
        rig.openPodHatch();

        rig.standAt(PLAYER, TenderHull.POD_CONSOLE);
        HangarResponse full = rig.press(PLAYER, TenderHull.POD_CONSOLE, HangarAction.LAUNCH_POD);
        assertRefused(HangarFault.SERVER_LIMIT, full);
        assertEquals("1 of 1 are out", ((HangarResponse.Refused) full).detail());
        assertEquals(HangarBayState.DOCKED, rig.state(rig.podBay), "a refusal changes nothing");
        assertEquals(ships, rig.stage.liveShips(), "no pod was built");
        HangarPanel panel = rig.hangars.panel(PLAYER, PlacedBlock.host(FakeShipWorld.OVERWORLD,
                rig.carrier().local(TenderHull.POD_CONSOLE))).value().orElseThrow();
        assertTrue(panel.lines().contains("Craft out on this server: 1 of 1"), panel.lines().toString());
        assertTrue(rig.hangars.status().get(0).contains("(1 of 1 craft out on this server)"),
                rig.hangars.status().toString());

        // A craft being recovered still counts: the slot is free only once she is docked.
        rig.flyIntoTheBay(shuttle);
        rig.standAt(PLAYER, TenderHull.SHUTTLE_CONSOLE);
        assertInstanceOf(HangarResponse.Accepted.class,
                rig.press(PLAYER, TenderHull.SHUTTLE_CONSOLE, HangarAction.RECOVER));
        assertEquals(HangarBayState.RECOVERING, rig.state(rig.shuttleBay));
        rig.standAt(PLAYER, TenderHull.POD_CONSOLE);
        assertRefused(HangarFault.SERVER_LIMIT, rig.press(PLAYER, TenderHull.POD_CONSOLE, HangarAction.LAUNCH_POD));
        rig.runUntil(800, () -> rig.state(rig.shuttleBay) != HangarBayState.RECOVERING);
        assertEquals(HangarBayState.DOCKED, rig.state(rig.shuttleBay), rig.transcript());

        rig.launch(rig.podBay, TenderHull.POD_CONSOLE, HangarAction.LAUNCH_POD);
        rig.standAt(PLAYER, TenderHull.SHUTTLE_CONSOLE);
        assertRefused(HangarFault.SERVER_LIMIT,
                rig.press(PLAYER, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH));
    }

    @Test
    void aCraftLimitIsOneToTheServersOwn() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        for (int limit : new int[] {0, HangarService.MAX_CRAFT_OUT + 1}) {
            assertThrows(IllegalArgumentException.class, () -> new HangarService(harness.systems, stage,
                    harness.world.locator(), harness.world.proximity(), () -> true, player -> true, limit));
        }
    }

    // ------------------------------------------------------------------ recovery preconditions

    @Test
    void aRecoveryIsRefusedOutsideTheBayMovingHeldOccupiedOrObstructed() {
        Rig rig = new Rig();
        BlockCell console = TenderHull.SHUTTLE_CONSOLE;
        ScenarioShip shuttle = rig.launch(rig.shuttleBay, console, HangarAction.LAUNCH);

        assertRefused(HangarFault.NOT_IN_BAY, rig.press(PLAYER, console, HangarAction.RECOVER));
        rig.flyIntoTheBay(shuttle);

        rig.harness.world.setVelocities(shuttle.key(), new WorldVector(0, 0, 0.8), WorldVector.ZERO);
        assertRefused(HangarFault.CRAFT_MOVING, rig.press(PLAYER, console, HangarAction.RECOVER));
        rig.harness.world.setVelocities(shuttle.key(), WorldVector.ZERO, WorldVector.ZERO);

        // Somebody at her Helm holding its lease.
        ShipHandle handle = shuttle.handle(rig.harness.systems.directory()).orElseThrow();
        StationDescriptor helm = rig.harness.stations.stationsOf(shuttle.key(), StationRoles.HELM).get(0);
        SessionKey pilot = new SessionKey(9_282L, 1L);
        assertTrue(rig.harness.stationGateway.openSession(pilot, ActorKeys.fromUuid(STRANGER), handle, helm.id(),
                StationAccessMode.SERVER, rig.harness.tick()).isAvailable());
        assertTrue(rig.harness.stationGateway.acquire(pilot, rig.harness.tick()).isAvailable());
        assertRefused(HangarFault.HELM_HELD, rig.press(PLAYER, console, HangarAction.RECOVER));
        rig.harness.stationGateway.release(pilot, rig.harness.tick());
        rig.harness.stationGateway.closeSession(pilot, rig.harness.tick());

        // Somebody aboard, or standing where the shell goes.
        BlockRegion shell = rig.site(TenderHull.SHUTTLE_BAY).shellBounds();
        WorldPoint low = rig.frame(rig.carrier()).toWorld(shell.min().cornerInModel());
        BlockRegion inTheBay = BlockRegion.between(
                new BlockCell((int) Math.floor(low.x()), (int) Math.floor(low.y()), (int) Math.floor(low.z())),
                new BlockCell((int) Math.floor(low.x()) + 1, (int) Math.floor(low.y()) + 1,
                        (int) Math.floor(low.z()) + 1));
        rig.stage.occupy(inTheBay, "1 entity, first minecraft:player");
        assertRefused(HangarFault.OCCUPIED, rig.press(PLAYER, console, HangarAction.RECOVER));
        rig.stage.vacate(inTheBay);

        // A block put where the shell goes.
        ShipHandle carrier = rig.carrier().handle(rig.harness.systems.directory()).orElseThrow();
        BlockCell shellCell = rig.site(TenderHull.SHUTTLE_BAY).shellBlocks().keySet().iterator().next();
        assertTrue(rig.harness.systems.blocks().commit(new BlockMutationPlan(carrier, new PlanId(77_282L),
                List.of(new BlockMutation.SetBlock(shellCell, STONE, Optional.empty())))).isAvailable());
        assertRefused(HangarFault.BAY_OBSTRUCTED, rig.press(PLAYER, console, HangarAction.RECOVER));
        assertTrue(rig.harness.systems.blocks().commit(new BlockMutationPlan(carrier, new PlanId(77_283L),
                List.of(new BlockMutation.RemoveBlock(shellCell)))).isAvailable());

        assertEquals(HangarBayState.OUT, rig.state(rig.shuttleBay), "every refusal left her out");
        assertInstanceOf(HangarResponse.Accepted.class, rig.press(PLAYER, console, HangarAction.RECOVER));
        rig.runUntil(800, () -> rig.state(rig.shuttleBay) != HangarBayState.RECOVERING);
        assertEquals(HangarBayState.DOCKED, rig.state(rig.shuttleBay), rig.transcript());
    }

    // ------------------------------------------------------------------ boarding and the hatch

    @Test
    void launchAndBoardPutsThePlayerAtHerHelmAndHerHatchCyclesForThem() {
        Rig rig = new Rig();
        ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH_AND_BOARD);
        ShipFrame frame = rig.frame(shuttle);
        BlockCell seat = shuttle.local(HangarCraft.cellToward(ShuttleHull.COCKPIT, BlockFacing.NORTH));
        WorldPoint expected = frame.toWorld(new ModelPoint(seat.x() + 0.5, seat.y() + 0.05, seat.z() + 0.5));
        WorldPoint boarded = rig.stage.boardedAt(PLAYER).orElseThrow(() -> new AssertionError(rig.transcript()));
        assertEquals(expected.x(), boarded.x(), 1e-6);
        assertEquals(expected.y(), boarded.y(), 1e-6);
        assertEquals(expected.z(), boarded.z(), 1e-6);
        DogfightScenarioIntegrationTest.assertBeats(rig.stage, "You are aboard the Shuttle at her Helm");

        // Walking up to the inner hatch from the cabin cycles her airlock for the one who launched her.
        BlockCell byTheHatch = shuttle.local(HangarCraft.cellToward(new BlockCell(0, 1, -1), BlockFacing.NORTH));
        rig.stage.walk(PLAYER, frame.toWorld(new ModelPoint(byTheHatch.x() + 0.5, byTheHatch.y() + 0.05,
                byTheHatch.z() + 0.5)));
        rig.runUntil(20, () -> rig.stage.announcements().stream().anyMatch(line -> line.contains("hatch: cycling")));
        DogfightScenarioIntegrationTest.assertBeats(rig.stage, "Shuttle hatch: cycling to the interior for you");
        assertTrue(rig.stage.announcements().stream().filter(line -> line.contains("hatch: cycling"))
                .noneMatch(line -> line.contains("refused")), rig.transcript());
    }

    // ------------------------------------------------------------------ the escape pod

    @Test
    void anEscapePodLaunchesOnceHerHatchIsOpenAndDriftsWithNoEngines() {
        Rig rig = new Rig();
        rig.openPodHatch();
        ScenarioShip pod = rig.launch(rig.podBay, TenderHull.POD_CONSOLE, HangarAction.LAUNCH_POD);

        assertEquals(1, count(rig, pod, PowerTypes.GENERATOR));
        assertEquals(ComponentGrade.LIGHT, rig.read().generators(pod.key()).get(0).grade());
        assertEquals(1, count(rig, pod, AtmosphereTypes.LIFE_SUPPORT));
        ComponentRecord core = rig.read().generators(pod.key()).get(0);
        assertTrue(rig.read().generationServing(pod.key(), core.key()) > 0, "her core generates");
        assertEquals(Optional.empty(), rig.hangars.powered(pod), "her life support is on her core's network");
        for (ComponentTypeId engine : List.of(ThrusterTypes.MANEUVERING_THRUSTER, ThrusterTypes.MAIN_ENGINE,
                ThrusterTypes.LIFT_ENGINE)) {
            assertEquals(0, count(rig, pod, engine), "a pod has no " + engine);
        }
        assertTrue(rig.harness.stations.stationsOf(pod.key()).isEmpty(), "a pod has no console");
        ShipComputerFit.assertNone(rig.harness, pod.key(), "the escape pod");
        // The plate she was assembled from is taken off: what flies is the capsule alone.
        Map<BlockCell, BlockTypeId> blocks = blocks(rig, pod);
        assertEquals(EscapePodHull.blueprint().size(), blocks.size(), blocks.toString());
        assertFalse(blocks.containsValue(STONE), "no plate stone is left on her");

        // About ten metres outboard of the hatch.
        HangarSite bay = rig.site(TenderHull.POD_BAY);
        double mouthFace = rig.frame(rig.carrier()).toWorld(new ModelPoint(bay.mouth().x(), bay.mouth().y() + 0.5,
                bay.mouth().z() + 0.5)).x();
        BlockRegion hull = HangarCraft.ESCAPE_POD.boundsToward(BlockFacing.WEST);
        double nearEnd = rig.frame(pod).toWorld(new ModelPoint(pod.hullOrigin().x() + hull.max().x() + 1.0, 0, 0))
                .x();
        double gap = mouthFace - nearEnd;
        assertTrue(gap >= 9.5 && gap <= 11.0, "the pod's near end is " + gap + " m off the hatch");

        // One action, once: a pod does not come back.
        assertRefused(HangarFault.NOT_OFFERED, rig.press(PLAYER, TenderHull.POD_CONSOLE, HangarAction.RECOVER));
        assertRefused(HangarFault.NOT_DOCKED, rig.press(PLAYER, TenderHull.POD_CONSOLE, HangarAction.LAUNCH_POD));
    }

    // ------------------------------------------------------------------ DOCK (ADR-0081 D3)

    @Test
    void aDockBeamLeadsTheShuttleToHerDockCellAlignedAndSheIsThenRecovered() {
        Rig rig = new Rig(HangarService.MAX_CRAFT_OUT, true);
        rig.harness.tractors.useDocks(rig.hangars);
        rig.harness.world.integrateRotation(true);
        ScenarioShip carrier = rig.carrier();
        ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
        // Live, the Tender stands on her pad and the beam's reaction does not turn her. The fake has no
        // contact, and nothing damps a free hull's spin, so she is weighed here as the ground holds her: a
        // thousand tonnes a block, too heavy for the reaction to move. The shuttle is free to turn.
        rig.harness.world.recentreOnBlocks(carrier.key(), 1.0e6);
        rig.harness.world.inertiaFromBlocks(carrier.key(), 1.0e6);

        // Left 20 degrees off her bay's heading and 2 m to one side, as a pilot might leave her.
        ShipFrame out = rig.frame(shuttle);
        rig.harness.world.reposition(shuttle.key(), out.worldAnchor().plus(new WorldVector(2.0, 0.0, 0.0)),
                Rotation.ofAxisAngle(0.0, 1.0, 0.0, Math.toRadians(20.0)));
        double before = attitudeDegrees(rig, carrier, shuttle);
        assertTrue(before > 19.0, "she starts turned away: " + before);

        // The bay's gunner owns the shuttle for the beam, and presses DOCK on T1 down the bay.
        ScriptedCrew crew = rig.run.context().crew();
        CrewSeat gunner = crew.seat("Tender gunner", carrier, StationRoles.TACTICAL, true);
        rig.harness.systems.protection().scoped().grant(rig.run.context().scope(), shuttle.key(),
                new DamageClaim(gunner.actor(), Set.of()), rig.harness.systems.protection().fileClaims());
        assertEquals(1, rig.read().components(carrier.key(), TractorTypes.EMITTER).size());
        CrewAction dock = crew.tractor(gunner, 1, TractorMode.DOCK);
        assertTrue(dock.accepted(), dock.describe());
        rig.runUntil(6_000, () -> link(rig, carrier).flatMap(TractorViews.Link::dock)
                .filter(TractorViews.Dock::docked).isPresent());
        TractorViews.Link held = link(rig, carrier).orElseThrow(() -> new AssertionError(
                "the beam let go: " + rig.harness.tractors.emittersOf(carrier.key()) + "; " + crew.drainReport(dock)));
        TractorViews.Dock progress = held.dock().orElseThrow();
        assertTrue(progress.docked(), "DOCKED within the budget: " + progress);
        assertEquals("Shuttle Bay", progress.name());
        assertEquals(TractorMode.DOCK, held.mode());

        // What the issue asks, measured from the two frames rather than taken from the beam's report.
        double attitude = attitudeDegrees(rig, carrier, shuttle);
        assertTrue(attitude <= 5.0, "aligned within 5 degrees: " + attitude);
        ShipFrame carrierFrame = rig.frame(carrier);
        ModelPoint reference = carrierFrame.toModel(rig.frame(shuttle).toWorld(shuttle.hullOrigin().centreInModel()));
        ModelPoint dockCell = rig.site(TenderHull.SHUTTLE_BAY).dock().centreInModel();
        assertTrue(reference.minus(dockCell).length() <= 0.5, "at her dock cell: " + reference + " vs " + dockCell);
        double relative = HangarService.relativeSpeed(
                rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(carrier.key())).orElseThrow(),
                rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(shuttle.key())).orElseThrow());
        assertTrue(relative < HangarService.MAX_RELATIVE_SPEED, "at rest relative to the Tender: " + relative);

        // RELEASE ends the link at once, and the recovery the dock was for then succeeds.
        crew.tractor(gunner, 1, TractorMode.RELEASE);
        rig.runUntil(4, () -> link(rig, carrier).isEmpty());
        assertTrue(link(rig, carrier).isEmpty(), "released");
        rig.standAt(PLAYER, TenderHull.SHUTTLE_CONSOLE);
        HangarResponse recover = rig.press(PLAYER, TenderHull.SHUTTLE_CONSOLE, HangarAction.RECOVER);
        assertInstanceOf(HangarResponse.Accepted.class, recover, recover.toString());
        rig.runUntil(800, () -> rig.state(rig.shuttleBay) != HangarBayState.RECOVERING);
        assertEquals(HangarBayState.DOCKED, rig.state(rig.shuttleBay), rig.transcript());
    }

    @Test
    void aDockIsRefusedWithNoBayAndForAHullTheBayWasNotBuiltFor() {
        Rig rig = new Rig();
        ScenarioShip carrier = rig.carrier();
        ShipHandle tender = carrier.handle(rig.harness.systems.directory()).orElseThrow();
        ModelPoint emitter = carrier.local(TenderHull.BAY_TRACTOR).centreInModel();

        // Nothing is out: the shuttle's bay has no craft for a beam to lead in.
        TractorDocks.Resolution nothingOut = rig.hangars.resolve(tender, emitter, tender);
        assertEquals(Optional.of(TractorFaultCode.DOCK_UNFIT), nothingOut.refusal(), nothingOut.detail());

        ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
        ShipHandle craft = shuttle.handle(rig.harness.systems.directory()).orElseThrow();
        // The shuttle has no bay of her own, so nothing may be docked into her.
        TractorDocks.Resolution fromTheShuttle = rig.hangars.resolve(craft, ModelPoint.ORIGIN, tender);
        assertEquals(Optional.of(TractorFaultCode.NO_DOCK_POINT), fromTheShuttle.refusal(), fromTheShuttle.detail());
        // Her own bay takes her: bow out of the mouth, deck level, her hull origin to the dock cell.
        TractorDocks.DockPoint point = rig.hangars.resolve(tender, emitter, craft).point().orElseThrow();
        assertEquals("Shuttle Bay", point.name());
        assertEquals(rig.site(TenderHull.SHUTTLE_BAY).dock().centreInModel(), point.dock());
        assertEquals(new ModelVector(0, 0, -1), point.dockForward());
        assertEquals(shuttle.hullOrigin().centreInModel(), point.reference());
    }

    private static Optional<TractorViews.Link> link(Rig rig, ScenarioShip carrier) {
        return rig.harness.tractors.emittersOf(carrier.key()).stream().flatMap(emitter -> emitter.link().stream())
                .findFirst();
    }

    /** The angle between the shuttle's bow and her bay's outward direction, both in the world. */
    private static double attitudeDegrees(Rig rig, ScenarioShip carrier, ScenarioShip shuttle) {
        WorldVector outward = rig.frame(carrier).toWorld(new ModelVector(0, 0, -1));
        WorldVector bow = rig.frame(shuttle).toWorld(new ModelVector(0, 0, -1));
        double cos = (outward.x() * bow.x() + outward.y() * bow.y() + outward.z() * bow.z())
                / (outward.length() * bow.length());
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos))));
    }

    // ------------------------------------------------------------------ cleanup

    @Test
    void stoppingTheScenarioDeletesEveryCraftOutAndEveryLaunchUnderWay() {
        Rig rig = new Rig();
        rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
        rig.openPodHatch();
        rig.standAt(PLAYER, TenderHull.POD_CONSOLE);
        assertInstanceOf(HangarResponse.Accepted.class,
                rig.press(PLAYER, TenderHull.POD_CONSOLE, HangarAction.LAUNCH_POD));
        // Far enough in that the pod's plate has been assembled, not far enough to finish.
        rig.runUntil(200, () -> rig.stage.liveShips() == 3);
        assertEquals(3, rig.stage.liveShips(), rig.transcript());
        assertEquals(HangarBayState.LAUNCHING, rig.state(rig.podBay));

        List<String> lines = rig.manager.stop();
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Cleanup complete")), String.join("\n", lines));
        assertEquals(0, rig.stage.liveShips(), "the carrier, the shuttle out and the pod being launched are gone");
        assertTrue(rig.hangars.bays().isEmpty(), "her bays went with her");
        assertEquals(0, rig.stage.forcedChunks(), "force-loads");
        assertEquals(0, rig.stage.padsStanding(), "pads");
        assertEquals(0, rig.stage.worldBlocks(), "world blocks");
    }

    @Test
    void aServerStopDeletesEveryCraftOut() {
        Rig rig = new Rig();
        ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
        rig.hangars.shutdown();
        assertTrue(rig.hangars.bays().isEmpty());
        assertEquals(1, rig.stage.liveShips(), "only the carrier is left for the scenario's own shutdown");
        assertNotEquals(ShipLifecycleState.ACTIVE,
                rig.harness.systems.directory().stateOf(shuttle.key()).value().orElse(ShipLifecycleState.RETIRED));
        rig.manager.shutdown();
        assertEquals(0, rig.stage.liveShips());
    }

    @Test
    void aShuttleLostWhileOutLeavesItsBayDockedAgain() {
        Rig rig = new Rig();
        ScenarioShip shuttle = rig.launch(rig.shuttleBay, TenderHull.SHUTTLE_CONSOLE, HangarAction.LAUNCH);
        // Deleted from under the bay, as an operator's /vs delete would.
        rig.stage.deleteShip(shuttle.ticket().orElseThrow());
        rig.runUntil(2 * HangarService.SUPERVISE_PERIOD + 2,
                () -> rig.state(rig.shuttleBay) == HangarBayState.DOCKED);
        assertEquals(HangarBayState.DOCKED, rig.state(rig.shuttleBay), rig.transcript());
        Map<BlockCell, BlockTypeId> carrier = blocks(rig, rig.carrier());
        rig.site(TenderHull.SHUTTLE_BAY).shellBlocks().forEach((cell, placement) ->
                assertEquals(placement.type(), carrier.get(cell), "a fresh shell stands at " + cell));
        DogfightScenarioIntegrationTest.assertBeats(rig.stage, "the Shuttle was lost");
    }
}
