package dev.voidcraft.model.component;

/**
 * A component's remaining and maximum integrity.
 *
 * <p>This is per-component physical condition, not a ship-wide health number. {@code current} is
 * allowed to be zero — a destroyed or fully spent component still occupies its cell until it is
 * removed — and is never allowed above {@code maximum}. {@code maximum} is at least one so a
 * type cannot declare a component that can never exist in a healthy state.
 *
 * @param current remaining integrity, between zero and {@code maximum} inclusive
 * @param maximum the component's intact integrity, at least one
 */
public record ComponentHealth(int current, int maximum) {

    public ComponentHealth {
        if (maximum < 1) {
            throw new IllegalArgumentException("component health maximum must be at least 1, got " + maximum);
        }
        if (current < 0 || current > maximum) {
            throw new IllegalArgumentException(
                    "component health current " + current + " is outside 0.." + maximum);
        }
    }

    /**
     * Whether any integrity remains.
     *
     * @return true when {@code current} is greater than zero
     */
    public boolean isIntact() {
        return current > 0;
    }

    /**
     * This health with a new remaining value, still bounded by the same maximum.
     *
     * @param nextCurrent the new remaining integrity
     * @return the updated health
     */
    public ComponentHealth withCurrent(int nextCurrent) {
        return new ComponentHealth(nextCurrent, maximum);
    }
}
