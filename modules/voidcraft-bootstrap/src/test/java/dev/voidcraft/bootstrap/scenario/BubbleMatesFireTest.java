package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.bootstrap.warp.BubbleFlight;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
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
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationRoles;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The master plan's section 9, step 5: inside the bubble both ships can shoot, while she flies. Two gunboats face each
 * other through the real Tactical station pipeline, with the warp's domain hold as the bootstrap installs it
 * ({@link BubbleFlight#held}): alone in warp neither may fire; as host and free guest each strikes the other's hull
 * while the guest moves, from 40 m out to 100 m.
 */
class BubbleMatesFireTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000b0b1");
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final double Y = FakeScenarioStage.SURFACE_Y + 40.5;

    private int plates;
    private long sequence;
    private long seatKey = 7_551L;
    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();

    @Test
    void hostAndFreeGuestShootEachOtherWhileSheFliesAndAloneNeitherMay() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey guest = gunboat(harness, new WorldPoint(0.5, Y, 0.5), BlockFacing.SOUTH, 1);
        ShipKey host = gunboat(harness, new WorldPoint(0.5, Y, 40.5), BlockFacing.NORTH, -1);
        Map<ShipKey, BubbleFlight.Place> places = new HashMap<>(Map.of(guest, BubbleFlight.Place.ALONE, host,
                BubbleFlight.Place.ALONE));
        harness.stationBus.useDomainHold((ship, domain) -> BubbleFlight.held(domain,
                places.getOrDefault(ship, BubbleFlight.Place.ALONE)));
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> beamReady(read, guest) && beamReady(read, host));
        SessionKey hers = seatAtTactical(harness, guest);
        SessionKey his = seatAtTactical(harness, host);

        // Each in warp alone: the press is refused before anything is queued.
        assertEquals(StationFaultCode.WRONG_CONTEXT, refused(harness, guest, hers));
        assertEquals(StationFaultCode.WRONG_CONTEXT, refused(harness, host, his));

        // In one bubble, her break-in over: she flies back from 40 m to 100 m and a metre aside each time (so each
        // shot meets plating the last one did not hole), and each shot strikes home both ways.
        places.put(guest, BubbleFlight.Place.FREE);
        places.put(host, BubbleFlight.Place.WITH_OTHERS);
        double[][] path = {{0.5, 0.5}, {1.5, -29.5}, {2.5, -59.5}};
        for (double[] at : path) {
            harness.world.reposition(guest, new WorldPoint(at[0], Y, at[1]), Rotation.IDENTITY);
            harness.runUntil(null, 2, () -> false);
            String where = (40.5 - at[1]) + " m";
            FireResult out = fire(harness, read, guest, hers);
            assertEquals(FireOutcome.HIT_HULL, out.outcome(), "hers at " + where + ": " + out);
            FireResult back = fire(harness, read, host, his);
            assertEquals(FireOutcome.HIT_HULL, back.outcome(), "his back at " + where + ": " + back);
        }
        assertTrue(BubbleFlight.held(CommandDomain.TRACTOR, places.get(guest)), "no tractor across the field");
    }

    /**
     * A gunboat: two generators and a conduit run to a beam at {@code beamX} on her front row, the rest of that row
     * stone, and a Tactical console behind. {@code SOUTH} faces +Z, {@code NORTH} -Z.
     */
    private ShipKey gunboat(ScenarioHarness harness, WorldPoint at, BlockFacing facing, int beamX) {
        ShipKey ship = plate(harness, at);
        BlockCell centre = centres.get(ship);
        int front = facing == BlockFacing.SOUTH ? 3 : -3;
        int step = facing == BlockFacing.SOUTH ? 1 : -1;
        place(harness, ship, centre, new BlockCell(-2, 1, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(2, 1, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
        for (int x = -1; x <= 1; x++) {
            place(harness, ship, centre, new BlockCell(x, 1, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ship, centre, new BlockCell(beamX, 1, step), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(beamX, 1, 2 * step), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(beamX, 1, front), WeaponTypes.BEAM_MOUNT_BLOCK, facing);
        for (int x = -3; x <= 3; x++) {
            if (x != beamX) {
                place(harness, ship, centre, new BlockCell(x, 1, front), STONE, BlockFacing.NORTH);
                place(harness, ship, centre, new BlockCell(x, 2, front), STONE, BlockFacing.NORTH);
            }
        }
        place(harness, ship, centre, new BlockCell(0, 1, -2 * step), ScenarioHulls.TACTICAL_CONSOLE,
                facing == BlockFacing.SOUTH ? BlockFacing.SOUTH : BlockFacing.NORTH);
        return ship;
    }

    /**
     * A press while her weapons are held: queued, then refused by the drain's domain hold before any handler, and
     * the seat told REFUSED for that press. Its drained reason.
     */
    private StationFaultCode refused(ScenarioHarness harness, ShipKey ship, SessionKey seat) {
        TacticalFirePresets.Submit submit = (TacticalFirePresets.Submit) TacticalFirePresets.weaponFire(
                harness.bridgeStatus, ship, 1);
        var station = harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, submit.kind(),
                harness.world.handleOf(ship), station.id(), submit.target(), submit.payload()), harness.tick());
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
        long pressed = sequence;
        harness.runUntil(null, 20, () -> drainedOf(harness, seat, pressed).isPresent());
        CommandAcknowledgement answer = drainedOf(harness, seat, pressed).orElseThrow();
        assertTrue(answer.status() != CommandStatus.APPLIED, answer.toString());
        harness.runUntil(null, 20, () -> latest(harness, seat).filter(r -> r.sequence() == pressed).isPresent());
        FireResult told = latest(harness, seat).orElseThrow();
        assertEquals(pressed, told.sequence(), "the seat is answered for this press: " + told);
        assertEquals(FireOutcome.REFUSED, told.outcome(), told.toString());
        return answer.reason().orElseThrow();
    }

    private static Optional<CommandAcknowledgement> drainedOf(ScenarioHarness harness, SessionKey seat, long seq) {
        return harness.drained.stream()
                .filter(a -> a.session().equals(seat) && a.sequence() == seq && a.reason().isPresent())
                .reduce((first, second) -> second);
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

    private SessionKey seatAtTactical(ScenarioHarness harness, ShipKey ship) {
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(ship, StationRoles.TACTICAL).isEmpty());
        var station = harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(0);
        SessionKey session = new SessionKey(seatKey++, 1);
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
