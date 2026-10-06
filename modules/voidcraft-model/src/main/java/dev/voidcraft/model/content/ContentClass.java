package dev.voidcraft.model.content;

/**
 * What kind of content object something is (ADR-0109).
 *
 * <p>The class decides how an object is placed and, in later slices, how it is realized and what it
 * does. It never decides authority: the server owns every object whatever its class.
 *
 * <p><b>Append-only.</b> Later slices add classes with the code that realizes them; a constant
 * nothing produces is a placeholder, and ADR-0025 removed one for exactly that reason. The same goes
 * for a property of a class that nothing reads: slice 2 adds whether a class is block-built when it
 * has a reader, because a block-built object is confined to the build slab ({@link SlabBand}).
 */
public enum ContentClass {

    /** A rock. Block-built when it is near, so it is confined to the dimension's build slab. */
    ASTEROID
}
