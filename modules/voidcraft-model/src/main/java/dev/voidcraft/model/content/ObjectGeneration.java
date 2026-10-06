package dev.voidcraft.model.content;

/**
 * The version of the placement algorithm that produced a procedural object (ADR-0108 D2).
 *
 * <p>A generation is part of an object's identity: its key embeds it, and durable state is keyed by
 * the whole key. A later algorithm is a new generation with new keys, so state saved against an
 * object of one generation can never silently attach to a different object of another.
 *
 * <p>Generation 0 is not an algorithm. It marks a curated object, whose identity an author chose.
 */
public final class ObjectGeneration {

    /** The first placement algorithm: {@link ContentRandom}'s hash and the rules in ADR-0108 D4. */
    public static final int G1 = 1;

    /** The newest generation this build implements, and the one a new world is pinned to. */
    public static final int LATEST = G1;

    private ObjectGeneration() {
    }

    /**
     * @param generation a generation read from a save or a command
     * @return whether this build implements it
     */
    public static boolean isSupported(int generation) {
        return generation == G1;
    }
}
