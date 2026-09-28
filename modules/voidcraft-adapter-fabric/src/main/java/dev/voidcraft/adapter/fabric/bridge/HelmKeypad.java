package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;

/**
 * The Helm console's waypoint keypad: three world coordinates typed a digit at a time (Issue #283).
 *
 * <p><b>It lives on the server, in the console.</b> A client reaches the server only by a
 * menu-button id, one signed byte, so a coordinate cannot be sent; each key is its own id and this
 * buffer — one per physical console, like a keypad's own display — is what the digits build up in.
 * It holds no ship state and decides nothing: Engage submits what it holds as an ordinary
 * {@code nav.set_autopilot} envelope, and the station pipeline decides whether the seat may.
 *
 * <p>An axis nobody has typed is empty, not zero, and a waypoint with an empty axis is not a
 * waypoint: pressing Engage with Z still blank is refused on the console rather than flown to
 * {@code z = 0}, the far side of the world from most ships. Mark Here fills all three.
 */
public final class HelmKeypad {

    /** The axes, in the order the console lists them. */
    public static final int X = 0;
    /** The vertical axis. */
    public static final int Y = 1;
    /** The third axis. */
    public static final int Z = 2;

    /** The most digits one axis takes: enough for the world border, not enough to overflow an int. */
    public static final int MAX_DIGITS = 8;

    private final int[] magnitude = new int[3];
    private final boolean[] negative = new boolean[3];
    private final boolean[] entered = new boolean[3];
    private int axis = X;

    /**
     * Makes one axis the one digits go to.
     *
     * @param selected {@link #X}, {@link #Y} or {@link #Z}
     */
    public void select(int selected) {
        if (selected < X || selected > Z) {
            throw new IllegalArgumentException("axis must be 0..2, got " + selected);
        }
        axis = selected;
    }

    /**
     * Appends a digit to the selected axis; a digit past {@link #MAX_DIGITS} is ignored.
     *
     * @param digit 0..9
     */
    public void digit(int digit) {
        if (digit < 0 || digit > 9) {
            throw new IllegalArgumentException("digit must be 0..9, got " + digit);
        }
        if (entered[axis] && String.valueOf(magnitude[axis]).length() >= MAX_DIGITS) {
            return;
        }
        magnitude[axis] = entered[axis] ? magnitude[axis] * 10 + digit : digit;
        entered[axis] = true;
    }

    /** Flips the selected axis's sign. */
    public void toggleSign() {
        negative[axis] = !negative[axis];
    }

    /** Deletes the selected axis's last digit; the last one empties the axis. */
    public void backspace() {
        if (!entered[axis]) {
            negative[axis] = false;
            return;
        }
        if (magnitude[axis] < 10) {
            magnitude[axis] = 0;
            entered[axis] = false;
            negative[axis] = false;
        } else {
            magnitude[axis] /= 10;
        }
    }

    /** Empties every axis and selects X. */
    public void clear() {
        for (int index = X; index <= Z; index++) {
            magnitude[index] = 0;
            negative[index] = false;
            entered[index] = false;
        }
        axis = X;
    }

    /**
     * Fills every axis from a world point, rounded to the metre: Mark Here.
     *
     * @param point the point, normally the ship's own position
     */
    public void mark(WorldPoint point) {
        set(X, point.x());
        set(Y, point.y());
        set(Z, point.z());
    }

    private void set(int index, double value) {
        long rounded = Math.round(value);
        long bounded = Math.max(-99_999_999L, Math.min(99_999_999L, rounded));
        magnitude[index] = (int) Math.abs(bounded);
        negative[index] = bounded < 0;
        entered[index] = true;
    }

    /**
     * The waypoint the keypad holds, if every axis has been entered and it lies in the world.
     *
     * @return the point, empty while any axis is blank or it is outside what an order accepts
     */
    public Optional<WorldPoint> waypoint() {
        if (!entered[X] || !entered[Y] || !entered[Z]) {
            return Optional.empty();
        }
        WorldPoint point = new WorldPoint(value(X), value(Y), value(Z));
        try {
            AutopilotOrder.goTo(point);
            return Optional.of(point);
        } catch (IllegalArgumentException outOfWorld) {
            return Optional.empty();
        }
    }

    /**
     * One axis's signed value; zero while it is blank.
     *
     * @param index the axis
     * @return the value
     */
    public int value(int index) {
        return negative[index] ? -magnitude[index] : magnitude[index];
    }

    /**
     * Whether one axis has been entered.
     *
     * @param index the axis
     * @return true once a digit or a mark has filled it
     */
    public boolean entered(int index) {
        return entered[index];
    }

    /** @return the axis digits go to */
    public int selected() {
        return axis;
    }

    /**
     * The flags word the console's menu carries: bits 0–1 the selected axis, bits 2–4 each axis's
     * sign, bits 5–7 whether each axis has been entered.
     *
     * @return the word, in {@code [0, 255]}
     */
    public int flags() {
        int flags = axis;
        for (int index = X; index <= Z; index++) {
            if (negative[index]) {
                flags |= 1 << (2 + index);
            }
            if (entered[index]) {
                flags |= 1 << (5 + index);
            }
        }
        return flags;
    }

    /**
     * Decodes {@link #flags()}'s selected axis.
     *
     * @param flags the word
     * @return the axis
     */
    public static int selectedOf(int flags) {
        return Math.min(Z, flags & 0x3);
    }

    /**
     * Decodes {@link #flags()}'s sign bit for one axis.
     *
     * @param flags the word
     * @param index the axis
     * @return true when that axis is negative
     */
    public static boolean negativeOf(int flags, int index) {
        return (flags & (1 << (2 + index))) != 0;
    }

    /**
     * Decodes {@link #flags()}'s entered bit for one axis.
     *
     * @param flags the word
     * @param index the axis
     * @return true when that axis has been entered
     */
    public static boolean enteredOf(int flags, int index) {
        return (flags & (1 << (5 + index))) != 0;
    }
}
