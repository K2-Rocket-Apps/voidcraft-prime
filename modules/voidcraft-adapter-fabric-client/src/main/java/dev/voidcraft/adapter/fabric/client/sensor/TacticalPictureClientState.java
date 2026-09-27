package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-thread store of the one bridge tactical picture this player is currently shown (ADR-0066):
 * the Tactical seat's picture for the ship whose screens the player stands near, keyed by that ship's
 * engine id so a screen on another hull never draws it.
 *
 * <p>Its lock tracker is fed only from {@link #accept}, like the seat's own
 * ({@link ScienceClientState}), and raises no cue: the lock tone belongs to the operator at the
 * console, not to every screen on the bridge.
 */
public final class TacticalPictureClientState {

    private static long engineShipId;
    private static Optional<TacticalPictureProjection> current = Optional.empty();
    private static final LockTracker LOCKS = new LockTracker(LockCueSink.NONE);
    private static long tick;
    private static long receivedAt;

    private TacticalPictureClientState() {
    }

    /**
     * Accepts a picture, or a clear, for one ship.
     *
     * @param ship the ship's engine id
     * @param picture the picture, empty to clear
     */
    public static void accept(long ship, Optional<TacticalPictureProjection> picture) {
        Objects.requireNonNull(picture, "picture");
        if (picture.isEmpty()) {
            if (ship == 0L || ship == engineShipId) {
                reset();
            }
            return;
        }
        if (ship != engineShipId) {
            LOCKS.reset();
        }
        engineShipId = ship;
        current = picture;
        receivedAt = tick;
        LOCKS.accept(ScienceHudPresentation.lockRowsOf(picture.get().picture()), tick,
                token -> tierOf(picture.get(), token));
    }

    private static Optional<ScanTier> tierOf(TacticalPictureProjection picture, ContactToken token) {
        for (ContactProjection contact : picture.picture().knowledge().contacts()) {
            if (contact.token().equals(token)) {
                return Optional.of(contact.tier());
            }
        }
        return Optional.empty();
    }

    /**
     * The picture shown on one ship's screens.
     *
     * @param ship the engine id of the ship a screen is on
     * @return that ship's picture, empty when this player is not shown one for it
     */
    public static Optional<TacticalPictureProjection> pictureFor(long ship) {
        return ship == engineShipId ? current : Optional.empty();
    }

    /** @return the lock tracker the picture's rings are drawn from */
    public static LockTracker locks() {
        return LOCKS;
    }

    /** @return client ticks since the current picture arrived, saturating */
    public static int ticksSincePicture() {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, tick - receivedAt));
    }

    /** @return the client tick the lock animation runs on */
    public static long tick() {
        return tick;
    }

    /**
     * Advances the clock and the lock animation. Called once per client tick.
     *
     * @param config the viewer's accessibility settings
     */
    public static void advanceTick(AccessibilityConfig config) {
        tick++;
        LOCKS.advance(tick, config);
    }

    public static void reset() {
        engineShipId = 0L;
        current = Optional.empty();
        LOCKS.reset();
    }
}
