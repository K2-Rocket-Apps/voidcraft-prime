package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-thread store of this player's own last-received Science picture, and of the lock tracker
 * and animation clock that picture drives.
 *
 * <p>The tracker is fed only from {@link #accept}, so it holds exactly the locks the server
 * published. {@link #advanceTick} moves the animation and nothing else: the tick clock is this
 * class's own, for the reason {@code ShieldImpactClientState}'s is — a world whose game time is
 * frozen must not freeze a readout that is only easing towards a number it already has.
 */
public final class ScienceClientState {

    private static Optional<ScienceProjection> current = Optional.empty();
    private static volatile LockCueSink cueSink = LockCueSink.NONE;
    private static final LockTracker LOCKS = new LockTracker((cue, contact) -> cueSink.raise(cue, contact));
    private static long tick;
    private static long receivedAt;

    private ScienceClientState() {
    }

    public static void accept(ScienceProjection report) {
        current = Optional.of(Objects.requireNonNull(report, "report"));
        receivedAt = tick;
        LOCKS.accept(ScienceHudPresentation.lockRowsOf(report), tick, token -> tierOf(report, token));
    }

    /**
     * How deeply this seat has scanned one contact, read from the same report the lock came in.
     * It is the observer's own knowledge, so using it to word a lock's reason discloses nothing.
     */
    private static Optional<ScanTier> tierOf(ScienceProjection report, ContactToken token) {
        for (ContactProjection contact : report.knowledge().contacts()) {
            if (contact.token().equals(token)) {
                return Optional.of(contact.tier());
            }
        }
        return Optional.empty();
    }

    public static Optional<ScienceProjection> current() {
        return current;
    }

    /**
     * How long the current report has been held: the part of a contact's age the report itself cannot
     * say, because its {@code ageTicks} were counted when the server built it (Issue #224).
     *
     * @return client ticks since the current report arrived, saturating
     */
    public static int ticksSinceReport() {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, tick - receivedAt));
    }

    /**
     * The locks this seat holds, as the indicator draws them.
     *
     * @return the live tracker
     */
    public static LockTracker locks() {
        return LOCKS;
    }

    /**
     * The client tick the lock animation runs on.
     *
     * @return ticks advanced since launch
     */
    public static long tick() {
        return tick;
    }

    /** Advances the clock and the lock animation. Called once per client tick. */
    public static void advanceTick() {
        advanceTick(AccessibilityHolder.get());
    }

    /**
     * Advances the clock and the lock animation under given settings.
     *
     * @param config the viewer's accessibility settings
     */
    public static void advanceTick(AccessibilityConfig config) {
        tick++;
        LOCKS.advance(tick, config);
    }

    /**
     * Registers where lock acquired and lock lost cues go: the audio hook.
     *
     * <p>Until something registers, both are silent. The combat audio pass registers the sink that
     * plays the samples.
     *
     * @param sink the receiver of {@link dev.voidcraft.client.lock.LockCue}s
     */
    public static void setLockCueSink(LockCueSink sink) {
        cueSink = Objects.requireNonNull(sink, "sink");
    }

    public static void reset() {
        current = Optional.empty();
        LOCKS.reset();
    }
}
