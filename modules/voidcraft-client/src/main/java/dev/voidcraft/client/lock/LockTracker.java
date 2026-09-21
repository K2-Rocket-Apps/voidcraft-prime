package dev.voidcraft.client.lock;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The client's memory of the locks the server has published: what each one looked like a moment ago
 * so it can be animated between, and when a transition is worth a sound.
 *
 * <p><b>The tracker cannot advance a lock.</b> There are two entry points and they are kept apart on
 * purpose. {@link #accept} takes a published report and is the only thing that changes what a lock
 * <em>is</em>: its state, its cause, its published quality and progress, and whether a cue is
 * raised. {@link #advance} runs every client tick and moves only the displayed numbers towards the
 * published ones, so it cannot change a state, cannot raise a cue, and cannot run ahead of the
 * server — a displayed value only ever closes on its target. A lock that says {@code ACQUIRING} at
 * full progress stays {@code ACQUIRING} until a report says otherwise, however long the client
 * waits.
 *
 * <p><b>What it remembers</b> is a published value and never a prediction: the last state it saw
 * per contact, so a change can be recognised, and the cause that broke a lock, which the wire
 * carries for a single tick — see {@link LockIndicatorPresentation#readoutOf}.
 *
 * <p><b>Cues are raised last.</b> {@link #accept} finishes updating every lock and commits the whole
 * report before it tells the {@link LockCueSink} anything, so a sink that looks back at the tracker
 * sees the complete picture. A sink that throws does not tear the tracker or cost the crew the cues
 * after it: every cue is still delivered, and the first failure is rethrown once they have been.
 *
 * <p>Bounded by {@link LockProjection#MAXIMUM_PER_OBSERVER}, the most a report can carry.
 * {@link #advance} and the track accessors allocate nothing, so they are safe every frame;
 * {@link #accept} allocates per report, which is per change and not per frame.
 *
 * <p>Client-thread confined and engine-agnostic.
 */
public final class LockTracker {

    private static final long NEVER = Long.MIN_VALUE;

    private final LockCueSink cues;
    private final List<Track> tracks = new ArrayList<>(LockProjection.MAXIMUM_PER_OBSERVER);

    /** One cue waiting for the report that raised it to finish committing. */
    private record Pending(LockCue cue, ContactToken contact) {
    }

    /**
     * Creates a tracker.
     *
     * @param cues where the acquired and lost cues go
     */
    public LockTracker(LockCueSink cues) {
        this.cues = Objects.requireNonNull(cues, "cues");
    }

    /**
     * Takes a newly published report of this seat's locks, with no knowledge of how deeply their
     * contacts have been scanned.
     *
     * @param rows the seat's own locks, in the order the server published them
     * @param tick the client tick the report arrived on
     * @see #accept(List, long, Function)
     */
    public void accept(List<LockRow> rows, long tick) {
        accept(rows, tick, token -> Optional.empty());
    }

    /**
     * Takes a newly published report of this seat's locks.
     *
     * <p>A contact seen for the first time is adopted silently: a lock already held when the client
     * first hears of it is not an acquisition. A contact missing from the report is dropped, also
     * silently, because a release cannot be told from a loss once the lock has left the wire.
     *
     * @param rows the seat's own locks, in the order the server published them
     * @param tick the client tick the report arrived on
     * @param tiers the seat's own scan tier on each contact, from the same report, when it has one
     * @throws RuntimeException the first failure of the cue sink, after every cue was delivered
     */
    public void accept(List<LockRow> rows, long tick, Function<ContactToken, Optional<ScanTier>> tiers) {
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(tiers, "tiers");
        List<Track> next = new ArrayList<>(Math.min(rows.size(), LockProjection.MAXIMUM_PER_OBSERVER));
        List<Pending> pending = new ArrayList<>(2);
        for (LockRow row : rows) {
            if (next.size() == LockProjection.MAXIMUM_PER_OBSERVER) {
                break;
            }
            Optional<ScanTier> tier = tiers.apply(row.contact());
            Track track = take(row.contact());
            if (track == null) {
                next.add(new Track(row, tier));
            } else {
                track.update(row, tick, tier, pending);
                next.add(track);
            }
        }
        tracks.clear();
        tracks.addAll(next);
        dispatch(pending);
    }

    /**
     * Moves every displayed value one tick towards its published one.
     *
     * <p>Changes nothing about what any lock is. Call once per client tick.
     *
     * @param tick the client tick
     * @param config the viewer's accessibility settings
     */
    public void advance(long tick, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        boolean still = config.motionReduced();
        for (int i = 0; i < tracks.size(); i++) {
            tracks.get(i).advance(tick, still);
        }
    }

    /** Forgets every lock, silently: leaving a game is not losing a lock. */
    public void reset() {
        tracks.clear();
    }

    /**
     * How many locks are tracked.
     *
     * @return at most {@link LockProjection#MAXIMUM_PER_OBSERVER}
     */
    public int size() {
        return tracks.size();
    }

    /**
     * One lock, in the order the server published them.
     *
     * @param index {@code 0} until {@link #size()}
     * @return the live track; do not hold it across a report
     */
    public Track track(int index) {
        return tracks.get(index);
    }

    private Track take(ContactToken contact) {
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).readout.contact().equals(contact)) {
                return tracks.remove(i);
            }
        }
        return null;
    }

    private void dispatch(List<Pending> pending) {
        RuntimeException failure = null;
        for (Pending cue : pending) {
            try {
                cues.raise(cue.cue(), cue.contact());
            } catch (RuntimeException failed) {
                if (failure == null) {
                    failure = failed;
                } else {
                    failure.addSuppressed(failed);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /** One lock: its published readout, and the animation values that lag behind it. */
    public static final class Track {

        private Readout readout;
        private LockState state;
        private LockCause lossCause;
        private double targetProgress;
        private double targetQuality;
        private double shownProgress;
        private double shownQuality;
        private double settle;
        private double lossFade;
        private long settleStart = NEVER;
        private long lossStart = NEVER;
        private Object renderCache;

        private Track(LockRow row, Optional<ScanTier> tier) {
            this.state = row.state();
            this.lossCause = row.state() == LockState.BROKEN && LockIndicatorPresentation.isLossCause(row.cause())
                    ? row.cause()
                    : null;
            this.targetProgress = row.progressPermille() / 1000.0;
            this.targetQuality = row.qualityPermille() / 1000.0;
            this.shownProgress = targetProgress;
            this.shownQuality = targetQuality;
            this.readout = LockIndicatorPresentation.readoutOf(row, Optional.ofNullable(lossCause), tier);
        }

        private void update(LockRow row, long tick, Optional<ScanTier> tier, List<Pending> pending) {
            LockState previous = state;
            state = row.state();
            targetProgress = row.progressPermille() / 1000.0;
            targetQuality = row.qualityPermille() / 1000.0;

            if (state == LockState.BROKEN) {
                if (LockIndicatorPresentation.isLossCause(row.cause())) {
                    lossCause = row.cause();
                }
            } else {
                lossCause = null;
            }

            boolean acquired = previous == LockState.ACQUIRING && state == LockState.LOCKED;
            // A deliberate release is retained and reported exactly like a real loss except for its
            // cause, so it is excluded here by name rather than by re-deriving CauseKind: the crew
            // let go on purpose and did not lose anything (Issue #182).
            boolean lost = previous.guiding() && state == LockState.BROKEN
                    && row.cause() != LockCause.UNDESIGNATED;
            settleStart = acquired ? tick : (state == LockState.LOCKED ? settleStart : NEVER);
            lossStart = lost ? tick : (state == LockState.BROKEN ? lossStart : NEVER);

            // An equal readout keeps the very same instance, which is what lets a surface's cache,
            // keyed on that instance, survive the report that arrives every tick with nothing new.
            Readout decided = LockIndicatorPresentation.readoutOf(row, Optional.ofNullable(lossCause), tier);
            if (!decided.equals(readout)) {
                readout = decided;
                renderCache = null;
            }

            // Recorded, not raised: the tracker has not committed the whole report yet.
            if (acquired) {
                pending.add(new Pending(LockCue.LOCK_ACQUIRED, row.contact()));
            }
            if (lost) {
                pending.add(new Pending(LockCue.LOCK_LOST, row.contact()));
            }
        }

        private void advance(long tick, boolean still) {
            if (still) {
                shownProgress = targetProgress;
                shownQuality = targetQuality;
                settle = 0.0;
                lossFade = 0.0;
                return;
            }
            shownProgress = LockMotion.approach(shownProgress, targetProgress);
            shownQuality = LockMotion.approach(shownQuality, targetQuality);
            settle = settleStart == NEVER ? 0.0 : LockMotion.remaining(tick - settleStart, LockMotion.SETTLE_TICKS);
            lossFade = lossStart == NEVER ? 0.0 : LockMotion.remaining(tick - lossStart, LockMotion.LOSS_FADE_TICKS);
        }

        /**
         * What the server last published for this lock, decided for display.
         *
         * @return the readout; unchanged by {@link LockTracker#advance}, and the same instance for as
         *     long as reports keep saying the same thing
         */
        public Readout readout() {
            return readout;
        }

        /**
         * Whatever a surface built from {@link #readout()} and chose to keep, so it is not rebuilt
         * every frame. Opaque here on purpose: this module names no engine type, and what is worth
         * caching — formatted text, in practice — is the surface's own.
         *
         * @return the cached value, or null when nothing has been kept since the published lock
         *     last changed
         */
        public Object renderCache() {
            return renderCache;
        }

        /**
         * Keeps a value built from {@link #readout()}. It is dropped, and must be rebuilt, whenever
         * a report changes the readout; an equal report and every {@link LockTracker#advance} leave
         * it alone.
         *
         * @param cache the value to keep
         */
        public void renderCache(Object cache) {
            this.renderCache = cache;
        }

        /**
         * The acquisition arc as drawn, easing towards the published progress.
         *
         * @return progress in {@code [0, 1]}, never ahead of the published value
         */
        public double shownProgress() {
            return shownProgress;
        }

        /**
         * The quality meter as drawn, easing towards the published quality. The number beside it
         * comes from {@link Readout#qualityPercent()} and is never eased.
         *
         * @return quality in {@code [0, 1]}
         */
        public double shownQuality() {
            return shownQuality;
        }

        /**
         * The brief emphasis after this lock was acquired.
         *
         * @return one when acquired, falling to zero over {@link LockMotion#SETTLE_TICKS}; always
         *     zero for a viewer with reduced motion
         */
        public double settle() {
            return settle;
        }

        /**
         * The emphasis on this lock having been lost.
         *
         * @return one when lost, falling to zero over {@link LockMotion#LOSS_FADE_TICKS}; always
         *     zero for a viewer with reduced motion
         */
        public double lossFade() {
            return lossFade;
        }
    }
}
