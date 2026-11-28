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
 * #CAPITAL}, and two classes above capital, {@link #SUPERCAPITAL} and {@link #STRATEGIC} (ADR-0174).
 * {@link #STANDARD} is exactly what every component was before classes existed, and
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
    CAPITAL(2, 250, "capital"),

    /**
     * Supercapital equipment (Issue: five-class expansion, ADR-0174): a major step above capital, for the
     * largest warships. Appended after {@link #CAPITAL} so every ordinal an older wire carries keeps its meaning.
     */
    SUPERCAPITAL(3, 600, "supercapital"),

    /** Strategic equipment (ADR-0174): the highest class, for flagships. Appended last. */
    STRATEGIC(4, 1500, "strategic");

    private static final Set<ComponentGrade> ONLY_STANDARD =
            Collections.unmodifiableSet(EnumSet.of(STANDARD));
    private static final Set<ComponentGrade> ALL =
            Collections.unmodifiableSet(EnumSet.allOf(ComponentGrade.class));
    private static final Set<ComponentGrade> THROUGH_CAPITAL =
            Collections.unmodifiableSet(EnumSet.of(LIGHT, STANDARD, CAPITAL));

    private final int wireCode;
    private final int maxHealth;
    private final String blockSuffix;

    ComponentGrade(int wireCode, int maxHealth, String blockSuffix) {
        this.wireCode = wireCode;
        this.maxHealth = maxHealth;
        this.blockSuffix = blockSuffix;
    }

    /**
     * The stable persisted and replicated code: STANDARD 0, LIGHT 1, CAPITAL 2, SUPERCAPITAL 3, STRATEGIC 4.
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
     * The lower-case word a block id and a lang key use for this class: {@code light}, {@code standard},
     * {@code capital}, {@code supercapital} or {@code strategic}.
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
     * The class a graded block's id path names by its suffix ({@code GradedBlocks.variant}'s rule): {@code _light},
     * {@code _capital}, {@code _supercapital} or {@code _strategic}, and STANDARD for a path with none of them.
     *
     * <p>The one place a path's suffix is read as a class (ADR-0174 D3), so no caller tests suffixes itself. A
     * path is matched by its whole final {@code _word}, so {@code _supercapital} is never read as capital.
     *
     * @param path a block id's path
     * @return the class it names
     */
    public static ComponentGrade ofVariantPath(String path) {
        int underscore = path.lastIndexOf('_');
        if (underscore >= 0) {
            String word = path.substring(underscore + 1);
            for (ComponentGrade grade : values()) {
                if (grade != STANDARD && grade.blockSuffix.equals(word)) {
                    return grade;
                }
            }
        }
        return STANDARD;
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
     * Every grade, all five (ADR-0174).
     *
     * <p>A family that declares this is built in every class and has registered blocks, tuning and assets for
     * each. A family built only in the original three declares {@link #throughCapital()} instead, so adding a
     * class can never widen a family by accident (ADR-0174 D2).
     *
     * @return an unmodifiable set of all five
     */
    public static Set<ComponentGrade> all() {
        return ALL;
    }

    /**
     * {@code LIGHT}, {@code STANDARD} and {@code CAPITAL}: the original three classes of Issue #271.
     *
     * @return an unmodifiable set
     */
    public static Set<ComponentGrade> throughCapital() {
        return THROUGH_CAPITAL;
    }

    /**
     * This class's place in size order: 1 light, 2 standard, 3 capital, 4 supercapital, 5 strategic.
     *
     * <p>The only way to compare sizes. {@link #ordinal()} happens to agree today, but it is a declaration
     * position, not a size, and no code may rely on it (ADR-0174 D1).
     *
     * @return the rank, 1 to 5
     */
    public int sizeRank() {
        return switch (this) {
            case LIGHT -> 1;
            case STANDARD -> 2;
            case CAPITAL -> 3;
            case SUPERCAPITAL -> 4;
            case STRATEGIC -> 5;
        };
    }

    /**
     * Whether this class is at least as large as {@code other}.
     *
     * @param other the class to compare against
     * @return {@code sizeRank() >= other.sizeRank()}
     */
    public boolean atLeast(ComponentGrade other) {
        return sizeRank() >= other.sizeRank();
    }

    /**
     * Whether this is one of the two classes above capital (ADR-0174).
     *
     * @return true for {@link #SUPERCAPITAL} and {@link #STRATEGIC}
     */
    public boolean aboveCapital() {
        return sizeRank() > CAPITAL.sizeRank();
    }

    /**
     * {@code STANDARD} and {@code CAPITAL}: the original set for equipment too large for a light hull.
     *
     * @return an unmodifiable set
     */
    public static Set<ComponentGrade> standardAndCapital() {
        return Collections.unmodifiableSet(EnumSet.of(STANDARD, CAPITAL));
    }

    /**
     * Every class from {@code STANDARD} up: the set for equipment too large for a light hull that is built in
     * the classes above capital as well (ADR-0174).
     *
     * @return an unmodifiable set of four
     */
    public static Set<ComponentGrade> standardAndAbove() {
        return Collections.unmodifiableSet(EnumSet.of(STANDARD, CAPITAL, SUPERCAPITAL, STRATEGIC));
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
