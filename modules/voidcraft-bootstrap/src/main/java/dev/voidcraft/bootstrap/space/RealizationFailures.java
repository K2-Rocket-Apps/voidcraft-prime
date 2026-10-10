package dev.voidcraft.bootstrap.space;

import java.util.Objects;

/**
 * Says a failing realization once until it works again (review m1). The activation pass runs every five ticks, so
 * a pass that keeps throwing is followed by four ticks that do not; a flag cleared by any tick that did not throw
 * would report it again at every pass, with its stack trace, for as long as it lasted. This clears only when the
 * activation passes themselves work.
 *
 * <p>Thread ownership: the server game thread.
 */
final class RealizationFailures {

    /** Where the one report and the one recovery go. */
    interface Sink {

        /** @param failure what threw, the first time since it last worked */
        void failed(RuntimeException failure);

        /** Realization works again. */
        void recovered();
    }

    private final Sink sink;
    private boolean failing;

    RealizationFailures(Sink sink) {
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /**
     * One server tick of realization has run.
     *
     * @param failure what it threw, or null
     * @param passStillFailing whether the last activation pass threw and none has worked since
     */
    void afterTick(RuntimeException failure, boolean passStillFailing) {
        if (failure != null) {
            if (!failing) {
                failing = true;
                sink.failed(failure);
            }
            return;
        }
        if (failing && !passStillFailing) {
            failing = false;
            sink.recovered();
        }
    }
}
