package dev.voidcraft.model.component;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * The size class a component was built in: what a player sees as its <i>class</i> (Issue #271,
 * ADR-0070).
 *
 * <p>A grade is not a type. A light beam mount is still {@code voidcraft:weapon/beam_mount}: it
 * declares the same capabilities, carries the same extension, and every system finds it with the
 * same capability query. What the grade changes is the tuning that system looks up for it — less
 * output and fewer features for {@link #LIGHT}, scaled-up output and durability for {@link
 * #CAPITAL}. {@link #STANDARD} is exactly what every component was before classes existed, and
 * every block id that predates Issue #271 authors it.
 *
 * <p><b>Declaration order is size order, not wire order.</b> The persisted and replicated form is
 * {@link #wireCode()}, pinned by the codec's golden tests, and {@link #STANDARD} is wire code
 * {@code 0} so that the absent byte of an older save and an explicit standard byte mean the same
 * thing.
 */
public enum ComponentGrade {

    /** Small-hull equipment: less output, fewer features, less durable. */
    LIGHT(1, 60, "light"),

    /** The class every component had before Issue #271. */
    STANDARD(0, 100, "standard"),

    /** Capital-ship equipment: scaled-up output and much more durability. */
    CAPITAL(2, 250, "capital");

    private static final Set<ComponentGrade> ONLY_STANDARD =
            Collections.unmodifiableSet(EnumSet.of(STANDARD));
    private static final Set<ComponentGrade> ALL =
            Collections.unmodifiableSet(EnumSet.allOf(ComponentGrade.class));

    private final int wireCode;
    private final int maxHealth;
    private final String blockSuffix;

    ComponentGrade(int wireCode, int maxHealth, String blockSuffix) {
        this.wireCode = wireCode;
        this.maxHealth = maxHealth;
        this.blockSuffix = blockSuffix;
    }

    /**
     * The stable persisted and replicated code: STANDARD 0, LIGHT 1, CAPITAL 2.
     *
     * @return the code
     */
    public int wireCode() {
        return wireCode;
    }

    /**
     * The structural hit points a freshly placed component of this class starts with.
     *
     * <p>Standard is the {@code 100/100} every discovery rule authored before Issue #271.
     *
     * @return the maximum health
     */
    public int maxHealth() {
        return maxHealth;
    }

    /**
     * A freshly placed component's full health in this class.
     *
     * @return {@code maxHealth/maxHealth}
     */
    public ComponentHealth freshHealth() {
        return new ComponentHealth(maxHealth, maxHealth);
    }

    /**
     * The lower-case word a block id and a lang key use for this class, {@code light},
     * {@code standard} or {@code capital}.
     *
     * @return the word
     */
    public String id() {
        return blockSuffix;
    }

    /**
     * Decodes a persisted or replicated code.
     *
     * @param code the code
     * @return the grade, or empty for a code no build has ever written
     */
    public static Optional<ComponentGrade> fromWireCode(int code) {
        for (ComponentGrade grade : values()) {
            if (grade.wireCode == code) {
                return Optional.of(grade);
            }
        }
        return Optional.empty();
    }

    /**
     * The grade set every component type supports unless it says otherwise.
     *
     * @return an unmodifiable {@code {STANDARD}}
     */
    public static Set<ComponentGrade> standardOnly() {
        return ONLY_STANDARD;
    }

    /**
     * Every grade.
     *
     * @return an unmodifiable set of all three
     */
    public static Set<ComponentGrade> all() {
        return ALL;
    }

    /**
     * {@code STANDARD} and {@code CAPITAL}: the set for equipment too large for a light hull.
     *
     * @return an unmodifiable set
     */
    public static Set<ComponentGrade> standardAndCapital() {
        return Collections.unmodifiableSet(EnumSet.of(STANDARD, CAPITAL));
    }

    /**
     * Scales a standard integer rating by a class factor expressed in thousandths, rounding to
     * the nearest integer, never below {@code minimum}.
     *
     * @param standard the standard rating
     * @param permille the factor in thousandths
     * @param minimum the floor
     * @return the scaled rating
     */
    public static int scale(int standard, int permille, int minimum) {
        if (permille < 0) {
            throw new IllegalArgumentException("a class factor must not be negative, got " + permille);
        }
        long scaled = Math.round((double) standard * permille / 1000.0);
        return Math.toIntExact(Math.max(minimum, scaled));
    }
}
