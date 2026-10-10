package dev.voidcraft.bootstrap.space;

import java.util.Objects;

/**
 * Says a failing realization once until it works again (review m1, m-g). The activation pass runs every five ticks and
 * a held object's tickets are renewed every twenty, so a pass or a renewal that keeps throwing is followed by ticks
 * that do not; a flag cleared by any tick that did not throw would report it again at every pass, with its stack
 * trace, for as long as it lasted. This clears only when everything that threw (the passes, each object's
 * renewals) has itself worked since, which the activation manager says.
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
     * @param stillFailing whether something that threw (the last activation pass, a held object's ticket renewal)
     *     has not worked since
     */
    void afterTick(RuntimeException failure, boolean stillFailing) {
        if (failure != null) {
            if (!failing) {
                failing = true;
                sink.failed(failure);
            }
            return;
        }
        if (failing && !stillFailing) {
            failing = false;
            sink.recovered();
        }
    }
}
