package dev.voidcraft.engine.body;

/** Whether a body is stepped. */
public enum Activity {
    /** It moves, or may move, and is stepped. */
    AWAKE,
    /** It lies still on something and is not stepped until something wakes it. */
    RESTING,
    /**
     * It flies through space untouched, with nobody near. It is not stepped: its place follows from place, speed and
     * time. Its path is tested ahead, so that it is awake again before anything can touch it.
     */
    COASTING
}
