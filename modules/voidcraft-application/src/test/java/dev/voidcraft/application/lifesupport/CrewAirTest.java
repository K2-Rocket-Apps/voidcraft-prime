package dev.voidcraft.application.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0107 D2: which air a player breathes. Aboard a ship it is the compartment their head is in;
 * outside every compartment it is the dimension's own air, which in voidcraft:space is none.
 */
class CrewAirTest {

    private static final CompartmentId CABIN = new CompartmentId(7);
    private static final BlockCell CABIN_CELL = new BlockCell(4, 11, 4);

    private FakeShipWorld world;
    private ShipKey ship;
    private final Map<CompartmentId, CompartmentAtmosphereStatus> statuses = new HashMap<>();
    private boolean topologyPublished = true;
    private CrewAir air;

    @BeforeEach
    void buildShip() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> deck = new LinkedHashMap<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                deck.put(new BlockCell(x, 10, z), FakeShipWorld.STONE);
            }
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(8, 10, 8),
                        new WorldPoint(6_000_000, 120, 6_000_000),
                        Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(33)), 1.0),
                new MassProperties(256_000.0, new ModelPoint(8, 10, 8)), deck);
        CompartmentLookup lookup = cell -> cell.equals(CABIN_CELL) ? Optional.of(CABIN) : Optional.empty();
        air = new CrewAir(world.state(), new CrewAir.Rooms() {
            @Override
            public Optional<CompartmentLookup> lookup(ShipKey owner) {
                return topologyPublished && owner.equals(ship) ? Optional.of(lookup) : Optional.empty();
            }

            @Override
            public Optional<CompartmentAtmosphereStatus> status(ShipKey owner, CompartmentId compartment) {
                return Optional.ofNullable(statuses.get(compartment));
            }
        });
    }

    private ShipHandle handle() {
        return world.handleOf(ship);
    }

    private WorldPoint eyeIn(BlockCell cell) {
        return world.frameOf(ship).toWorld(new ModelPoint(cell.x() + 0.5, cell.y() + 0.6, cell.z() + 0.5));
    }

    private void cabinAt(double pressure, double oxygen) {
        statuses.put(CABIN, new CompartmentAtmosphereStatus(CABIN, 12, pressure, oxygen, false, 1, 10, 10));
    }

    private static List<WorldPoint> only(WorldPoint point) {
        return List.of(point);
    }

    @Test
    @DisplayName("a pressurised cabin is breathable in voidcraft:space")
    void pressurisedCabin() {
        cabinAt(101_325.0, 0.2095);
        assertEquals(CrewAir.Air.BREATHABLE, air.air(Optional.of(handle()), only(eyeIn(CABIN_CELL)), true));
    }

    @Test
    @DisplayName("a vented cabin in space is vacuum")
    void ventedCabin() {
        cabinAt(2_000.0, 0.2095);
        assertEquals(CrewAir.Air.VACUUM, air.air(Optional.of(handle()), only(eyeIn(CABIN_CELL)), true));
    }

    @Test
    @DisplayName("outside voidcraft:space every player breathes, vented room or not (owner's ruling)")
    void outsideSpaceAlwaysBreathes() {
        // The gas model treats a hull's exterior as vacuum in every dimension, so a room sealed on
        // a ship parked in the overworld starts empty. A review found that would suffocate a
        // builder; the owner ruled vacuum kills only in space.
        cabinAt(0.0, 0.0);
        assertEquals(CrewAir.Air.BREATHABLE, air.air(Optional.of(handle()), only(eyeIn(CABIN_CELL)), false));
        assertEquals(CrewAir.Air.BREATHABLE, air.air(Optional.empty(), only(new WorldPoint(0, 64, 0)), false));
    }

    @Test
    @DisplayName("on deck outside every compartment in space, there is no air")
    void openDeck() {
        assertEquals(CrewAir.Air.VACUUM,
                air.air(Optional.of(handle()), only(eyeIn(new BlockCell(12, 11, 12))), true));
    }

    @Test
    @DisplayName("not aboard anything in space: vacuum")
    void notAboard() {
        assertEquals(CrewAir.Air.VACUUM, air.air(Optional.empty(), only(new WorldPoint(0, 64, 0)), true));
    }

    @Test
    @DisplayName("standing in a door between rooms, any cell the body is in that holds air is breathed")
    void doorSeamIsBreathable() {
        // A review found an eye in a pressure door's cell — a connector, in no room — read as
        // vacuum, so walking between two pressurised rooms cost four hearts a door.
        cabinAt(101_325.0, 0.2095);
        WorldPoint inTheDoor = eyeIn(new BlockCell(5, 11, 4));
        assertEquals(CrewAir.Air.VACUUM, air.air(Optional.of(handle()), only(inTheDoor), true),
                "the door cell alone is in no room");
        assertEquals(CrewAir.Air.BREATHABLE,
                air.air(Optional.of(handle()), List.of(inTheDoor, eyeIn(CABIN_CELL)), true),
                "but the body overlaps the cabin");
    }

    @Test
    @DisplayName("a breathable reading names the compartment breathed from, so it can be charged for the oxygen")
    void readingNamesTheRoom() {
        cabinAt(101_325.0, 0.2095);
        CrewAir.Reading reading = air.breathe(Optional.of(handle()), only(eyeIn(CABIN_CELL)), true);
        assertEquals(Optional.of(CABIN), reading.room());
        assertEquals(Optional.of(ship), reading.ship());
        assertEquals(Optional.empty(), air.breathe(Optional.empty(), only(new WorldPoint(0, 64, 0)), false).room(),
                "open air is nobody's compartment");
    }

    @Test
    @DisplayName("aboard a hull whose rooms are not yet known, the answer is unknown, not vacuum")
    void unpublishedTopology() {
        topologyPublished = false;
        assertEquals(CrewAir.Air.UNKNOWN, air.air(Optional.of(handle()), only(eyeIn(CABIN_CELL)), true));
    }

    @Test
    @DisplayName("a room with no gas status yet is unknown, and a breathable cell elsewhere still wins")
    void compartmentWithoutStatus() {
        assertEquals(CrewAir.Air.UNKNOWN, air.air(Optional.of(handle()), only(eyeIn(CABIN_CELL)), true));
    }
}
