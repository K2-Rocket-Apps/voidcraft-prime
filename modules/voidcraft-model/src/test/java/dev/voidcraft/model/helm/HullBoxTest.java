package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

/** ADR-0095: a hull's box, and how far its skin lies from its centre in a given direction. */
class HullBoxTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    /** The USS Cosco's box, near enough: 266 wide, 156 tall, 523 long. */
    private static final ModelVector COSCO = new ModelVector(133.0, 78.0, 262.0);

    private static ShipFrame frame(Rotation rotation) {
        return new ShipFrame(OVERWORLD, new ModelPoint(0, 0, 0), new WorldPoint(1000, 64, -500), rotation, 1.0);
    }

    @Test
    void itsSkinLiesAtTheHalfExtentAlongEachAxis() {
        HullBox box = HullBox.of(frame(Rotation.IDENTITY), new ModelPoint(0, 0, 0), COSCO);
        assertEquals(new WorldPoint(1000, 64, -500), box.centre());
        assertEquals(133.0, box.reach(new WorldVector(1, 0, 0)), 1e-9);
        assertEquals(133.0, box.reach(new WorldVector(-5, 0, 0)), 1e-9, "the direction's length does not matter");
        assertEquals(78.0, box.reach(new WorldVector(0, -1, 0)), 1e-9);
        assertEquals(262.0, box.reach(new WorldVector(0, 0, 1)), 1e-9);
        assertEquals(0.0, box.reach(WorldVector.ZERO), 1e-9);
    }

    @Test
    void offAnAxisItIsWhereTheLineLeavesTheBoxNotTheFarthestCorner() {
        HullBox box = HullBox.of(frame(Rotation.IDENTITY), new ModelPoint(0, 0, 0), COSCO);
        // Forty-five degrees across her: the line leaves through her side, 133 / cos 45.
        assertEquals(133.0 * Math.sqrt(2.0), box.reach(new WorldVector(1, 0, 1)), 1e-9);
    }

    @Test
    void itTurnsWithTheShip() {
        // Turned a quarter about the vertical, her length lies across the world's X.
        Rotation quarter = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2.0);
        HullBox box = HullBox.of(frame(quarter), new ModelPoint(0, 0, 0), COSCO);
        assertEquals(262.0, box.reach(new WorldVector(1, 0, 0)), 1e-6);
        assertEquals(133.0, box.reach(new WorldVector(0, 0, 1)), 1e-6);
    }

    @Test
    void anOffCentreBoxIsPlacedByTheFrameAndMovesWithABelief() {
        HullBox box = HullBox.of(frame(Rotation.IDENTITY), new ModelPoint(0, 20, -40), COSCO);
        assertEquals(new WorldPoint(1000, 84, -540), box.centre());
        assertEquals(new WorldPoint(1003, 84, -540), box.movedBy(new WorldVector(3, 0, 0)).centre());
        assertThrows(IllegalArgumentException.class,
                () -> new HullBox(box.centre(), new ModelVector(0, 1, 1), box.axes()));
    }
}
