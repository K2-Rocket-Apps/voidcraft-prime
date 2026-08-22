package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The declared sensor contract. Issue #34 computes none of this; it fixes what the terms mean, so
 * these tests are what stop the eventual scanner and the knowledge model disagreeing about them.
 */
class SensorCapabilityTest {

    private static final SensorCapability DEEP_SUITE =
            new SensorCapability(4096, 120, ScanTier.DEEP, 20, 32, 200);

    private static ObservationInput input(double range, double aspect, boolean occluded) {
        return new ObservationInput(new ShipKey(7L), range, aspect, occluded, 0, 500, 0,
                new TickStamp(1));
    }

    @Test
    @DisplayName("deep analysis is earned by holding a target, not by owning a good sensor")
    void deepDepthCostsTime() {
        assertEquals(ScanTier.BETTER, DEEP_SUITE.attainableTier(0));
        assertEquals(ScanTier.BETTER, DEEP_SUITE.attainableTier(199));
        assertEquals(ScanTier.DEEP, DEEP_SUITE.attainableTier(200));
        assertEquals(ScanTier.DEEP, DEEP_SUITE.attainableTier(100_000));
    }

    @Test
    @DisplayName("a suite that cannot reach deep never returns it, however long the hold")
    void shallowSuitesStayShallow() {
        SensorCapability basic = new SensorCapability(512, 360, ScanTier.BASIC, 20, 8, 200);
        assertEquals(ScanTier.BASIC, basic.attainableTier(0));
        assertEquals(ScanTier.BASIC, basic.attainableTier(100_000));
        SensorCapability better = new SensorCapability(512, 360, ScanTier.BETTER, 20, 8, 200);
        assertEquals(ScanTier.BETTER, better.attainableTier(100_000));
    }

    @Test
    @DisplayName("a suite that can earn nothing is not a sensor")
    void degenerateSuitesRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new SensorCapability(512, 90, ScanTier.NONE, 20, 8, 200));
        assertThrows(IllegalArgumentException.class,
                () -> new SensorCapability(0, 90, ScanTier.BASIC, 20, 8, 200));
        assertThrows(IllegalArgumentException.class,
                () -> new SensorCapability(512, 0, ScanTier.BASIC, 20, 8, 200));
        assertThrows(IllegalArgumentException.class,
                () -> new SensorCapability(512, 361, ScanTier.BASIC, 20, 8, 200));
        assertThrows(IllegalArgumentException.class,
                () -> new SensorCapability(512, 90, ScanTier.BASIC, 0, 8, 200));
        assertThrows(IllegalArgumentException.class,
                () -> new SensorCapability(512, 90, ScanTier.BASIC, 20, 0, 200));
        assertThrows(IllegalArgumentException.class,
                () -> new SensorCapability(512, 90, ScanTier.BASIC, 20, 8, 0));
        assertThrows(IllegalArgumentException.class, () -> DEEP_SUITE.attainableTier(-1));
    }

    @Test
    @DisplayName("the envelope is range, arc, and line of sight, and the arc is a full cone")
    void envelope() {
        assertTrue(input(4096.0, 60.0, false).withinEnvelope(DEEP_SUITE));
        assertTrue(input(0.0, 0.0, false).withinEnvelope(DEEP_SUITE));
        assertFalse(input(4096.1, 0.0, false).withinEnvelope(DEEP_SUITE),
                "range is inclusive at the declared limit and excludes past it");
        assertFalse(input(10.0, 60.1, false).withinEnvelope(DEEP_SUITE),
                "a 120 degree arc admits 60 degrees off boresight, not 120");
        assertFalse(input(10.0, 0.0, true).withinEnvelope(DEEP_SUITE),
                "occlusion excludes a target that is otherwise dead ahead");
    }

    @Test
    @DisplayName("an observation input outside its declared ranges cannot be constructed")
    void inputRangesEnforced() {
        assertThrows(IllegalArgumentException.class, () -> input(-1.0, 0.0, false));
        assertThrows(IllegalArgumentException.class, () -> input(1.0, -0.1, false));
        assertThrows(IllegalArgumentException.class, () -> input(1.0, 180.1, false));
        assertThrows(IllegalArgumentException.class, () -> new ObservationInput(
                new ShipKey(7L), 1.0, 0.0, false, 1001, 0, 0, new TickStamp(1)));
        assertThrows(IllegalArgumentException.class, () -> new ObservationInput(
                new ShipKey(7L), 1.0, 0.0, false, 0, -1, 0, new TickStamp(1)));
        assertThrows(IllegalArgumentException.class, () -> new ObservationInput(
                new ShipKey(7L), 1.0, 0.0, false, 0, 0, -1, new TickStamp(1)));
    }
}
