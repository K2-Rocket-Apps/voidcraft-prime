package dev.voidcraft.domain.condition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #279: the USS Cosco's Captain's display went CAUTION and back to NOMINAL every few seconds while
 * the alert channel raised and cleared POWER_SUPPLY_LOW with it. A flicker must not show; a real change must
 * show at once.
 */
class ConditionHysteresisTest {

    private static final ShipKey SHIP = new ShipKey(279L);
    private static final ShipAlertCondition SUPPLY_CAUTION =
            new ShipAlertCondition(ShipAlertKind.POWER_SUPPLY_LOW, Optional.empty(), AlertLevel.CAUTION);
    private static final ShipAlertCondition SUPPLY_WARNING =
            new ShipAlertCondition(ShipAlertKind.POWER_SUPPLY_LOW, Optional.empty(), AlertLevel.WARNING);

    private static ShipCondition raw(long tick, ShipAlertCondition... causes) {
        List<ShipAlertCondition> list = List.of(causes);
        return new ShipCondition(SHIP, tick, ShipCondition.levelOf(list), list, List.of(), 0);
    }

    @Test
    @DisplayName("a caution that comes and goes faster than its onset never shows: 2,000 ticks, no transition")
    void aFlickerNeverShows() {
        ConditionHysteresis hysteresis = new ConditionHysteresis();
        AlertLevel last = AlertLevel.NOMINAL;
        int transitions = 0;
        for (long tick = 0; tick < 2_000; tick += 4) {
            // Short for 40 ticks in every 100: a reactor ramp after each step of load.
            boolean short_ = tick % 100 < 40;
            ShipCondition shown = hysteresis.steady(short_ ? raw(tick, SUPPLY_CAUTION) : raw(tick), tick);
            transitions += shown.level() != last ? 1 : 0;
            last = shown.level();
            assertFalse(shown.has(ShipAlertKind.POWER_SUPPLY_LOW), "never on the channel at " + tick);
        }
        assertEquals(0, transitions);
    }

    @Test
    @DisplayName("a caution that holds shows once it has held for its onset, and not before")
    void aHeldCautionShowsAfterItsOnset() {
        ConditionHysteresis hysteresis = new ConditionHysteresis();
        for (long tick = 0; tick < ConditionHysteresis.ONSET_TICKS; tick += 4) {
            assertEquals(AlertLevel.NOMINAL, hysteresis.steady(raw(tick, SUPPLY_CAUTION), tick).level(), "" + tick);
        }
        long onset = ConditionHysteresis.ONSET_TICKS;
        assertEquals(AlertLevel.CAUTION, hysteresis.steady(raw(onset, SUPPLY_CAUTION), onset).level());
    }

    @Test
    @DisplayName("a warning shows the tick it is derived and clears the tick it is not")
    void aWarningIsNeverDelayed() {
        ConditionHysteresis hysteresis = new ConditionHysteresis();
        assertEquals(AlertLevel.NOMINAL, hysteresis.steady(raw(0), 0).level());
        assertEquals(AlertLevel.WARNING, hysteresis.steady(raw(4, SUPPLY_WARNING), 4).level());
        assertEquals(AlertLevel.NOMINAL, hysteresis.steady(raw(8), 8).level(), "repaired: at once");
    }

    @Test
    @DisplayName("task #53: a weapon tripping its heat every fire cycle shows at once and holds until its release")
    void aCyclingOverheatHoldsThroughTheCycle() {
        ShipAlertCondition overheated = new ShipAlertCondition(ShipAlertKind.WEAPON_OVERHEATED,
                Optional.of(ShipAlertSubject.component(new ComponentKey(177L))), AlertLevel.WARNING);
        ConditionHysteresis hysteresis = new ConditionHysteresis();
        assertEquals(AlertLevel.WARNING, hysteresis.steady(raw(0, overheated), 0).level(), "the first trip, at once");
        long tick = 4;
        long lastSeen = 0;
        int transitions = 0;
        AlertLevel last = AlertLevel.WARNING;
        // ENGAGE ALL firing the beam as fast as it fires: hot for a quarter of each 30-tick cycle.
        for (; tick < 1_200; tick += 4) {
            boolean hot = tick % 30 < 8;
            lastSeen = hot ? tick : lastSeen;
            ShipCondition shown = hysteresis.steady(hot ? raw(tick, overheated) : raw(tick), tick);
            transitions += shown.level() != last ? 1 : 0;
            last = shown.level();
            assertTrue(shown.has(ShipAlertKind.WEAPON_OVERHEATED), "its row stays through the cycle at " + tick);
        }
        assertEquals(0, transitions, "no flicker");
        for (; tick - lastSeen < ConditionHysteresis.RELEASE_TICKS; tick += 4) {
            assertEquals(AlertLevel.WARNING, hysteresis.steady(raw(tick), tick).level(), "releasing at " + tick);
        }
        assertEquals(AlertLevel.NOMINAL, hysteresis.steady(raw(tick), tick).level(), "the gun cold: released");
    }

    @Test
    @DisplayName("a caution that has shown holds through flicker and clears its release after the last")
    void aShownCautionHoldsThenReleases() {
        ConditionHysteresis hysteresis = new ConditionHysteresis();
        long tick = 0;
        for (; tick <= ConditionHysteresis.ONSET_TICKS; tick += 4) {
            hysteresis.steady(raw(tick, SUPPLY_CAUTION), tick);
        }
        long lastSeen = 0;
        for (int i = 0; i < 100; i++, tick += 4) {
            boolean on = i % 5 == 0;
            lastSeen = on ? tick : lastSeen;
            ShipCondition shown = hysteresis.steady(on ? raw(tick, SUPPLY_CAUTION) : raw(tick), tick);
            assertEquals(AlertLevel.CAUTION, shown.level(), "it holds through flicker at " + tick);
            assertTrue(shown.has(ShipAlertKind.POWER_SUPPLY_LOW), "and names its cause");
        }
        for (; tick - lastSeen < ConditionHysteresis.RELEASE_TICKS; tick += 4) {
            assertEquals(AlertLevel.CAUTION, hysteresis.steady(raw(tick), tick).level(), "releasing at " + tick);
        }
        assertEquals(AlertLevel.NOMINAL, hysteresis.steady(raw(tick), tick).level(), "released");
    }

    @Test
    @DisplayName("a caution seen only when somebody asks, with long gaps, starts its onset again")
    void aGapRestartsTheOnset() {
        ConditionHysteresis hysteresis = new ConditionHysteresis();
        assertEquals(AlertLevel.NOMINAL, hysteresis.steady(raw(0, SUPPLY_CAUTION), 0).level());
        long later = ConditionHysteresis.ONSET_TICKS * 3L;
        assertEquals(AlertLevel.NOMINAL, hysteresis.steady(raw(later, SUPPLY_CAUTION), later).level(),
                "not seen in between, so not known to have held");
    }
}
