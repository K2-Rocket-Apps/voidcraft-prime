package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The Helm's Issue #283 keys — throttle, autopilot, Helm target and waypoint keypad — and the
 * server-side keypad buffer they type into.
 */
class HelmNavKeysTest {

    @Test
    @DisplayName("every navigation key has its own id, clear of every maneuver key, and inside a click packet's byte")
    void idsAreUniqueAndFitAByte() {
        Set<Integer> ids = new HashSet<>();
        for (int maneuver = BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE;
                maneuver <= BridgeStationBlockEntity.BUTTON_HELM_EMERGENCY_STOP; maneuver++) {
            ids.add(maneuver);
        }
        for (int attitude = 0; attitude < 4; attitude++) {
            ids.add(BridgeStationBlockEntity.BUTTON_HELM_ATTITUDE_BASE + attitude);
        }
        for (HelmNavKeys.Key key : HelmNavKeys.all()) {
            assertTrue(ids.add(key.buttonId()), "id " + key.buttonId() + " is taken: " + key);
            assertTrue(key.buttonId() >= 0 && key.buttonId() <= Byte.MAX_VALUE, key.toString());
            assertTrue(key.translationKey().startsWith("voidcraft.helm."), key.toString());
            assertTrue(HelmManeuvers.forButton(key.buttonId()).isEmpty(), "no maneuver answers " + key);
        }
        assertEquals(29, HelmNavKeys.all().size());
        for (int id = HelmNavKeys.THROTTLE_SET_BASE;
                id <= HelmNavKeys.THROTTLE_SET_BASE + HelmNavKeys.THROTTLE_SET_STEPS; id++) {
            assertTrue(ids.add(id), "slider id " + id + " is taken");
            assertTrue(id <= Byte.MAX_VALUE, "slider id " + id + " fits a byte");
            assertTrue(HelmManeuvers.forButton(id).isEmpty(), "no maneuver answers slider id " + id);
            assertTrue(ViewerButtons.requestOf(id).isEmpty(),
                    "no viewer key answers slider id " + id);
        }
        List<Integer> power = new java.util.ArrayList<>();
        for (PowerFamily family : PowerFamily.values()) {
            for (int pips = PowerDistribution.MIN_PIPS; pips <= PowerDistribution.MAX_PIPS; pips++) {
                power.add(HelmNavKeys.powerSetId(family, pips));
            }
        }
        power.add(HelmNavKeys.POWER_BALANCE);
        for (int id : power) {
            assertTrue(ids.add(id), "power id " + id + " is taken");
            assertTrue(id <= Byte.MAX_VALUE, "power id " + id + " fits a byte");
            assertTrue(HelmManeuvers.forButton(id).isEmpty(), "no maneuver answers power id " + id);
            assertTrue(ViewerButtons.requestOf(id).isEmpty(), "no viewer key answers power id " + id);
            assertTrue(HelmNavKeys.throttleSet(id).isEmpty() && HelmNavKeys.throttleStep(id).isEmpty(),
                    "no throttle key answers power id " + id);
        }
    }

    @Test
    @DisplayName("ADR-0098: each power id sets one family to 2..8 pips, a setting finds its id, and BALANCE is none")
    void powerIds() {
        assertEquals(Optional.of(new HelmNavKeys.PowerSetting(PowerFamily.ENGINES, 2)),
                HelmNavKeys.powerSet(HelmNavKeys.POWER_SET_BASE));
        assertEquals(Optional.of(new HelmNavKeys.PowerSetting(PowerFamily.WEAPONS, 8)),
                HelmNavKeys.powerSet(HelmNavKeys.POWER_SET_BASE + 20));
        assertTrue(HelmNavKeys.powerSet(HelmNavKeys.POWER_SET_BASE - 1).isEmpty());
        assertTrue(HelmNavKeys.powerSet(HelmNavKeys.POWER_SET_BASE + 21).isEmpty());
        assertTrue(HelmNavKeys.powerSet(HelmNavKeys.POWER_BALANCE).isEmpty(), "BALANCE is its own key");
        for (PowerFamily family : PowerFamily.values()) {
            for (int pips = PowerDistribution.MIN_PIPS; pips <= PowerDistribution.MAX_PIPS; pips++) {
                assertEquals(Optional.of(new HelmNavKeys.PowerSetting(family, pips)),
                        HelmNavKeys.powerSet(HelmNavKeys.powerSetId(family, pips)), family + " " + pips);
            }
        }
        assertEquals(HelmNavKeys.powerSetId(PowerFamily.SHIELDS, 2), HelmNavKeys.powerSetId(PowerFamily.SHIELDS, 1),
                "below two is two");
        assertEquals(HelmNavKeys.powerSetId(PowerFamily.SHIELDS, 8), HelmNavKeys.powerSetId(PowerFamily.SHIELDS, 12),
                "above eight is eight");
        for (HelmNavKeys.Key key : HelmNavKeys.all()) {
            assertTrue(HelmNavKeys.powerSet(key.buttonId()).isEmpty(), "a key is not a power id: " + key);
        }
    }

    @Test
    @DisplayName("task #35: the slider ids set the lever outright to 0%, 5%, ... 100%, and a setting finds its id")
    void throttleSlider() {
        assertEquals(OptionalInt.of(0), HelmNavKeys.throttleSet(HelmNavKeys.THROTTLE_SET_BASE));
        assertEquals(OptionalInt.of(50), HelmNavKeys.throttleSet(HelmNavKeys.THROTTLE_SET_BASE + 1));
        assertEquals(OptionalInt.of(1000),
                HelmNavKeys.throttleSet(HelmNavKeys.THROTTLE_SET_BASE + HelmNavKeys.THROTTLE_SET_STEPS));
        assertTrue(HelmNavKeys.throttleSet(HelmNavKeys.THROTTLE_SET_BASE - 1).isEmpty());
        assertTrue(HelmNavKeys.throttleSet(HelmNavKeys.THROTTLE_SET_BASE + HelmNavKeys.THROTTLE_SET_STEPS + 1)
                .isEmpty());
        assertEquals(HelmNavKeys.THROTTLE_SET_BASE + 7, HelmNavKeys.throttleSetId(349), "34.9% is nearest 35%");
        assertEquals(HelmNavKeys.THROTTLE_SET_BASE, HelmNavKeys.throttleSetId(-40), "below 0 is 0");
        assertEquals(HelmNavKeys.THROTTLE_SET_BASE + HelmNavKeys.THROTTLE_SET_STEPS,
                HelmNavKeys.throttleSetId(1200), "above 100% is 100%");
        for (int permille = 0; permille <= 1000; permille += 50) {
            assertEquals(OptionalInt.of(permille), HelmNavKeys.throttleSet(HelmNavKeys.throttleSetId(permille)));
        }
        for (HelmNavKeys.Key key : HelmNavKeys.all()) {
            assertTrue(HelmNavKeys.throttleSet(key.buttonId()).isEmpty(), "a key is not a slider id: " + key);
        }
    }

    @Test
    @DisplayName("the throttle keys move the lever by -10%, -1%, +1% and +10%, and no other key moves it")
    void throttleSteps() {
        assertEquals(OptionalInt.of(-100), HelmNavKeys.throttleStep(HelmNavKeys.THROTTLE_DOWN_TEN.buttonId()));
        assertEquals(OptionalInt.of(-10), HelmNavKeys.throttleStep(HelmNavKeys.THROTTLE_DOWN_ONE.buttonId()));
        assertEquals(OptionalInt.of(10), HelmNavKeys.throttleStep(HelmNavKeys.THROTTLE_UP_ONE.buttonId()));
        assertEquals(OptionalInt.of(100), HelmNavKeys.throttleStep(HelmNavKeys.THROTTLE_UP_TEN.buttonId()));
        for (HelmNavKeys.Key key : HelmNavKeys.all()) {
            if (!key.translationKey().startsWith("voidcraft.helm.throttle.")) {
                assertTrue(HelmNavKeys.throttleStep(key.buttonId()).isEmpty(), key.toString());
            }
        }
    }

    @Test
    @DisplayName("Off, Hold, Approach and Follow send fixed orders; Go To needs the keypad and sends none here")
    void fixedOrders() {
        assertEquals(Optional.of(AutopilotOrder.OFF), HelmNavKeys.fixedOrder(HelmNavKeys.OFF.buttonId()));
        assertEquals(Optional.of(AutopilotOrder.HOLD), HelmNavKeys.fixedOrder(HelmNavKeys.HOLD.buttonId()));
        AutopilotOrder approach = HelmNavKeys.fixedOrder(HelmNavKeys.APPROACH.buttonId()).orElseThrow();
        assertEquals(AutopilotMode.APPROACH, approach.mode());
        assertEquals(AutopilotOrder.DEFAULT_STANDOFF_METRES, approach.standoffMetres());
        assertEquals(AutopilotMode.FOLLOW, HelmNavKeys.fixedOrder(HelmNavKeys.FOLLOW.buttonId()).orElseThrow().mode());
        assertEquals(Optional.of(AutopilotOrder.CRUISE), HelmNavKeys.fixedOrder(HelmNavKeys.CRUISE.buttonId()),
                "ADR-0091: cruise ahead");
        assertTrue(HelmNavKeys.fixedOrder(HelmNavKeys.GO.buttonId()).isEmpty());
        assertTrue(HelmNavKeys.fixedOrder(HelmNavKeys.MARK.buttonId()).isEmpty());
    }

    @Test
    @DisplayName("typing X 1 2 0 0, Y 9 6, Z +/- 3 4 0 0 on the keys yields the waypoint (1200, 96, -3400)")
    void keysTypeAWaypoint() {
        HelmKeypad keypad = new HelmKeypad();
        for (HelmNavKeys.Key key : List.of(HelmNavKeys.AXIS_X, digit(1), digit(2), digit(0), digit(0),
                HelmNavKeys.AXIS_Y, digit(9), digit(6),
                HelmNavKeys.AXIS_Z, HelmNavKeys.SIGN, digit(3), digit(4), digit(0), digit(0))) {
            assertTrue(HelmNavKeys.applyKeypad(key.buttonId(), keypad), key.toString());
        }
        assertEquals(Optional.of(new WorldPoint(1200, 96, -3400)), keypad.waypoint());
        assertFalse(HelmNavKeys.applyKeypad(HelmNavKeys.MARK.buttonId(), keypad), "Mark needs the ship's position");
        assertFalse(HelmNavKeys.applyKeypad(HelmNavKeys.GO.buttonId(), keypad), "Go To is not a keypad key");
        assertTrue(HelmNavKeys.applyKeypad(HelmNavKeys.CLEAR.buttonId(), keypad));
        assertEquals(Optional.empty(), keypad.waypoint());
    }

    private static HelmNavKeys.Key digit(int value) {
        return HelmNavKeys.digits().get(value);
    }

    @Nested
    @DisplayName("the keypad buffer")
    class Keypad {

        @Test
        @DisplayName("negative: no waypoint until all three axes are entered")
        void needsAllThreeAxes() {
            HelmKeypad keypad = new HelmKeypad();
            keypad.digit(5);
            keypad.select(HelmKeypad.Y);
            keypad.digit(7);
            assertEquals(Optional.empty(), keypad.waypoint());
            keypad.select(HelmKeypad.Z);
            keypad.digit(0);
            assertEquals(Optional.of(new WorldPoint(5, 7, 0)), keypad.waypoint());
        }

        @Test
        @DisplayName("backspace drops the last digit, then the entry and its sign; eight digits is the most")
        void backspaceAndLength() {
            HelmKeypad keypad = new HelmKeypad();
            keypad.toggleSign();
            keypad.digit(4);
            keypad.digit(2);
            assertEquals(-42, keypad.value(HelmKeypad.X));
            keypad.backspace();
            assertEquals(-4, keypad.value(HelmKeypad.X));
            keypad.backspace();
            assertFalse(keypad.entered(HelmKeypad.X));
            assertEquals(0, keypad.value(HelmKeypad.X));
            assertFalse(HelmKeypad.negativeOf(keypad.flags(), HelmKeypad.X), "the sign goes with the entry");
            for (int press = 0; press < 12; press++) {
                keypad.digit(9);
            }
            assertEquals(99_999_999, keypad.value(HelmKeypad.X), "digits past the eighth are ignored");
        }

        @Test
        @DisplayName("negative: a waypoint past the world's edge is not a waypoint")
        void outOfWorldIsRefused() {
            HelmKeypad keypad = new HelmKeypad();
            for (int press = 0; press < 8; press++) {
                keypad.digit(9);
            }
            keypad.select(HelmKeypad.Y);
            keypad.digit(6);
            keypad.select(HelmKeypad.Z);
            keypad.digit(0);
            assertTrue(keypad.entered(HelmKeypad.X));
            assertEquals(Optional.empty(), keypad.waypoint(), "99,999,999 is past the 30,000,000 world border");
        }

        @Test
        @DisplayName("Mark Here enters the ship's own position, rounded to whole blocks")
        void markEntersThePosition() {
            HelmKeypad keypad = new HelmKeypad();
            keypad.mark(new WorldPoint(-12.6, 80.4, 3.5));
            assertEquals(Optional.of(new WorldPoint(-13, 80, 4)), keypad.waypoint());
        }

        @Test
        @DisplayName("the flags word carries the selected axis, each sign and each entry to the client")
        void flagsRoundTrip() {
            HelmKeypad keypad = new HelmKeypad();
            keypad.select(HelmKeypad.Y);
            keypad.toggleSign();
            keypad.select(HelmKeypad.Z);
            keypad.digit(3);
            int flags = HelmStatusWords.overTheWire(keypad.flags());
            assertEquals(HelmKeypad.Z, HelmKeypad.selectedOf(flags));
            assertTrue(HelmKeypad.negativeOf(flags, HelmKeypad.Y));
            assertFalse(HelmKeypad.negativeOf(flags, HelmKeypad.Z));
            assertFalse(HelmKeypad.enteredOf(flags, HelmKeypad.X));
            assertFalse(HelmKeypad.enteredOf(flags, HelmKeypad.Y), "a sign alone is not an entry");
            assertTrue(HelmKeypad.enteredOf(flags, HelmKeypad.Z));
            keypad.clear();
            assertEquals(0, keypad.flags(), "Clear empties every axis and goes back to X");
        }
    }
}
