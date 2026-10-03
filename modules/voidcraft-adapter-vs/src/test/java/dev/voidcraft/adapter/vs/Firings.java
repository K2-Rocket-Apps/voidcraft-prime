package dev.voidcraft.adapter.vs;

import java.util.function.LongSupplier;

/** The adapter's physics-callback firing count, as a test holds it still. */
final class Firings {

    private Firings() {
    }

    /**
     * @param count what the count reads
     * @return a count that always reads that
     */
    static LongSupplier at(long count) {
        return () -> count;
    }
}
