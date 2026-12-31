package dev.voidcraft.model.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import org.junit.jupiter.api.Test;

class HullCoordinatesTest {

    private static final RegionId HOME = RegionId.local(new DimensionKey("minecraft", "overworld"));

    @Test
    void aFileStemKeepsBothWordsAndSortsInUnsignedIdOrder() {
        String name = "8000000000000000ffffffffffffffff";
        ShipId high = new ShipId(Long.MIN_VALUE, -1L);
        assertEquals(name, high.toString());
        assertEquals(high, ShipId.parse(name));
        assertTrue(high.compareTo(new ShipId(Long.MAX_VALUE, -1L)) > 0);
        assertTrue(high.compareTo(new ShipId(Long.MIN_VALUE, 0)) > 0);
        for (String invalid : List.of("1", name + "0", name.substring(1), name.substring(1) + "/", "../" + name)) {
            assertThrows(IllegalArgumentException.class, () -> ShipId.parse(invalid));
        }
    }

    @Test
    void oneSharedBandHasExclusiveOuterFacesAndNoIntegerWrap() {
        int lo = ShipBand.ORIGIN_XZ - ShipBand.HALF;
        int hi = ShipBand.ORIGIN_XZ + ShipBand.HALF;
        assertTrue(ShipBand.contains(lo, 1024, lo));
        assertTrue(ShipBand.contains(hi - 1, 1535, hi - 1));
        assertFalse(ShipBand.contains(lo, 1023, lo));
        assertFalse(ShipBand.contains(lo, 1536, lo));
        for (int out : new int[] {lo - 1, hi, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertFalse(ShipBand.contains(out, 1280, lo));
            assertFalse(ShipBand.contains(lo, 1280, out));
        }
    }

    @Test
    void aTurnAboutTheFixedPivotKeepsSubBlockPrecisionAtTheWorldLimit() {
        double half = Math.sqrt(0.5);
        HullPose pose = new HullPose(HOME, 29999900, 42, -29999900, 0, half, 0, half, 1, 2, 3, 0, 0.1, 0);
        assertEquals(new WorldPoint(29999900, 42, -29999900), pose.toWorld(ShipBand.PIVOT));
        ModelPoint feet = ShipBand.PIVOT.plus(new ModelVector(17.25, -21.5, 2047.125));
        WorldPoint mapped = pose.toWorld(feet);
        assertEquals(0, mapped.distanceTo(new WorldPoint(30001947.125, 20.5, -29999917.25)), 1e-8);
        assertEquals(0, pose.toShip(mapped).minus(feet).length(), 1e-8);
        assertNotEquals(HOME, RegionId.local(new DimensionKey("voidcraft", "space")));
    }

    @Test
    void corruptPosesAreRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () ->
                new HullPose(HOME, 1, 2, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new HullPose(HOME, 1, 2, 3, 0, 0, 0, 1, 0, Double.NaN, 0, 0, 0, 0));
    }
}
