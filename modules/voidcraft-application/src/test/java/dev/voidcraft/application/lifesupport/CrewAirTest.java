package dev.voidcraft.application.lifesupport;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    @DisplayName("a pressurised cabin is breathable even in voidcraft:space")
    void pressurisedCabin() {
        cabinAt(101_325.0, 0.2095);
        assertTrue(air.breathable(Optional.of(handle()), eyeIn(CABIN_CELL), true));
    }

    @Test
    @DisplayName("a vented cabin is not breathable, in space or out of it")
    void ventedCabin() {
        cabinAt(2_000.0, 0.2095);
        assertFalse(air.breathable(Optional.of(handle()), eyeIn(CABIN_CELL), true));
        assertFalse(air.breathable(Optional.of(handle()), eyeIn(CABIN_CELL), false),
                "a breached room kills in the overworld too");
    }

    @Test
    @DisplayName("on deck outside every compartment, you breathe the dimension's air")
    void openDeck() {
        BlockCell deck = new BlockCell(12, 11, 12);
        assertFalse(air.breathable(Optional.of(handle()), eyeIn(deck), true), "space has none");
        assertTrue(air.breathable(Optional.of(handle()), eyeIn(deck), false), "the overworld's sky does");
    }

    @Test
    @DisplayName("not aboard anything: the dimension's air")
    void notAboard() {
        assertFalse(air.breathable(Optional.empty(), new WorldPoint(0, 64, 0), true));
        assertTrue(air.breathable(Optional.empty(), new WorldPoint(0, 64, 0), false));
    }

    @Test
    @DisplayName("aboard a hull whose rooms are not yet published, the benefit of the doubt is air")
    void unpublishedTopology() {
        // A ship that has just assembled or loaded has no published rooms for a few ticks. Killing
        // everyone aboard for that window would be the server's bookkeeping, not their air.
        topologyPublished = false;
        assertTrue(air.breathable(Optional.of(handle()), eyeIn(CABIN_CELL), true));
    }

    @Test
    @DisplayName("a compartment with no status yet is also given the benefit of the doubt")
    void compartmentWithoutStatus() {
        assertTrue(air.breathable(Optional.of(handle()), eyeIn(CABIN_CELL), true));
    }
}
