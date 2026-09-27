package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The pure derivation from raw Helm readings to a {@link HelmConsoleView}, with no Minecraft or
 * rendering import — every {@link HelmStatus} and {@link ActuatorExclusionReason} covered
 * individually, matching Issue #166's verification requirement.
 */
class HelmConsolePresentationTest {

    @Test
    @DisplayName("every HelmStatus has its own distinct text key")
    void everyStatusHasADistinctKey() {
        EnumSet<HelmStatus> seen = EnumSet.noneOf(HelmStatus.class);
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (HelmStatus status : HelmStatus.values()) {
            ConsoleText text = HelmConsolePresentation.statusText(status);
            assertTrue(text.key().startsWith("voidcraft.helm.status."), text.key());
            assertTrue(keys.add(text.key()), "duplicate status key for " + status + ": " + text.key());
            seen.add(status);
        }
        assertEquals(EnumSet.allOf(HelmStatus.class), seen);
    }

    @Test
    @DisplayName("POWER_STARVED and ALLOCATOR_FAILED are distinguishable without reading an enum name")
    void powerStarvedAndAllocatorFailedDiffer() {
        ConsoleText powerStarved = HelmConsolePresentation.statusText(HelmStatus.POWER_STARVED);
        ConsoleText allocatorFailed = HelmConsolePresentation.statusText(HelmStatus.ALLOCATOR_FAILED);
        assertFalse(powerStarved.key().equals(allocatorFailed.key()));
    }

    @Test
    @DisplayName("a fault status reads as a severity; ACHIEVED and IDLE read as normal")
    void statusSeverity() {
        assertEquals(ConsoleState.NORMAL, HelmConsolePresentation.statusState(HelmStatus.IDLE));
        assertEquals(ConsoleState.NORMAL, HelmConsolePresentation.statusState(HelmStatus.ACHIEVED));
        assertEquals(ConsoleState.SELECTED, HelmConsolePresentation.statusState(HelmStatus.UNDER_CONTROL));
        assertEquals(ConsoleState.WARNING, HelmConsolePresentation.statusState(HelmStatus.SATURATED));
        for (HelmStatus critical : List.of(HelmStatus.EMERGENCY_STOP, HelmStatus.INFEASIBLE,
                HelmStatus.POWER_STARVED, HelmStatus.ALLOCATOR_FAILED, HelmStatus.DISCONNECTED,
                HelmStatus.UNLOADED)) {
            assertEquals(ConsoleState.CRITICAL, HelmConsolePresentation.statusState(critical), critical.name());
        }
    }

    @Test
    @DisplayName("the dominant ship-local axis names FORWARD/BACK/UP/DOWN/PORT/STARBOARD, or NONE")
    void directionOfDominantAxis() {
        double t = HelmConsolePresentation.STATIONARY_THRESHOLD_METRES_PER_SECOND;
        assertEquals("voidcraft.helm.direction.none",
                HelmConsolePresentation.directionOf(0, 0, 0, t).key());
        assertEquals("voidcraft.helm.forward", HelmConsolePresentation.directionOf(0, 0, 5, t).key());
        assertEquals("voidcraft.helm.back", HelmConsolePresentation.directionOf(0, 0, -5, t).key());
        assertEquals("voidcraft.helm.up", HelmConsolePresentation.directionOf(0, 5, 0, t).key());
        assertEquals("voidcraft.helm.down", HelmConsolePresentation.directionOf(0, -5, 0, t).key());
        assertEquals("voidcraft.helm.port", HelmConsolePresentation.directionOf(5, 0, 0, t).key());
        assertEquals("voidcraft.helm.starboard", HelmConsolePresentation.directionOf(-5, 0, 0, t).key());
        // below the threshold, even a nonzero vector reads as no direction
        assertEquals("voidcraft.helm.direction.none",
                HelmConsolePresentation.directionOf(0, 0, t / 2, t).key());
    }

    @Test
    @DisplayName("exclusion rows appear only for reasons with a positive count, in reduction order")
    void exclusionRowsOmitZeroCounts() {
        ActuatorExclusionSummary mixed = new ActuatorExclusionSummary(2, 0, 0, 1, 3, 0);
        List<HelmConsoleView.ExclusionRow> rows = HelmConsolePresentation.exclusionRows(mixed);
        assertEquals(3, rows.size());
        assertEquals("voidcraft.helm.exclusion.destroyed", rows.get(0).label().key());
        assertEquals(2, rows.get(0).count());
        assertEquals("voidcraft.helm.exclusion.heat_locked", rows.get(1).label().key());
        assertEquals(1, rows.get(1).count());
        assertEquals("voidcraft.helm.exclusion.power_starved", rows.get(2).label().key());
        assertEquals(3, rows.get(2).count());

        assertTrue(HelmConsolePresentation.exclusionRows(ActuatorExclusionSummary.EMPTY).isEmpty());
    }

    @Test
    @DisplayName("every ActuatorExclusionReason produces exactly one row when it alone is nonzero")
    void everyExclusionReasonProducesOneRow() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        keys.add(HelmConsolePresentation.exclusionRows(new ActuatorExclusionSummary(1, 0, 0, 0, 0, 0))
                .get(0).label().key());
        keys.add(HelmConsolePresentation.exclusionRows(new ActuatorExclusionSummary(0, 1, 0, 0, 0, 0))
                .get(0).label().key());
        keys.add(HelmConsolePresentation.exclusionRows(new ActuatorExclusionSummary(0, 0, 1, 0, 0, 0))
                .get(0).label().key());
        keys.add(HelmConsolePresentation.exclusionRows(new ActuatorExclusionSummary(0, 0, 0, 1, 0, 0))
                .get(0).label().key());
        keys.add(HelmConsolePresentation.exclusionRows(new ActuatorExclusionSummary(0, 0, 0, 0, 1, 0))
                .get(0).label().key());
        keys.add(HelmConsolePresentation.exclusionRows(new ActuatorExclusionSummary(0, 0, 0, 0, 0, 1))
                .get(0).label().key());
        assertEquals(6, keys.size(), "every reason must resolve to a distinct key: " + keys);
    }

    @Test
    @DisplayName("ship alert reads as one of four distinct words, clamped into range")
    void alertTextClamped() {
        assertEquals("voidcraft.alert.nominal", HelmConsolePresentation.alertText(0).key());
        assertEquals("voidcraft.alert.caution", HelmConsolePresentation.alertText(1).key());
        assertEquals("voidcraft.alert.warning", HelmConsolePresentation.alertText(2).key());
        assertEquals("voidcraft.alert.critical", HelmConsolePresentation.alertText(3).key());
        assertEquals("voidcraft.alert.critical", HelmConsolePresentation.alertText(99).key());
        assertEquals("voidcraft.alert.nominal", HelmConsolePresentation.alertText(-1).key());
    }

    @Test
    @DisplayName("an absent reading returns the fixed no-signal view, no matter the other inputs")
    void absentReadingIsAbsentView() {
        HelmConsoleView view = HelmConsolePresentation.viewOf(
                false, HelmStatus.ACHIEVED, true, 50, 0, 0, Optional.empty(), Optional.empty(),
                100, 0, 0, 1000, ActuatorExclusionSummary.EMPTY, 4, 0, 0,
                true, true, true, Optional.empty(), 3);
        assertEquals(HelmConsoleView.absent(), view);
    }

    @Test
    @DisplayName("allocatorFaultText is empty unless a fault is given, and exhaustive over every PropulsionFaultCode")
    void everyAllocatorFaultCodeHasADistinctKey() {
        assertEquals(Optional.empty(), HelmConsolePresentation.allocatorFaultText(Optional.empty()));
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (PropulsionFaultCode fault : PropulsionFaultCode.values()) {
            ConsoleText text = HelmConsolePresentation.allocatorFaultText(Optional.of(fault)).orElseThrow();
            assertTrue(text.key().startsWith("voidcraft.helm.allocator_fault."), text.key());
            assertTrue(keys.add(text.key()), "duplicate allocator-fault key for " + fault + ": " + text.key());
        }
        assertEquals(PropulsionFaultCode.values().length, keys.size());
    }

    @Test
    @DisplayName("a present reading derives every field, end to end")
    void presentReadingDerivesEveryField() {
        ActuatorExclusionSummary exclusions = new ActuatorExclusionSummary(0, 0, 0, 0, 2, 0);
        ControlLeaseProjection control = new ControlLeaseProjection(
                true, Optional.of(new StationRole("voidcraft", "helm")), Optional.of(ControlSharing.EXCLUSIVE),
                true, Optional.of("Pilot"), Optional.of(200L));
        HelmConsoleView view = HelmConsolePresentation.viewOf(
                true, HelmStatus.SATURATED, true,
                0, 0, 12.0,
                Optional.of(new ShipAttitude(10, 2, -3)),
                Optional.empty(),
                500, 0, 0,
                600,
                exclusions,
                3, 1, 1,
                true, false, false,
                Optional.of(control),
                2);

        assertTrue(view.present());
        assertEquals("voidcraft.helm.status.saturated", view.statusText().key());
        assertEquals(ConsoleState.WARNING, view.statusState());
        assertEquals(Optional.empty(), view.allocatorFaultText());
        assertTrue(view.tokenHeld());
        assertEquals(12.0, view.speedMetresPerSecond(), 1e-9);
        assertEquals("voidcraft.helm.forward", view.speedDirection().key());
        assertEquals(Optional.of(new ShipAttitude(10, 2, -3)), view.attitude());
        assertEquals(500.0, view.thrustRequestedNewtons(), 1e-9);
        assertEquals(600, view.thrustAchievedPermille());
        assertEquals("voidcraft.helm.port", view.thrustDirection().key(), "+X thrust pushes her to port");
        assertEquals(1, view.exclusions().size());
        assertEquals("voidcraft.helm.exclusion.power_starved", view.exclusions().get(0).label().key());
        assertEquals(2, view.exclusions().get(0).count());
        assertEquals(3, view.feasibleCount());
        assertEquals(1, view.excludedCount());
        assertEquals(1, view.degradedCount());
        assertTrue(view.dampingArmed());
        assertFalse(view.headingHoldArmed());
        assertFalse(view.velocityMatchArmed());
        assertEquals(Optional.of(control), view.control());
        assertEquals("voidcraft.alert.warning", view.shipConditionText().key());
        assertEquals(2, view.shipAlertOrdinal());
    }

    @Test
    @DisplayName("viewOf threads the allocator fault through to the view when the status is ALLOCATOR_FAILED")
    void viewOfThreadsAllocatorFault() {
        HelmConsoleView view = HelmConsolePresentation.viewOf(
                true, HelmStatus.ALLOCATOR_FAILED, true,
                0, 0, 0,
                Optional.empty(),
                Optional.of(PropulsionFaultCode.PHYSICS_VIEW_UNAVAILABLE),
                0, 0, 0,
                0,
                ActuatorExclusionSummary.EMPTY,
                0, 0, 0,
                false, false, false,
                Optional.empty(),
                0);
        assertEquals("voidcraft.helm.allocator_fault.physics_view_unavailable",
                view.allocatorFaultText().orElseThrow().key());
    }
}
