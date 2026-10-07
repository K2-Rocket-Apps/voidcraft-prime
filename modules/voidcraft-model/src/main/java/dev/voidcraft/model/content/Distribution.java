package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One content type placed in one region at one density (ADR-0109 D4).
 *
 * <p>A distribution's key is also the prefix of every object it places, which is why its path is
 * capped: {@code <path>/g<generation>/<cx>.<cz>.<slot>} must stay inside the wire's 64-character key
 * part even for the most extreme cell. The salt separates two distributions in one region so their
 * objects do not share a pattern.
 *
 * @param key the distribution's identity and its objects' key prefix
 * @param region the region it places objects in
 * @param type the type it places
 * @param densityMilli expected objects per cell, in thousandths: 500 is one object per two cells
 * @param slots how many positions a cell offers, each holding at most one object
 * @param salt separates this distribution's draws from every other's
 */
public record Distribution(
        CelestialKey key,
        CelestialKey region,
        CelestialKey type,
        int densityMilli,
        int slots,
        long salt) {

    /** A cell is a 512 m square column across the whole slab. */
    public static final int CELL_METRES = 512;

    /** The thinnest density a distribution may have: one object per thousand cells. */
    public static final int MIN_DENSITY_MILLI = 1;

    /** The densest: four expected objects per cell. */
    public static final int MAX_DENSITY_MILLI = 4_000;

    /** The most slots a cell may offer. */
    public static final int MAX_SLOTS = 8;

    /** The longest key path a distribution may have, so a generated key stays under 64 characters. */
    public static final int MAX_PATH_CHARS = 24;

    private static final Pattern GENERATED_PATH = Pattern.compile(".+/g\\d+/-?\\d+\\.-?\\d+\\.\\d+");

    /**
     * Whether a key path has the shape of a generated object's, {@code <distribution>/g<n>/<cx>.<cz>.<slot>}.
     * Such a path is reserved: nothing else may be given one, or two sky entries could share a key.
     *
     * @param path a key's path
     * @return true when it has the generated shape
     */
    public static boolean isGeneratedPath(String path) {
        return GENERATED_PATH.matcher(path).matches();
    }

    public Distribution {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(type, "type");
        if (key.path().length() > MAX_PATH_CHARS) {
            throw new IllegalArgumentException(
                    "distribution path must be at most " + MAX_PATH_CHARS + " characters, got " + key.path());
        }
        if (slots < 1 || slots > MAX_SLOTS) {
            throw new IllegalArgumentException("slots must be in [1, " + MAX_SLOTS + "], got " + slots);
        }
        if (densityMilli < MIN_DENSITY_MILLI || densityMilli > MAX_DENSITY_MILLI) {
            throw new IllegalArgumentException("densityMilli must be in [" + MIN_DENSITY_MILLI + ", "
                    + MAX_DENSITY_MILLI + "], got " + densityMilli);
        }
        if (densityMilli > slots * 1_000) {
            throw new IllegalArgumentException("densityMilli " + densityMilli + " needs more than "
                    + slots + " slots: a slot holds at most one object");
        }
    }
}
