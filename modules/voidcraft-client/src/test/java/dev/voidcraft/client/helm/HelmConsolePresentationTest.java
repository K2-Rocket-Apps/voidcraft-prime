package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.bridge.NavTargetProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The pure derivation from raw Helm readings to a {@link HelmConsoleView}, with no Minecraft or
 * rendering import — every {@link HelmStatus} and {@link ActuatorExclusionReason} covered
 * individually, matching Issue #166's verification requirement.
 */
class HelmConsolePresentationTest {

    @Test
    void independentFighterAssistsRemainDistinctFromHoverAndCombinedDamping() {
        for (int flags = 0; flags < 8; flags++) {
            HelmConsoleView view = HelmConsolePresentation.viewOf(true, HelmStatus.IDLE, true,
                    0, 0, 0, Optional.empty(), Optional.empty(), 0, 0, 0, 1000,
                    new ActuatorExclusionSummary(0, 0, 0, 0, 0, 0), 0, 0, 0,
                    false, false, false, false, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0,
                    Optional.empty(), 0, HelmNavReadings.NONE);
            assertFalse(view.dampingArmed());
            assertFalse(view.hoverArmed());
            assertEquals((flags & 1) != 0, view.angularDampingArmed());
            assertEquals((flags & 2) != 0, view.linearDampingArmed());
            assertEquals((flags & 4) != 0, view.weightSupportArmed());
            assertEquals(Integer.bitCount(flags), view.assistLabels().size());
        }
    }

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

    @Test
    @DisplayName("Issue #283: thrust reads with an SI prefix to three significant figures, not as raw newtons")
    void thrustReadsWithAnSiPrefix() {
        assertEquals(ConsoleText.of("voidcraft.unit.meganewtons", 25.4),
                HelmConsolePresentation.newtonsText(25_410_221.0), "the owner's 25410221 N");
        assertEquals(ConsoleText.of("voidcraft.unit.newtons", 840L), HelmConsolePresentation.newtonsText(840.0));
        assertEquals(ConsoleText.of("voidcraft.unit.kilonewtons", 8.4), HelmConsolePresentation.newtonsText(8_400.0));
        assertEquals(ConsoleText.of("voidcraft.unit.kilonewtons", 250L),
                HelmConsolePresentation.newtonsText(250_000.0));
        assertEquals(ConsoleText.of("voidcraft.unit.meganewtons", 1.0),
                HelmConsolePresentation.newtonsText(999_600.0), "rounding up crosses into the next prefix");
        assertEquals(ConsoleText.of("voidcraft.unit.giganewtons", 1.2), HelmConsolePresentation.newtonsText(1.2e9));
        assertEquals(ConsoleText.of("voidcraft.unit.newtons", 0L), HelmConsolePresentation.newtonsText(Double.NaN));
        HelmConsoleView view = HelmConsolePresentation.viewOf(
                true, HelmStatus.ACHIEVED, true, 0, 0, 0, Optional.empty(), Optional.empty(),
                0, 25_410_221.0, 0, 1000, ActuatorExclusionSummary.EMPTY, 1, 0, 0,
                false, false, false, true, Optional.empty(), 0, HelmNavReadings.NONE);
        assertEquals(ConsoleText.of("voidcraft.unit.meganewtons", 25.4), view.thrustText());
        assertEquals("voidcraft.helm.up", view.thrustDirection().key());
    }

    @Test
    @DisplayName("Issue #283: throttle, altitude and vertical speed read from the Helm's own slots")
    void throttleAndAltitude() {
        HelmNavView nav = HelmConsolePresentation.navViewOf(new HelmNavReadings(350, 96.54, -1.46,
                HelmNavReadings.Autopilot.OFF, HelmNavReadings.Keypad.EMPTY, Optional.empty()));
        assertEquals(ConsoleText.of("voidcraft.console.permille_percent", 35), nav.throttleText());
        assertEquals(350, nav.throttlePermille());
        assertEquals(ConsoleText.of("voidcraft.helm.altitude_line", 96.5,
                ConsoleText.of("voidcraft.helm.signed.negative", 1.5)), nav.altitudeText());
        assertEquals(ConsoleText.of("voidcraft.helm.signed.positive", 0.3),
                HelmConsolePresentation.signedTenths(0.26));
        assertEquals(ConsoleText.of("voidcraft.helm.signed.zero", 0.0), HelmConsolePresentation.signedTenths(-0.04));
    }

    @Test
    @DisplayName("Issue #283: an engaged autopilot reads its mode, status, destination, distance, bearing and ETA")
    void engagedAutopilot() {
        HelmNavView nav = HelmConsolePresentation.navViewOf(new HelmNavReadings(1000, 0, 0,
                new HelmNavReadings.Autopilot(AutopilotMode.GOTO, AutopilotStatus.EN_ROUTE, Optional.empty(),
                        Optional.of(new HelmNavReadings.Destination(1200, 96, -3400)), OptionalDouble.of(1520.0),
                        OptionalInt.of(212), OptionalInt.of(125)),
                HelmNavReadings.Keypad.EMPTY, Optional.empty()));
        assertEquals(ConsoleText.of("voidcraft.helm.autopilot.line",
                ConsoleText.of("voidcraft.helm.autopilot.mode.goto"),
                ConsoleText.of("voidcraft.helm.autopilot.status.en_route")), nav.autopilotText());
        assertEquals(ConsoleState.SELECTED, nav.autopilotState());
        assertEquals(ConsoleText.of("voidcraft.helm.destination_line", 1200L, 96L, -3400L), nav.destinationText());
        assertEquals(ConsoleText.of("voidcraft.helm.route_line",
                ConsoleText.of("voidcraft.unit.kilometres", 1.52), ConsoleText.of("voidcraft.helm.bearing", 212),
                ConsoleText.of("voidcraft.helm.eta.minutes", 3)), nav.routeText());
    }

    @Test
    @DisplayName("Issue #283: a released autopilot says why it let go, and a stalled one reads as a warning")
    void releasedAndStalledAutopilot() {
        HelmNavView released = HelmConsolePresentation.navViewOf(new HelmNavReadings(1000, 0, 0,
                new HelmNavReadings.Autopilot(AutopilotMode.OFF, AutopilotStatus.OFF,
                        Optional.of(AutopilotRelease.MANUAL_INPUT), Optional.empty(), OptionalDouble.empty(),
                        OptionalInt.empty(), OptionalInt.empty()),
                HelmNavReadings.Keypad.EMPTY, Optional.empty()));
        assertEquals(ConsoleText.of("voidcraft.helm.autopilot.released",
                ConsoleText.of("voidcraft.helm.autopilot.release.manual_input")), released.autopilotText());
        assertEquals(ConsoleState.NORMAL, released.autopilotState());
        assertEquals("voidcraft.helm.direction.none", released.destinationText().key());
        assertEquals("voidcraft.helm.direction.none", released.routeText().key());
        for (AutopilotStatus stalled : List.of(AutopilotStatus.TARGET_LOST, AutopilotStatus.NO_THRUST)) {
            HelmNavView nav = HelmConsolePresentation.navViewOf(new HelmNavReadings(1000, 0, 0,
                    new HelmNavReadings.Autopilot(AutopilotMode.FOLLOW, stalled, Optional.empty(), Optional.empty(),
                            OptionalDouble.empty(), OptionalInt.empty(), OptionalInt.empty()),
                    HelmNavReadings.Keypad.EMPTY, Optional.empty()));
            assertEquals(ConsoleState.WARNING, nav.autopilotState(), stalled.toString());
        }
    }

    @Test
    @DisplayName("Issue #283: the Helm target reads as its token and range, LOST once lost, NONE when unset")
    void helmTarget() {
        HelmNavView none = HelmConsolePresentation.navViewOf(HelmNavReadings.NONE);
        assertEquals("voidcraft.helm.target.none", none.targetText().key());
        HelmNavView held = HelmConsolePresentation.navViewOf(new HelmNavReadings(1000, 0, 0,
                HelmNavReadings.Autopilot.OFF, HelmNavReadings.Keypad.EMPTY,
                Optional.of(new NavTargetProjection(7L, 840))));
        assertEquals(ConsoleText.of("voidcraft.helm.target_line", 7L, ConsoleText.of("voidcraft.unit.metres", 840.0)),
                held.targetText());
        assertEquals(ConsoleState.SELECTED, held.targetState());
        HelmNavView lost = HelmConsolePresentation.navViewOf(new HelmNavReadings(1000, 0, 0,
                HelmNavReadings.Autopilot.OFF, HelmNavReadings.Keypad.EMPTY,
                Optional.of(new NavTargetProjection(7L, NavTargetProjection.UNRESOLVED))));
        assertEquals(ConsoleText.of("voidcraft.helm.target_lost", 7L), lost.targetText());
        assertEquals(ConsoleState.WARNING, lost.targetState());
    }

    @Test
    @DisplayName("Issue #276: the tow row reads TOWING, HELD, both or a dash, and being held is a warning")
    void towRow() {
        HelmNavView none = HelmConsolePresentation.navViewOf(HelmNavReadings.NONE);
        assertEquals(ConsoleText.of("voidcraft.helm.direction.none"), none.towText());
        assertEquals(ConsoleState.NORMAL, none.towState());
        List<String> keys = List.of("voidcraft.helm.direction.none", "voidcraft.helm.tow.towing",
                "voidcraft.helm.tow.held", "voidcraft.helm.tow.towing_and_held");
        List<ConsoleState> states = List.of(ConsoleState.NORMAL, ConsoleState.SELECTED, ConsoleState.WARNING,
                ConsoleState.WARNING);
        for (TowState tow : TowState.values()) {
            HelmNavView nav = HelmConsolePresentation.navViewOf(new HelmNavReadings(1000, 0, 0,
                    HelmNavReadings.Autopilot.OFF, HelmNavReadings.Keypad.EMPTY, Optional.empty(), tow));
            assertEquals(ConsoleText.of(keys.get(tow.ordinal())), nav.towText(), tow.name());
            assertEquals(states.get(tow.ordinal()), nav.towState(), tow.name());
            assertTrue(nav.towText().args().isEmpty(), "the row names no hull, beam or strain: " + tow);
        }
    }

    @Test
    @DisplayName("Issue #283: the keypad shows each axis, its sign and which one is selected")
    void keypadLines() {
        HelmNavView nav = HelmConsolePresentation.navViewOf(new HelmNavReadings(1000, 0, 0,
                HelmNavReadings.Autopilot.OFF, new HelmNavReadings.Keypad(2, List.of(
                        new HelmNavReadings.Axis(true, false, 1200L), HelmNavReadings.Axis.BLANK,
                        new HelmNavReadings.Axis(false, true, 0L))), Optional.empty()));
        assertEquals(ConsoleText.of("voidcraft.helm.keypad.line", ConsoleText.of("voidcraft.helm.keypad.x"),
                ConsoleText.of("voidcraft.helm.keypad.value.positive", 1200L)), nav.keypadLines().get(0));
        assertEquals(ConsoleText.of("voidcraft.helm.keypad.line", ConsoleText.of("voidcraft.helm.keypad.y"),
                ConsoleText.of("voidcraft.helm.direction.none")), nav.keypadLines().get(1));
        assertEquals(ConsoleText.of("voidcraft.helm.keypad.line.selected", ConsoleText.of("voidcraft.helm.keypad.z"),
                ConsoleText.of("voidcraft.helm.keypad.minus_only")), nav.keypadLines().get(2));
        assertEquals(2, nav.keypadSelected());
    }
}
