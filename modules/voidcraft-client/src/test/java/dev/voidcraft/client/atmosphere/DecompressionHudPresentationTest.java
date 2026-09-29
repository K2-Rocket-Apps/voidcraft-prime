package dev.voidcraft.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionHudPresentationTest {

    @Test
    @DisplayName("the closer of two breaches is the one reported nearest")
    void nearestPicksTheClosestBreach() {
        DecompressionHudPresentation.Breach far =
                new DecompressionHudPresentation.Breach(0, 100.0, 0.0, 0.0, 0.5, true);
        DecompressionHudPresentation.Breach near =
                new DecompressionHudPresentation.Breach(1, 3.0, 0.0, 0.0, 0.2, true);

        Optional<DecompressionHudPresentation.NearestBreach> result =
                DecompressionHudPresentation.nearest(List.of(far, near), 0.0, 0.0, 0.0);

        assertTrue(result.isPresent());
        assertEquals(1, result.get().breach().sourceIndex());
        assertEquals(3.0, result.get().distanceBlocks(), 1e-9);
    }

    @Test
    @DisplayName("no breaches means no nearest breach")
    void nearestIsEmptyWithNoBreaches() {
        assertTrue(DecompressionHudPresentation.nearest(List.of(), 0.0, 0.0, 0.0).isEmpty());
    }

    @Test
    @DisplayName("severity maps onto caution, warning, and critical thresholds")
    void alertLevelTracksSeverityThresholds() {
        assertEquals(1, DecompressionHudPresentation.alertLevelOrdinal(0.0));
        assertEquals(1, DecompressionHudPresentation.alertLevelOrdinal(0.34));
        assertEquals(2, DecompressionHudPresentation.alertLevelOrdinal(0.35));
        assertEquals(2, DecompressionHudPresentation.alertLevelOrdinal(0.69));
        assertEquals(3, DecompressionHudPresentation.alertLevelOrdinal(0.7));
        assertEquals(3, DecompressionHudPresentation.alertLevelOrdinal(1.0));
    }

    @Test
    @DisplayName("severity outside [0, 1] is refused")
    void alertLevelRejectsOutOfRangeSeverity() {
        assertThrows(IllegalArgumentException.class, () -> DecompressionHudPresentation.alertLevelOrdinal(-0.1));
        assertThrows(IllegalArgumentException.class, () -> DecompressionHudPresentation.alertLevelOrdinal(1.1));
    }

    @Test
    @DisplayName("a normally closed bulkhead reads as nominal")
    void closedBulkheadIsNominal() {
        assertEquals(0, DecompressionHudPresentation.bulkheadAlertOrdinal(false, "AUTOMATIC_CLOSED"));
        assertEquals(0, DecompressionHudPresentation.bulkheadAlertOrdinal(false, "MANUAL_CLOSED"));
    }

    @Test
    @DisplayName("an open bulkhead by command reads as caution, unpowered as warning")
    void openAndUnpoweredBulkheadsReadBelowCritical() {
        assertEquals(1, DecompressionHudPresentation.bulkheadAlertOrdinal(true, "MANUAL_OPEN"));
        assertEquals(1, DecompressionHudPresentation.bulkheadAlertOrdinal(true, "AUTOMATIC_ARMED"));
        assertEquals(2, DecompressionHudPresentation.bulkheadAlertOrdinal(false, "UNPOWERED"));
    }

    @Test
    @DisplayName("an automatic door opening for crew and closing behind them reads as nominal")
    void aDoorWorkingForTheCrewIsNominal() {
        assertEquals(0, DecompressionHudPresentation.bulkheadAlertOrdinal(true, "PRESENCE_OPENED"));
        assertEquals(0, DecompressionHudPresentation.bulkheadAlertOrdinal(false, "PRESENCE_CLOSED"));
    }

    @Test
    @DisplayName("an interlocked bulkhead does not read as a healthy closed one")
    void interlockedBulkheadIsNotNominal() {
        // It always accompanies a door that did not move, so without its own case it falls through
        // to "closed and fine" — which is the one thing the crew member who just pressed the key
        // needs to be told it is not.
        assertEquals(2,
                DecompressionHudPresentation.bulkheadAlertOrdinal(false, "PRESSURE_INTERLOCK"));
    }

    @Test
    @DisplayName("obstructed, damaged, or conflicted bulkheads read as critical")
    void hazardousBulkheadOutcomesAreCritical() {
        assertEquals(3, DecompressionHudPresentation.bulkheadAlertOrdinal(true, "OBSTRUCTED"));
        assertEquals(3, DecompressionHudPresentation.bulkheadAlertOrdinal(false, "DAMAGED"));
        assertEquals(3, DecompressionHudPresentation.bulkheadAlertOrdinal(false, "COMMIT_CONFLICT"));
    }

    @Test
    @DisplayName("a target dead ahead of a south-facing viewer bears zero")
    void targetDeadAheadBearsZero() {
        // Minecraft yaw 0 faces +Z (south); a target further along +Z is straight ahead.
        assertEquals(0.0, DecompressionHudPresentation.bearingDegrees(0.0, 0.0, 0.0, 0.0, 10.0), 1e-6);
    }

    @Test
    @DisplayName("a target directly behind the viewer bears 180")
    void targetBehindBears180() {
        double bearing = DecompressionHudPresentation.bearingDegrees(0.0, 0.0, 0.0, 0.0, -10.0);
        assertEquals(180.0, Math.abs(bearing), 1e-6);
    }

    @Test
    @DisplayName("turning the viewer to face the target brings the bearing back to zero")
    void facingTheTargetZeroesTheBearing() {
        // A target east of a south-facing viewer bears some nonzero angle theta; facing exactly
        // theta must then read as dead ahead again, whatever sign convention bearingDegrees uses.
        double bearingWhenFacingSouth =
                DecompressionHudPresentation.bearingDegrees(0.0, 0.0, 0.0, 10.0, 0.0);
        double bearingWhenFacingTarget =
                DecompressionHudPresentation.bearingDegrees(bearingWhenFacingSouth, 0.0, 0.0, 10.0, 0.0);
        assertEquals(0.0, bearingWhenFacingTarget, 1e-6);
    }

    @Test
    @DisplayName("left and right targets bear opposite signs")
    void leftAndRightTargetsAreOppositeSigns() {
        double right = DecompressionHudPresentation.bearingDegrees(0.0, 0.0, 0.0, 10.0, 0.0);
        double left = DecompressionHudPresentation.bearingDegrees(0.0, 0.0, 0.0, -10.0, 0.0);
        assertEquals(-right, left, 1e-6);
        assertTrue(Math.abs(right) > 0.0 && Math.abs(right) < 180.0);
    }

    @Test
    @DisplayName("standing on the breach bears dead ahead rather than throwing")
    void coincidentPointBearsZero() {
        assertEquals(0.0, DecompressionHudPresentation.bearingDegrees(45.0, 5.0, 5.0, 5.0, 5.0), 1e-9);
    }

    @Test
    @DisplayName("a breach record rejects a severity outside [0, 1] and a negative index")
    void breachRejectsInvalidFields() {
        assertThrows(IllegalArgumentException.class,
                () -> new DecompressionHudPresentation.Breach(0, 0.0, 0.0, 0.0, 1.5, true));
        assertThrows(IllegalArgumentException.class,
                () -> new DecompressionHudPresentation.Breach(-1, 0.0, 0.0, 0.0, 0.5, true));
    }
}
