package dev.voidcraft.adapter.fabric.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code /voidcraftdev space go}: where a player may be put, and which way they face on arrival. */
class SpaceTravelTest {

    /** Minecraft's sine and cosine are a table of 65,536 entries, good to a few parts in a hundred thousand. */
    private static final double LOOKUP_TABLE = 3e-4;

    private static final int MIN_Y = -384;
    private static final int MAX_Y_EXCLUSIVE = 640;

    /** The default world border: 59,999,968 across, so 29,999,984 either way. */
    private static final SpaceTravel.BorderTest DEFAULT_BORDER =
            (x, z) -> Math.abs(x) <= 29_999_984.0 && Math.abs(z) <= 29_999_984.0;

    private static Optional<String> refusal(Vec3 target) {
        return SpaceTravel.refusal(target, MIN_Y, MAX_Y_EXCLUSIVE, DEFAULT_BORDER);
    }

    @Test
    @DisplayName("the default arrival is inside the dimension, inside the world, and faces the waystation")
    void defaultArrival() {
        assertEquals(Optional.empty(), refusal(SpaceTravel.DEFAULT_ARRIVAL));
        float yaw = SpaceTravel.yawToward(SpaceTravel.DEFAULT_ARRIVAL, SpaceTravel.DEFAULT_FOCUS);
        // The station is 700 m east and 2,850 m north of the arrival: Minecraft's yaw turns from south toward west, so
        // north-by-east is just under -180 and not just over 180.
        assertEquals(-166.2, yaw, 0.1);
        assertEquals(-0.2, SpaceTravel.pitchToward(SpaceTravel.DEFAULT_ARRIVAL, SpaceTravel.DEFAULT_FOCUS), 0.1);
    }

    @Test
    @DisplayName("yaw and pitch are Minecraft's: 0 faces south, 90 west, -90 east, 180 north, and up is negative")
    void facings() {
        Vec3 at = Vec3.ZERO;
        assertEquals(0.0, SpaceTravel.yawToward(at, new Vec3(0, 0, 10)), 1e-4);
        assertEquals(90.0, SpaceTravel.yawToward(at, new Vec3(-10, 0, 0)), 1e-4);
        assertEquals(-90.0, SpaceTravel.yawToward(at, new Vec3(10, 0, 0)), 1e-4);
        assertEquals(180.0, Math.abs(SpaceTravel.yawToward(at, new Vec3(0, 0, -10))), 1e-4);
        assertEquals(-45.0, SpaceTravel.pitchToward(at, new Vec3(10, 10, 0)), 1e-4);
        assertEquals(90.0, SpaceTravel.pitchToward(at, new Vec3(0, -10, 0)), 1e-4);
    }

    @Test
    @DisplayName("Minecraft's own conversion from a yaw and a pitch to the direction a player looks agrees: the "
            + "default arrival looks at the waystation, whatever the helper's convention")
    void agreesWithMinecraft() {
        Vec3[] places = {new Vec3(10, 3, -7), new Vec3(-250, -40, 900), new Vec3(0, 0, 5), new Vec3(-4, 12, 0),
                new Vec3(700, 12, -2850)};
        for (Vec3 to : places) {
            Vec3 from = Vec3.ZERO;
            float yaw = SpaceTravel.yawToward(from, to);
            float pitch = SpaceTravel.pitchToward(from, to);
            Vec3 looked = Vec3.directionFromRotation(pitch, yaw);
            Vec3 wanted = to.normalize();
            assertEquals(wanted.x, looked.x, LOOKUP_TABLE, "x towards " + to);
            assertEquals(wanted.y, looked.y, LOOKUP_TABLE, "y towards " + to);
            assertEquals(wanted.z, looked.z, LOOKUP_TABLE, "z towards " + to);
        }
        Vec3 arrival = SpaceTravel.DEFAULT_ARRIVAL;
        Vec3 looked = Vec3.directionFromRotation(SpaceTravel.pitchToward(arrival, SpaceTravel.DEFAULT_FOCUS),
                SpaceTravel.yawToward(arrival, SpaceTravel.DEFAULT_FOCUS));
        Vec3 wanted = SpaceTravel.DEFAULT_FOCUS.subtract(arrival).normalize();
        assertTrue(looked.distanceTo(wanted) < LOOKUP_TABLE,
                "the arrival looks at the waystation: " + looked + " vs " + wanted);
    }

    @Test
    @DisplayName("a position is refused outside the world border, outside the dimension's heights, or not finite")
    void refusals() {
        assertTrue(refusal(new Vec3(30_000_000, 128, 0)).isPresent());
        assertTrue(refusal(new Vec3(0, 128, -30_000_000)).isPresent());
        assertTrue(refusal(new Vec3(0, MIN_Y - 0.5, 0)).isPresent());
        assertTrue(refusal(new Vec3(0, MAX_Y_EXCLUSIVE, 0)).isPresent());
        assertTrue(refusal(new Vec3(Double.NaN, 128, 0)).isPresent());
        assertTrue(refusal(new Vec3(0, 128, Double.POSITIVE_INFINITY)).isPresent());
    }

    @Test
    @DisplayName("the edges are exact: the border itself and the lowest and highest heights are allowed")
    void edges() {
        assertEquals(Optional.empty(), refusal(new Vec3(29_999_984, MIN_Y, -29_999_984)));
        assertEquals(Optional.empty(), refusal(new Vec3(2_000_000.5, MAX_Y_EXCLUSIVE - 0.01, 0)));
        assertTrue(refusal(new Vec3(29_999_984.5, 0, 0)).isPresent());
    }

    @Test
    @DisplayName("a shrunken world border is the operator's: the same position is refused inside a smaller one")
    void aSmallerBorder() {
        SpaceTravel.BorderTest small = (x, z) -> Math.abs(x) <= 1_000.0 && Math.abs(z) <= 1_000.0;
        assertTrue(SpaceTravel.refusal(SpaceTravel.DEFAULT_ARRIVAL, MIN_Y, MAX_Y_EXCLUSIVE, small).isPresent());
        assertEquals(Optional.empty(),
                SpaceTravel.refusal(new Vec3(999, 128, -999), MIN_Y, MAX_Y_EXCLUSIVE, small));
    }
}
