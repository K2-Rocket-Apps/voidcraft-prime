package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamJoin;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.warp.WarpDriveModel;
import dev.voidcraft.domain.warp.WarpEffect;
import dev.voidcraft.domain.warp.WarpFacts;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.domain.warp.WarpTuning;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The master plan's section 9, step 6, and ADR-0187 D5, end to end: a guest inside the bubble shoots her host's warp
 * coils out, by beam fire through the real Tactical station pipeline and the damage engine (nothing deletes a coil),
 * and the host's drive, read from his coil components as {@code WarpRuntime} reads it, has none left; his transit
 * drops out with {@code COIL_LOST}, and the guest riding his field drops out with him, where he did, on the same tick.
 */
class GuestFireBreaksTheHostsCoilsTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c011");
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final BlockCell BEAM = new BlockCell(0, 1, 3);
    private static final BlockTypeId LIGHT_COIL = GradedBlocks.variant(WarpCoilTypes.COIL_BLOCK, ComponentGrade.LIGHT);
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a-b"),
            new CelestialKey("voidcraft", "a"), new CelestialKey("voidcraft", "b"), 1L, 1e16, 0, "A", "B");
    private static final WarpMachine MACHINE = new WarpMachine(WarpTuning.standard());

    private int plates;
    private long sequence;
    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();

    @Test
    void aGuestShootsHerHostsCoilsOutAndBothDropOut() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey guestShip = guest(harness);
        ShipKey hostShip = host(harness);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> beamReady(read, guestShip) && coils(harness, hostShip).coils() == 2);
        assertEquals(2, coils(harness, hostShip).coils(), "the host's two coils are components of his");

        // He is in transit, carrying her in his bubble; with his coils whole he rides on, and so does she.
        WarpRecord host = new WarpRecord(hostShip, State.TRANSIT, 7, 10, Optional.of(LEG), 0, 100, 100, 0, true,
                100, 1000, 300, DropCause.NONE, Refusal.NONE, 0, Optional.empty());
        WarpRecord guest = SlipstreamJoin.adopted(new WarpRecord(guestShip, State.TRANSIT, 4, 10, Optional.of(LEG),
                0, 100, 100, 0, true, 100, 1000, 300, DropCause.NONE, Refusal.NONE, 0, Optional.empty()),
                new WarpRecord.Bubble(hostShip, 7, BubbleSlots.Side.BEHIND, 0, 0, 0, 400));
        long tick = 500;
        WarpMachine.Step riding = MACHINE.tick(host, facts(coils(harness, hostShip)), tick);
        assertEquals(State.TRANSIT, riding.record().state(), "whole coils: he rides on");
        assertEquals(Optional.empty(), SlipstreamJoin.ending(MACHINE, guest, Optional.of(riding.record()), tick));

        // She fires at him from inside the bubble until his drive has no coil left.
        SessionKey seat = seatAtTactical(harness, guestShip);
        int hulls = 0;
        for (int shot = 0; shot < 120 && coils(harness, hostShip).coils() > 0; shot++) {
            FireResult result = fire(harness, read, guestShip, seat);
            assertEquals(FireOutcome.HIT_HULL, result.outcome(), "every shot strikes his hull: " + result);
            hulls++;
        }
        harness.runUntil(null, 2, () -> false);
        WarpDriveModel left = coils(harness, hostShip);
        assertEquals(0, left.coils(), "her fire shot his coils out (" + hulls + " hits)");
        assertTrue(harness.registry.byCapability(hostShip, WarpCoilTypes.COIL_CAPABILITY).stream()
                .noneMatch(WarpCoilTypes::intact), "no coil of his is intact");

        // His next transit tick drops him out for the coils, and she drops out with him, where he did.
        WarpMachine.Step his = MACHINE.tick(riding.record(), facts(left), tick + 1);
        assertEquals(State.DROPPING_OUT, his.record().state(), his.toString());
        assertEquals(DropCause.COIL_LOST, his.record().dropCause());
        WarpMachine.Step hers = SlipstreamJoin.ending(MACHINE, guest, Optional.of(his.record()), tick + 1)
                .orElseThrow();
        assertEquals(State.DROPPING_OUT, hers.record().state());
        assertEquals(DropCause.HOST_DROPPED, hers.record().dropCause());
        assertEquals(his.record().reachedPermille(), hers.record().reachedPermille(), "where he dropped out");
        assertTrue(hers.effects().stream().anyMatch(effect -> effect instanceof WarpEffect.MoveToLanePoint move
                && move.reachedPermille() == his.record().reachedPermille()), "she is put out at his point: " + hers);
    }

    // ----------------------------------------------------------------------------------------- the drive

    private static WarpDriveModel coils(ScenarioHarness harness, ShipKey ship) {
        return WarpDriveModel.of(harness.registry.byCapability(ship, WarpCoilTypes.COIL_CAPABILITY),
                WarpDriveModel.REFERENCE_MASS_KILOGRAMS, 1.0);
    }

    /** His facts in transit, with his drive as his coils give it and everything else well. */
    private static WarpFacts facts(WarpDriveModel drive) {
        return new WarpFacts(true, new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(LEG), true),
                new WarpFacts.DriveFacts(drive.coils(), drive.damaged(), 1_000, 250, 1_000, 600, 1_000, 10_000, 400),
                new WarpFacts.CoreFacts(true, false, false, false), true, false, false, 5, true, false, List.of(),
                false, true, false);
    }

    // -------------------------------------------------------------------------------------- building

    /** The guest: a plate with two generators, a conduit run, a beam mount facing her host and a Tactical console. */
    private ShipKey guest(ScenarioHarness harness) {
        ShipKey ship = plate(harness, new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 40.5, 0.5));
        BlockCell centre = centres.get(ship);
        place(harness, ship, centre, new BlockCell(-2, 1, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(2, 1, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
        for (int x = -1; x <= 1; x++) {
            place(harness, ship, centre, new BlockCell(x, 1, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ship, centre, new BlockCell(0, 1, 1), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(0, 1, 2), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, BEAM, WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(0, 1, -2), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        return ship;
    }

    /** The host: 40 m off her bow, a stone block whose face toward her is two warp coils deep on her beam's line. */
    private ShipKey host(ScenarioHarness harness) {
        ShipKey ship = plate(harness, new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 40.5, 40.5));
        BlockCell centre = centres.get(ship);
        for (int x = -3; x <= 3; x++) {
            for (int y = 1; y <= 5; y++) {
                for (int z = -2; z <= 3; z++) {
                    boolean coil = x == 0 && y == 1 && z <= -1;
                    place(harness, ship, centre, new BlockCell(x, y, z), coil ? LIGHT_COIL : STONE,
                            BlockFacing.NORTH);
                }
            }
        }
        return ship;
    }

    private ShipKey plate(ScenarioHarness harness, WorldPoint at) {
        plates++;
        BlockCell centre = new BlockCell(4_096 * plates, 128, 4_096 * plates);
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                blocks.put(centre.offset(dx, 0, dz), STONE);
            }
        }
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(), at, Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(centre.offset(-64, -128, -64), centre.offset(63, 191, 63));
        ShipKey ship = harness.world.addShip(frame, new MassProperties(49 * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), blocks, claim);
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        centres.put(ship, centre);
        return ship;
    }

    private static void place(ScenarioHarness harness, ShipKey ship, BlockCell centre, BlockCell local,
            BlockTypeId type, BlockFacing facing) {
        harness.world.placeOriented(ship, centre.offset(local.x(), local.y(), local.z()), type, facing);
    }

    // ---------------------------------------------------------------------------------------- firing

    private static SessionKey seatAtTactical(ScenarioHarness harness, ShipKey ship) {
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(ship, StationRoles.TACTICAL).isEmpty());
        var station = harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(0);
        SessionKey session = new SessionKey(7_441L, 1);
        harness.stationGateway.openSession(session, ActorKeys.fromUuid(PLAYER), harness.world.handleOf(ship),
                station.id(), StationAccessMode.SERVER, harness.tick()).orElseThrow();
        harness.stationGateway.acquire(session, harness.tick()).orElseThrow();
        return session;
    }

    private FireResult fire(ScenarioHarness harness, ScenarioReadouts read, ShipKey ship, SessionKey seat) {
        ComponentKey beam = read.components(ship, WeaponTypes.BEAM_MOUNT).get(0).key();
        harness.runUntil(null, 400, () -> read.weaponReady(ship, beam));
        TacticalFirePresets.Submit submit = (TacticalFirePresets.Submit) TacticalFirePresets.weaponFire(
                harness.bridgeStatus, ship, 1);
        var station = harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, submit.kind(),
                harness.world.handleOf(ship), station.id(), submit.target(), submit.payload()), harness.tick());
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
        long pressed = sequence;
        harness.runUntil(null, 60, () -> latest(harness, seat)
                .filter(result -> result.sequence() == pressed && !result.outcome().interim()).isPresent());
        FireResult result = latest(harness, seat).orElseThrow();
        assertEquals(pressed, result.sequence(), "the result answers this press: " + result);
        return result;
    }

    private static Optional<FireResult> latest(ScenarioHarness harness, SessionKey seat) {
        List<FireResult> results = harness.fireResults.resultsOf(seat);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(results.size() - 1));
    }

    private static boolean beamReady(ScenarioReadouts read, ShipKey ship) {
        return !read.components(ship, WeaponTypes.BEAM_MOUNT).isEmpty()
                && read.weaponReady(ship, read.components(ship, WeaponTypes.BEAM_MOUNT).get(0).key());
    }
}
