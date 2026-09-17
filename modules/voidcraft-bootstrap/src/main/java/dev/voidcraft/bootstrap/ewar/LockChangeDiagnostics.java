package dev.voidcraft.bootstrap.ewar;

import dev.voidcraft.domain.lock.LockChangeEvent;
import dev.voidcraft.domain.lock.LockEventHook;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where a committed lock change goes on the server.
 *
 * <p>Every lock transition already reaches the crew that owns it, through the cause on their own
 * lock projection. What had no consumer at all was the server's side of the same record: the one
 * place an operator can ask why a ship's fire control keeps dropping its target, and the only place
 * the target's identity appears beside the reason.
 *
 * <p>So this is the lock equivalent of {@code StationCommandDiagnostics}, and it follows that
 * class's rule exactly: quiet by default, because a fleet action would otherwise write a line per
 * seat per transition into a server log nobody asked to fill, and raised to {@code INFO} by the
 * same {@code -Dvoidcraft.bridgeDiagnostics=true} flag that already exists for the console chain a
 * confused operator is most likely to be chasing when they reach for this.
 *
 * <p>It names the target ship, which is why it is a server log and not a packet. Nothing here
 * reaches a client.
 */
public final class LockChangeDiagnostics implements LockEventHook {

    private static final Logger LOGGER = LoggerFactory.getLogger(LockChangeDiagnostics.class);
    private static final String DIAGNOSTICS_PROPERTY = "voidcraft.bridgeDiagnostics";

    private final Consumer<String> sink;
    private final boolean verbose;

    /** A hook logging through this class's own logger, at the level the diagnostics flag selects. */
    public LockChangeDiagnostics() {
        this(Boolean.getBoolean(DIAGNOSTICS_PROPERTY));
    }

    /**
     * @param verbose true to report at {@code INFO}, false to report at {@code DEBUG}
     */
    public LockChangeDiagnostics(boolean verbose) {
        this(verbose, verbose ? LOGGER::info : LOGGER::debug);
    }

    /**
     * @param verbose whether changes are reported at all by default
     * @param sink where a formatted line goes, so a test can read what an operator would see
     */
    public LockChangeDiagnostics(boolean verbose, Consumer<String> sink) {
        this.verbose = verbose;
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    @Override
    public void onLockChanged(LockChangeEvent event) {
        Objects.requireNonNull(event, "event");
        if (!verbose && !LOGGER.isDebugEnabled()) {
            // Formatting a line nobody will read is the cost this check exists to avoid; a fleet
            // action moves a lock for every seat on every hull, several times a second.
            return;
        }
        sink.accept(describe(event));
    }

    /**
     * One line describing a committed change, in the order an operator asks the questions: which
     * seat, on what, what happened, why, and what the lock is worth now.
     *
     * @param event the committed change
     * @return the line
     */
    public static String describe(LockChangeEvent event) {
        Objects.requireNonNull(event, "event");
        return String.format(
                Locale.ROOT,
                "lock seat=%d target=%d contact=%d %s->%s cause=%s quality=%d jam=%s tick=%d",
                event.observer().value(),
                event.target().value(),
                event.contact().value(),
                event.from(),
                event.to(),
                event.cause(),
                event.deliveredQualityPermille(),
                event.interference(),
                event.at().tick());
    }
}
