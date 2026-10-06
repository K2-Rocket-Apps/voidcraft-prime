package dev.voidcraft.model.content;

/**
 * The hash that decides where every procedural object is (ADR-0109 D2, D4): placement generation G1.
 *
 * <p>An object's existence, position, radius and seed are separate <i>streams</i> of one slot's
 * hash. They are independent of one another and of density, which is what makes a density change add
 * or remove objects without moving or renaming a survivor.
 *
 * <p><b>This class is pinned.</b> {@code ContentRandomTest} asserts exact outputs. Changing the
 * algorithm re-places every object in every world, so a change is a new
 * {@link ObjectGeneration}, never an edit here.
 */
public final class ContentRandom {

    /** The stream that decides whether a slot holds an object. */
    public static final int EXISTS = 0;

    /** The stream for an object's {@code x} within its cell. */
    public static final int X = 1;

    /** The stream for an object's {@code z} within its cell. */
    public static final int Z = 2;

    /** The stream for an object's {@code y} within the slab. */
    public static final int Y = 3;

    /** The stream for an object's radius. */
    public static final int RADIUS = 4;

    /** The stream for an object's own seed, from which later slices derive its shape. */
    public static final int SEED = 5;

    private ContentRandom() {
    }

    /**
     * SplitMix64's finaliser.
     *
     * @param value any input
     * @return a well-mixed 64-bit value
     */
    public static long mix(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * One draw for one slot.
     *
     * @param spaceSeed the world's pinned space seed
     * @param generation the placement generation
     * @param salt the distribution's salt
     * @param cx the cell's index on the x axis
     * @param cz the cell's index on the z axis
     * @param slot the slot within the cell
     * @param stream which draw this is: {@link #EXISTS}, {@link #X}, {@link #Z}, {@link #Y},
     *     {@link #RADIUS} or {@link #SEED}
     * @return the 64-bit draw
     */
    public static long hash(long spaceSeed, int generation, long salt, int cx, int cz, int slot, int stream) {
        long h = mix(spaceSeed ^ ((long) generation << 56));
        h = mix(h ^ salt);
        h = mix(h ^ (((long) cx << 32) | (cz & 0xFFFFFFFFL)));
        return mix(h ^ (((long) slot << 8) | (stream & 0xFFL)));
    }

    /**
     * 64-bit FNV-1a over a string's UTF-8 bytes: a digest that is the same on every JVM and a good
     * deal harder to collide than {@link String#hashCode}'s 32 bits. It seeds curated objects and
     * folds keys into a catalog's fingerprint.
     *
     * @param value any string
     * @return its FNV-1a hash
     */
    public static long fnv1a(String value) {
        long hash = 0xCBF29CE484222325L;
        for (byte b : value.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            hash = (hash ^ (b & 0xFFL)) * 0x100000001B3L;
        }
        return hash;
    }

    /**
     * A draw as a number in {@code [0, 1)}, from the top 53 bits.
     *
     * @param hash a draw from {@link #hash}
     * @return the value, never 1
     */
    public static double unit(long hash) {
        return (hash >>> 11) * 0x1.0p-53;
    }
}
