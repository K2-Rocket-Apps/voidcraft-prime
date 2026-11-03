package dev.voidcraft.application.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0148 D9: the server decides who boards from seats and compartments, never from a bounding box, and changes its
 * mind only once the new answer has held. Once aboard, a player whose room opens around them stays aboard while still
 * inside her block extent.
 */
class ShipOccupancyTest {

    private static final UUID CREW = UUID.fromString("00000000-0000-0000-0000-00000000c0de");
    private static final CompartmentId CABIN = new CompartmentId(3);
    private static final CompartmentId LOCK = new CompartmentId(4);

    private FakeShipWorld world;
    private ShipKey ship;
    private boolean classified = true;
    private boolean vented;
    private ShipOccupancy occupancy;
    private long tick;

    /**
     * A 16 x 6 x 16 hull, turned 33 degrees: a cabin of air at y 11 to 12 in x, z 2 to 9, an airlock at x 10 to 11,
     * a pressure door between them at x 10 in no compartment, a deck at y 10 and a roof at y 13.
     */
    @BeforeEach
    void buildShip() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                blocks.put(new BlockCell(x, 10, z), FakeShipWorld.STONE);
                blocks.put(new BlockCell(x, 13, z), FakeShipWorld.STONE);
            }
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(8, 10, 8),
                        new WorldPoint(1_000, 120, -2_000), Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(33)), 1.0),
                new MassProperties(256_000.0, new ModelPoint(8, 10, 8)), blocks);
        CompartmentLookup lookup = cell -> {
            if (vented) {
                // A hull block broken by hand opens the cabin and the lock to the outside: exterior air, no room.
                return Optional.empty();
            }
            if (cell.y() < 11 || cell.y() > 12 || cell.z() < 2 || cell.z() > 9) {
                return Optional.empty();
            }
            if (cell.x() >= 2 && cell.x() <= 8) {
                return Optional.of(CABIN);
            }
            if (cell.x() == 11 || cell.x() == 12) {
                return Optional.of(LOCK);
            }
            return Optional.empty();
        };
        occupancy = new ShipOccupancy(world.state(), owner -> classified && owner.equals(ship)
                ? Optional.of(lookup) : Optional.empty(), owner -> {
                    var extent = world.blocks().extentOf(owner);
                    return extent.isAvailable() ? Optional.of(extent.orElseThrow()) : Optional.empty();
                });
    }

    private ShipHandle handle() {
        return world.handleOf(ship);
    }

    /** A standing player's eye and box corners, with their feet at a ship-local point. */
    private List<WorldPoint> bodyAt(double x, double y, double z) {
        ShipFrame frame = world.frameOf(ship);
        return List.of(
                frame.toWorld(new ModelPoint(x, y + 1.6, z)),
                frame.toWorld(new ModelPoint(x - 0.25, y + 1.6, z - 0.25)),
                frame.toWorld(new ModelPoint(x + 0.25, y + 1.6, z + 0.25)),
                frame.toWorld(new ModelPoint(x - 0.25, y + 0.4, z - 0.25)),
                frame.toWorld(new ModelPoint(x + 0.25, y + 0.4, z + 0.25)));
    }

    private ShipOccupancy.Sample standing(double x, double y, double z) {
        return new ShipOccupancy.Sample(CREW, Optional.empty(), Optional.of(handle()), bodyAt(x, y, z));
    }

    private void steps(int count, ShipOccupancy.Sample sample) {
        for (int i = 0; i < count; i++) {
            occupancy.step(List.of(sample), ++tick);
        }
    }

    @Test
    @DisplayName("a body in her cabin, airlock or pressure door is aboard; on her roof or her open deck it is not")
    void roomsDecideAndTheBoxDoesNot() {
        assertEquals(ShipOccupancy.Why.ROOM, occupancy.judge(standing(5.5, 11.0, 5.5)).why(), "in the cabin");
        assertEquals(Optional.of(LOCK), occupancy.judge(standing(11.5, 11.0, 5.5)).room(), "in the airlock");
        // The door cell itself is in no compartment; the body's corners reach the rooms either side.
        ShipOccupancy.Answer door = occupancy.judge(standing(10.5, 11.0, 5.5));
        assertEquals(Optional.of(ship), door.aboard(), "standing in the pressure door between them");
        assertEquals(Optional.empty(), occupancy.judge(standing(5.5, 14.0, 5.5)).aboard(), "on her roof");
        assertEquals(Optional.empty(), occupancy.judge(standing(5.5, 11.0, 11.5)).aboard(),
                "pressed against her side, with her wall at z 10 between them and her cabin");
        assertEquals(Optional.empty(), occupancy.judge(standing(14.5, 11.0, 14.5)).aboard(),
                "inside her bounding box, in open air on her deck outside every room");
        assertEquals(Optional.empty(), occupancy.judge(new ShipOccupancy.Sample(CREW, Optional.empty(),
                Optional.empty(), bodyAt(5.5, 11.0, 5.5))).aboard(), "nothing carries them");
    }

    @Test
    @DisplayName("a seat is certain, even before her rooms are classified; an unclassified room counts for nobody")
    void seatsCountWhileRoomsAreUnknown() {
        classified = false;
        assertEquals(Optional.empty(), occupancy.judge(standing(5.5, 11.0, 5.5)).aboard());
        ShipOccupancy.Sample seated = new ShipOccupancy.Sample(CREW, Optional.of(handle()), Optional.of(handle()),
                bodyAt(5.5, 11.0, 5.5));
        assertEquals(ShipOccupancy.Why.SEATED, occupancy.judge(seated).why());
        steps(1, seated);
        assertEquals(Optional.of(ship), occupancy.aboard(CREW), "a seat is taken at once");
    }

    @Test
    @DisplayName("boarding takes four ticks and leaving ten; a hatch crossed back and forth does not flicker")
    void hysteresis() {
        ShipOccupancy.Sample inside = standing(5.5, 11.0, 5.5);
        ShipOccupancy.Sample outside = standing(5.5, 14.0, 5.5);
        steps(ShipOccupancy.ENTER_TICKS - 1, inside);
        assertEquals(Optional.empty(), occupancy.aboard(CREW));
        steps(1, inside);
        assertEquals(Optional.of(ship), occupancy.aboard(CREW));
        assertEquals(Set.of(CREW), occupancy.drainChanged());

        steps(ShipOccupancy.EXIT_TICKS - 1, outside);
        steps(1, inside);
        steps(ShipOccupancy.EXIT_TICKS - 1, outside);
        assertEquals(Optional.of(ship), occupancy.aboard(CREW), "never ten ticks out in a row");
        assertTrue(occupancy.drainChanged().isEmpty());
        steps(1, outside);
        assertEquals(Optional.empty(), occupancy.aboard(CREW));
        assertEquals(Set.of(CREW), occupancy.drainChanged());
    }

    @Test
    @DisplayName("the answer follows her as she moves and turns")
    void followsAMovingTurningShip() {
        ShipOccupancy.Sample inside = standing(5.5, 11.0, 5.5);
        steps(ShipOccupancy.ENTER_TICKS, inside);
        world.reposition(ship, new WorldPoint(1_050, 130, -1_980), Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(140)));
        assertEquals(Optional.of(ship), occupancy.judge(standing(5.5, 11.0, 5.5)).aboard(),
                "her cabin, wherever she is now");
        List<WorldPoint> left = bodyAt(5.5, 11.0, 5.5);
        world.reposition(ship, new WorldPoint(1_080, 130, -1_980), Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(140)));
        assertEquals(Optional.empty(), occupancy.judge(new ShipOccupancy.Sample(CREW, Optional.empty(),
                Optional.of(handle()), left)).aboard(), "a player left where her cabin was is no longer in it");
    }

    @Test
    @DisplayName("the outline stays for ten minutes after she was aboard, then lapses; a retired ship is forgotten")
    void outline() {
        UUID stranger = UUID.fromString("00000000-0000-0000-0000-0000000000ff");
        steps(ShipOccupancy.ENTER_TICKS, standing(5.5, 11.0, 5.5));
        long left = tick;
        steps(ShipOccupancy.EXIT_TICKS, standing(5.5, 14.0, 5.5));
        assertEquals(Set.of(ship), occupancy.outlineAuthorised(CREW, tick));
        assertEquals(Set.of(), occupancy.outlineAuthorised(CREW, left + ShipOccupancy.OUTLINE_WINDOW_TICKS + 20));
        assertEquals(Set.of(), occupancy.outlineAuthorised(stranger, tick), "never aboard, never authorised");
        occupancy.forgetShip(ship);
        assertEquals(Set.of(), occupancy.outlineAuthorised(CREW, tick));
        occupancy.retain(Set.of());
        assertEquals(ShipOccupancy.Answer.NOWHERE, occupancy.answer(CREW));
    }

    @Test
    @DisplayName("a block broken from inside opens her cabin: her crew stay aboard, and still leave over her roof")
    void aBreachedRoomKeepsItsCrewAboard() {
        ShipOccupancy.Sample inside = standing(5.5, 11.0, 5.5);
        steps(ShipOccupancy.ENTER_TICKS, inside);
        occupancy.drainChanged();
        vented = true;
        assertEquals(Optional.empty(), occupancy.judge(inside).aboard(), "no room holds them now");
        steps(ShipOccupancy.EXIT_TICKS * 3, inside);
        assertEquals(Optional.of(ship), occupancy.aboard(CREW), "still aboard the ship they are standing in");
        assertEquals(ShipOccupancy.Why.KEPT, occupancy.answer(CREW).why());
        assertTrue(occupancy.drainChanged().isEmpty(), "nothing told: she never vanished around them");
        classified = false;
        steps(ShipOccupancy.EXIT_TICKS * 3, inside);
        assertEquals(Optional.of(ship), occupancy.aboard(CREW), "while her rooms are re-read, too");
        steps(ShipOccupancy.EXIT_TICKS, standing(5.5, 14.0, 5.5));
        assertEquals(Optional.empty(), occupancy.aboard(CREW), "out over her roof, outside her extent");
        steps(ShipOccupancy.EXIT_TICKS * 3, inside);
        assertEquals(Optional.empty(), occupancy.aboard(CREW), "boarding again still needs a room");
    }

    @Test
    @DisplayName("staying aboard is only for her own crew: nothing carrying them, or another ship, lets them go")
    void keptOnlyByTheShipThatCarriesThem() {
        steps(ShipOccupancy.ENTER_TICKS, standing(5.5, 11.0, 5.5));
        vented = true;
        steps(ShipOccupancy.EXIT_TICKS, new ShipOccupancy.Sample(CREW, Optional.empty(), Optional.empty(),
                bodyAt(5.5, 11.0, 5.5)));
        assertEquals(Optional.empty(), occupancy.aboard(CREW), "nothing carries them");
        UUID stranger = UUID.fromString("00000000-0000-0000-0000-0000000000ff");
        ShipOccupancy.Sample onDeck = new ShipOccupancy.Sample(stranger, Optional.empty(), Optional.of(handle()),
                bodyAt(14.5, 11.0, 14.5));
        steps(ShipOccupancy.EXIT_TICKS, onDeck);
        assertEquals(Optional.empty(), occupancy.aboard(stranger), "inside her extent but never aboard");
    }
}
