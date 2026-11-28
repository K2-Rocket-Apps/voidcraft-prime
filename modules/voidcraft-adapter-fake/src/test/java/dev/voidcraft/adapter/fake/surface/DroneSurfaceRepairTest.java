package dev.voidcraft.adapter.fake.surface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.drone.DroneActorRoster;
import dev.voidcraft.domain.drone.DroneBayDoorPort;
import dev.voidcraft.domain.drone.DroneFleetBattleLock;
import dev.voidcraft.domain.drone.DroneNavigator;
import dev.voidcraft.domain.drone.DroneRepairBoard;
import dev.voidcraft.domain.drone.DroneRepairInventory;
import dev.voidcraft.domain.drone.DroneTaskTiers;
import dev.voidcraft.domain.drone.DroneThreatPort;
import dev.voidcraft.domain.drone.HullSurfaceAirspace;
import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.domain.drone.RepairDroneTuning;
import dev.voidcraft.domain.drone.ShipCargoPort;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.surface.HullSurfaceIndex;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Exercises the production hull airspace and repair chains on a moving fake-adapter ship at normal shipyard scale. */
class DroneSurfaceRepairTest {
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plating");
    private static final RepairInventoryPort NO_PLAYER = new RepairInventoryPort() {
        @Override
        public Optional<RepairReservation> reserve(RepairActionKey key, RepairToolId tool, RepairMaterial material) {
            throw new AssertionError("drone asked for player inventory");
        }

        @Override
        public void consume(RepairReservation reservation) {
            throw new AssertionError("drone consumed player inventory");
        }

        @Override
        public void refund(RepairReservation reservation) {
            throw new AssertionError("drone refunded to player inventory");
        }
    };

    @ParameterizedTest
    @MethodSource("approaches")
    void coldExteriorIndexToContactCommitAndRedock(ComponentGrade grade, boolean side) {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        BlockCell hole = new BlockCell(-28_000_007, 82, 28_000_006);
        Map<BlockCell, BlockTypeId> deck = new HashMap<>();
        for (int x = -12; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                deck.put(side ? hole.offset(x, z, 0) : hole.offset(x, 0, z), PLATE);
            }
        }
        var at = hole.centreInModel();
        var ship = world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, at, new WorldPoint(18, 196, -19),
                Rotation.IDENTITY, 1.0), new MassProperties(25_000, at), deck);
        var handle = world.directory().resolve(ship).orElseThrow();
        var index = new HullSurfaceIndex(world.directory(), world.blocks());
        world.blocks().addStructureListener(index);
        var board = new RepairSystem[1];
        var drones = new RepairDroneSystem(RepairDroneTuning.defaults(), DroneRepairBoard.late(() -> board[0]),
                new DroneTaskTiers(key -> Optional.empty()), new DroneNavigator(new HullSurfaceAirspace(index)),
                (key, bay, watts, tick) -> true, ShipCargoPort.NONE, DroneThreatPort.NONE, DroneBayDoorPort.APERTURE,
                new DroneFleetBattleLock(new MatchSideRegistry()));
        board[0] = new RepairSystem(RepairTuning.defaults(), world.blocks(), new ComponentRegistry(
                new ComponentTypeCatalog()), new DroneActorRoster(drones).accessBefore((action, task) ->
                Optional.empty(), (action, task) -> { throw new AssertionError("wrong actor"); }),
                new DroneRepairInventory(drones).inventoryBefore(NO_PLAYER), Optional.empty(), Optional.empty(),
                Optional.empty(), new AtomicLong(2)::getAndIncrement);
        var bay = new DroneBaySite(new DroneBayId(1), grade, side ? hole.offset(-8, 0, 2) : hole.offset(-8, 2, 0),
                side ? hole.offset(-8, 0, 4) : hole.offset(-8, 4, 0), Optional.empty());
        drones.fit(handle, List.of(bay), 24);
        var drone = drones.commission(ship, bay.id(), grade, "TEST", true);
        drones.stock(ship, PLATE, 3);
        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(hole));
        board[0].reportDestroyedBlocks(handle, Map.of(hole, PLATE), "hull:hit", world.tick());
        assertTrue(drones.command(ship, new DroneCommand.Launch(drone)).isEmpty(), "cold manual order queued");
        double range = side ? switch (grade) {
            case LIGHT -> 1.09;
            case STANDARD -> 2;
            case CAPITAL -> 2.16;
            case SUPERCAPITAL, STRATEGIC -> throw new AssertionError("drones stay three-class (ADR-0174 D4)");
        } : grade == ComponentGrade.LIGHT ? 1 : 2;
        boolean sawContact = false;
        boolean sawVerified = false;
        for (int t = 1; t <= 650; t++) {
            world.advanceTick();
            world.reposition(ship, new WorldPoint(18 + t * .2, 196, -19 - t * .3),
                    Rotation.ofAxisAngle(.2, 1, .1, t * .014));
            index.tick(world.tick());
            drones.tick(world.tick());
            board[0].advance(world.tick());
            board[0].commit(world.tick());
            var view = drones.drone(drone).orElseThrow();
            if (view.state() == DroneState.REPAIRING) {
                assertEquals(at.x(), view.pose().x(), 1e-6);
                assertEquals(at.y() + (side ? 0 : range), view.pose().y(), 1e-6);
                assertEquals(at.z() + (side ? range : 0), view.pose().z(), 1e-6);
                if (!world.placedBlocks(ship).containsKey(hole)) {
                    assertEquals(PLATE, drones.reservedPart(drone).orElseThrow());
                    BlockCell backing = drones.workSupport(drone).orElseThrow();
                    assertEquals(side ? hole.z() : hole.y(), side ? backing.z() : backing.y(),
                            "tool is at the surviving rim of the hole");
                    assertEquals(PLATE, world.placedBlocks(ship).get(backing));
                }
                var frame = world.frameOf(ship);
                assertEquals(range, frame.toWorld(view.pose()).minus(frame.toWorld(at)).length(), 1e-6);
                sawContact = true;
            }
            if (view.state() == DroneState.VERIFYING) {
                assertEquals(PLATE, world.placedBlocks(ship).get(hole));
                assertTrue(drones.reservedPart(drone).isEmpty());
                sawVerified = true;
            }
            if (sawVerified && view.state() == DroneState.DOCKED_IDLE) {
                break;
            }
        }
        assertTrue(sawContact);
        assertTrue(sawVerified);
        assertEquals(DroneState.DOCKED_IDLE, drones.drone(drone).orElseThrow().state());
        assertEquals(1, drones.repairsCompleted());
        assertEquals(2, drones.lockerCount(ship, PLATE));
        assertTrue(board[0].tasks(handle).isEmpty());
    }

    private static Stream<Arguments> approaches() {
        return ComponentGrade.throughCapital().stream().flatMap(grade ->
                Stream.of(Arguments.of(grade, false), Arguments.of(grade, true)));
    }
}
