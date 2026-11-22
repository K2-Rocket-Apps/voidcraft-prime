package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The Helm console's throttle, autopilot, navigation-target and keypad keys (Issue #283, ADR-0077).
 *
 * <p>The same arrangement as {@link HelmManeuvers}: each key is a label and the menu-button id it
 * sends, named once here so the screen and the block entity cannot disagree. Every id is a signed
 * byte (vanilla's {@code ServerboundContainerButtonClickPacket} writes one), so all of them are
 * below 128. They share the range 20..47 with Tactical's overcharge and fire ids, which is harmless:
 * a console dispatches a press by its own role before it reads the id, exactly as Helm's attitude
 * keys already share 80..83 with Tactical's weapon slots.
 */
public final class HelmNavKeys {

    /** Throttle −10 %, −1 %, +1 %, +10 %: ids 20..23. */
    public static final int THROTTLE_BASE = 20;
    /** Autopilot off, id 24. */
    public static final int AUTOPILOT_OFF = 24;
    /** Autopilot hold position, id 25. */
    public static final int AUTOPILOT_HOLD = 25;
    /** Autopilot go to the keypad's waypoint (Engage), id 26. */
    public static final int AUTOPILOT_GOTO = 26;
    /** Autopilot approach the Helm target, id 27. */
    public static final int AUTOPILOT_APPROACH = 27;
    /** Autopilot follow the Helm target, id 28. */
    public static final int AUTOPILOT_FOLLOW = 28;
    /** Select the seat's next navigable contact, id 29. */
    public static final int TARGET_NEXT = 29;
    /** Clear the seat's navigation target, id 30. */
    public static final int TARGET_CLEAR = 30;
    /** Keypad axis X, Y, Z: ids 31..33. */
    public static final int KEYPAD_AXIS_BASE = 31;
    /** Keypad sign, id 34. */
    public static final int KEYPAD_SIGN = 34;
    /** Keypad clear, id 35. */
    public static final int KEYPAD_CLEAR = 35;
    /** Keypad backspace, id 36. */
    public static final int KEYPAD_BACKSPACE = 36;
    /** Keypad Mark Here: the ship's own position into all three axes, id 37. */
    public static final int KEYPAD_MARK = 37;
    /** Keypad digits 0..9: ids 38..47. */
    public static final int KEYPAD_DIGIT_BASE = 38;
    /** Autopilot cruise: keep going ahead on her heading and height (ADR-0091), id 48. */
    public static final int AUTOPILOT_CRUISE = 48;
    /**
     * The throttle slider: set the lever outright to 0 %, 5 %, ... 100 %, ids 49..69 (task #35). A drag
     * along the throttle bar sends the one id its release lands on.
     */
    public static final int THROTTLE_SET_BASE = 49;
    /** How many steps the slider has above 0 %: 20 steps of 5 %. */
    public static final int THROTTLE_SET_STEPS = 20;
    /**
     * The power distribution's pips (task #35, ADR-0098): set one family to 2..8 pips, the server rebalancing the
     * other two, ids 84..104 — engines, then shields, then weapons, seven ids each.
     */
    public static final int POWER_SET_BASE = 84;
    /** Every family back to its balanced four pips, id 122. */
    public static final int POWER_BALANCE = 122;
    /** FINE HOVER: toggle Up and Down between full power and the 10 m/s hover (ADR-0064 Amendment 1), id 123. */
    public static final int VERTICAL_MODE = 123;
    private static final int POWER_PIP_SETTINGS =
            PowerDistribution.MAX_PIPS - PowerDistribution.MIN_PIPS + 1;

    /** The throttle steps, in thousandths, in the order of their ids. */
    private static final int[] THROTTLE_STEPS = {-100, -10, 10, 100};

    private HelmNavKeys() {
    }

    /**
     * One key: the label it wears and the id it sends.
     *
     * @param translationKey the label's lang key
     * @param buttonId the id
     */
    public record Key(String translationKey, int buttonId) {
    }

    /** −10 % throttle. */
    public static final Key THROTTLE_DOWN_TEN = new Key("voidcraft.helm.throttle.down_ten", THROTTLE_BASE);
    /** −1 % throttle. */
    public static final Key THROTTLE_DOWN_ONE = new Key("voidcraft.helm.throttle.down_one", THROTTLE_BASE + 1);
    /** +1 % throttle. */
    public static final Key THROTTLE_UP_ONE = new Key("voidcraft.helm.throttle.up_one", THROTTLE_BASE + 2);
    /** +10 % throttle. */
    public static final Key THROTTLE_UP_TEN = new Key("voidcraft.helm.throttle.up_ten", THROTTLE_BASE + 3);
    /** Toggle FINE HOVER. */
    public static final Key FINE_HOVER = new Key("voidcraft.helm.fine_hover", VERTICAL_MODE);
    /** Autopilot off. */
    public static final Key OFF = new Key("voidcraft.helm.autopilot.key.off", AUTOPILOT_OFF);
    /** Autopilot hold. */
    public static final Key HOLD = new Key("voidcraft.helm.autopilot.key.hold", AUTOPILOT_HOLD);
    /** Engage the keypad's waypoint. */
    public static final Key GO = new Key("voidcraft.helm.autopilot.key.goto", AUTOPILOT_GOTO);
    /** Approach the Helm target. */
    public static final Key APPROACH = new Key("voidcraft.helm.autopilot.key.approach", AUTOPILOT_APPROACH);
    /** Follow the Helm target. */
    public static final Key FOLLOW = new Key("voidcraft.helm.autopilot.key.follow", AUTOPILOT_FOLLOW);
    /** Cruise: keep going ahead. */
    public static final Key CRUISE = new Key("voidcraft.helm.autopilot.key.cruise", AUTOPILOT_CRUISE);
    /** Next contact. */
    public static final Key NEXT_TARGET = new Key("voidcraft.helm.target.key.next", TARGET_NEXT);
    /** Clear the target. */
    public static final Key CLEAR_TARGET = new Key("voidcraft.helm.target.key.clear", TARGET_CLEAR);
    /** Axis X. */
    public static final Key AXIS_X = new Key("voidcraft.helm.keypad.x", KEYPAD_AXIS_BASE);
    /** Axis Y. */
    public static final Key AXIS_Y = new Key("voidcraft.helm.keypad.y", KEYPAD_AXIS_BASE + 1);
    /** Axis Z. */
    public static final Key AXIS_Z = new Key("voidcraft.helm.keypad.z", KEYPAD_AXIS_BASE + 2);
    /** Sign. */
    public static final Key SIGN = new Key("voidcraft.helm.keypad.sign", KEYPAD_SIGN);
    /** Clear the keypad. */
    public static final Key CLEAR = new Key("voidcraft.helm.keypad.clear", KEYPAD_CLEAR);
    /** Backspace. */
    public static final Key BACKSPACE = new Key("voidcraft.helm.keypad.backspace", KEYPAD_BACKSPACE);
    /** Mark Here. */
    public static final Key MARK = new Key("voidcraft.helm.keypad.mark", KEYPAD_MARK);

    /**
     * The digit keys, 0 to 9.
     *
     * @return ten keys, index = digit
     */
    public static List<Key> digits() {
        return List.of(
                digit(0), digit(1), digit(2), digit(3), digit(4),
                digit(5), digit(6), digit(7), digit(8), digit(9));
    }

    private static Key digit(int value) {
        return new Key("voidcraft.helm.keypad.digit_" + value, KEYPAD_DIGIT_BASE + value);
    }

    /**
     * Every key this class defines, for tests that check each has a label and a unique id.
     *
     * @return the keys
     */
    public static List<Key> all() {
        List<Key> keys = new java.util.ArrayList<>(List.of(
                THROTTLE_DOWN_TEN, THROTTLE_DOWN_ONE, THROTTLE_UP_ONE, THROTTLE_UP_TEN,
                OFF, HOLD, GO, APPROACH, FOLLOW, CRUISE, NEXT_TARGET, CLEAR_TARGET,
                AXIS_X, AXIS_Y, AXIS_Z, SIGN, CLEAR, BACKSPACE, MARK));
        keys.addAll(digits());
        return List.copyOf(keys);
    }

    /**
     * The throttle step a key moves the lever by.
     *
     * @param buttonId the id
     * @return the step in thousandths, empty when the id is not a throttle key
     */
    public static OptionalInt throttleStep(int buttonId) {
        int offset = buttonId - THROTTLE_BASE;
        return offset >= 0 && offset < THROTTLE_STEPS.length
                ? OptionalInt.of(THROTTLE_STEPS[offset])
                : OptionalInt.empty();
    }

    /**
     * The throttle a slider id sets the lever to.
     *
     * @param buttonId the id
     * @return the lever in thousandths, 0 to 1000, empty when the id is not a slider id
     */
    public static OptionalInt throttleSet(int buttonId) {
        int offset = buttonId - THROTTLE_SET_BASE;
        return offset >= 0 && offset <= THROTTLE_SET_STEPS
                ? OptionalInt.of(offset * 1000 / THROTTLE_SET_STEPS)
                : OptionalInt.empty();
    }

    /**
     * The slider id nearest a lever setting.
     *
     * @param permille the setting, clamped to 0..1000
     * @return the id that sets the nearest 5 %
     */
    public static int throttleSetId(int permille) {
        int clamped = Math.max(0, Math.min(1000, permille));
        return THROTTLE_SET_BASE + Math.round(clamped * THROTTLE_SET_STEPS / 1000f);
    }

    /**
     * The family and pips a power id sets.
     *
     * @param buttonId the id
     * @return the family and its new pips, empty when the id is not a power id (BALANCE is {@link #POWER_BALANCE})
     */
    public static Optional<PowerSetting> powerSet(int buttonId) {
        int offset = buttonId - POWER_SET_BASE;
        if (offset < 0 || offset >= PowerFamily.values().length * POWER_PIP_SETTINGS) {
            return Optional.empty();
        }
        return Optional.of(new PowerSetting(PowerFamily.values()[offset / POWER_PIP_SETTINGS],
                PowerDistribution.MIN_PIPS + offset % POWER_PIP_SETTINGS));
    }

    /**
     * The id that sets a family to a number of pips.
     *
     * @param family the family
     * @param pips its pips, pinned to 2..8
     * @return the id
     */
    public static int powerSetId(PowerFamily family, int pips) {
        int clamped = Math.max(PowerDistribution.MIN_PIPS, Math.min(PowerDistribution.MAX_PIPS, pips));
        return POWER_SET_BASE + family.ordinal() * POWER_PIP_SETTINGS + clamped - PowerDistribution.MIN_PIPS;
    }

    /**
     * One power key's meaning: a family moved to a number of pips.
     *
     * @param family the family
     * @param pips its new pips
     */
    public record PowerSetting(PowerFamily family, int pips) {
    }

    /**
     * The order an autopilot key sends, other than Engage, which needs the keypad.
     *
     * @param buttonId the id
     * @return the order, empty when the id is not one of Off, Hold, Approach, Follow or Cruise
     */
    public static Optional<AutopilotOrder> fixedOrder(int buttonId) {
        return switch (buttonId) {
            case AUTOPILOT_OFF -> Optional.of(AutopilotOrder.OFF);
            case AUTOPILOT_HOLD -> Optional.of(AutopilotOrder.HOLD);
            case AUTOPILOT_APPROACH -> Optional.of(AutopilotOrder.approach(AutopilotOrder.DEFAULT_STANDOFF_METRES));
            case AUTOPILOT_FOLLOW -> Optional.of(AutopilotOrder.follow(AutopilotOrder.DEFAULT_STANDOFF_METRES));
            case AUTOPILOT_CRUISE -> Optional.of(AutopilotOrder.CRUISE);
            default -> Optional.empty();
        };
    }

    /**
     * Applies a keypad key to a keypad.
     *
     * @param buttonId the id
     * @param keypad the console's keypad
     * @return true when the id was a keypad key (Mark Here excepted: it needs the ship's position)
     */
    public static boolean applyKeypad(int buttonId, HelmKeypad keypad) {
        int axis = buttonId - KEYPAD_AXIS_BASE;
        if (axis >= 0 && axis < 3) {
            keypad.select(axis);
            return true;
        }
        int digit = buttonId - KEYPAD_DIGIT_BASE;
        if (digit >= 0 && digit < 10) {
            keypad.digit(digit);
            return true;
        }
        switch (buttonId) {
            case KEYPAD_SIGN -> keypad.toggleSign();
            case KEYPAD_CLEAR -> keypad.clear();
            case KEYPAD_BACKSPACE -> keypad.backspace();
            default -> {
                return false;
            }
        }
        return true;
    }
}
