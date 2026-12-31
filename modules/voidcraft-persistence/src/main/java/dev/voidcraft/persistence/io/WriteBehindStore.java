package dev.voidcraft.persistence.io;

/**
 * A store whose writes are made on a thread of its own ({@link WriteBehind}): flushed at world saves, closed at stop.
 */
public interface WriteBehindStore extends AutoCloseable {

    /**
     * Writes everything waiting and waits for it.
     *
     * @param timeoutMillis the longest it waits
     * @return whether nothing is left to write
     */
    boolean flush(long timeoutMillis);

    /** @return how many ships' last write failed and waits to be tried again */
    int failing();

    /** Writes what waits and stops the thread; later writes are made where they are asked for. */
    @Override
    void close();
}
