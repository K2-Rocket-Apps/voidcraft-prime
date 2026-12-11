package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.domain.collision.ContactAuthorizations;
import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.model.collision.ContactAuthorization;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The one way server systems outside the collision runtime grant an authorized soft contact (Issue #664, B6): scenario
 * and spawn pads, drydock clamps, hangar bays, tractor DOCK and match staging. Each call is the smallest hook its
 * system needs; none changes how that system works.
 *
 * <p>Server thread only, like the episode book it writes to. Nothing a client sends and no command a player can run
 * reaches it: every caller is a server system acting on its own state. When collisions are off this run (no book),
 * every call does nothing, which can only leave a contact classified as an impact by A2 (and released as
 * {@code GATE_OFF}), never protect one.
 */
public final class SoftContactGrants {

    /**
     * How long a pad or clamp grant lasts at most after the release, ticks (30 s): she lands well within it, and it
     * ends sooner once she is seen clear of everything (lifted off).
     */
    public static final long SUPPORT_TICKS = 600;
    /** How long a controlled-approach grant lasts after its last refresh, ticks: a refreshed grant, not a standing one. */
    public static final long CONTROLLED_TICKS = 40;

    private static volatile Supplier<Optional<ContactEpisodeBook>> book = Optional::empty;
    private static volatile LongSupplier tick = () -> 0;

    private SoftContactGrants() { }

    /**
     * @param books this run's book, when collisions are on
     * @param ticks the simulation tick
     */
    public static void install(Supplier<Optional<ContactEpisodeBook>> books, LongSupplier ticks) {
        book = Objects.requireNonNull(books, "books");
        tick = Objects.requireNonNull(ticks, "ticks");
    }

    private static Optional<ContactAuthorizations> grants() {
        return book.get().map(ContactEpisodeBook::authorizations);
    }

    /**
     * A ship let go onto her pad, pylons or clamps: the world under her, at {@link ContactAuthorizations#SUPPORT_TOLERANCE}.
     *
     * @param ship the ship
     * @param cause {@code SPAWN_PAD} or {@code DRYDOCK}
     */
    public static void supported(ShipKey ship, ContactAuthorization.Cause cause) {
        requireKind(cause, ContactAuthorization.Kind.SUPPORTED);
        grants().ifPresent(g -> g.grant(ship, new ContactAuthorizations.World(), cause,
                ContactAuthorizations.SUPPORT_TOLERANCE, tick.getAsLong(), SUPPORT_TICKS));
    }

    /**
     * A ship created, launched, staged or moved in place: any body, at {@link ContactAuthorizations#RECOVERY_TOLERANCE},
     * until she is seen settled.
     *
     * @param ship the ship
     * @param cause a recovery cause
     */
    public static void recovery(ShipKey ship, ContactAuthorization.Cause cause) {
        requireKind(cause, ContactAuthorization.Kind.RECOVERY);
        grants().ifPresent(g -> g.recover(ship, cause, tick.getAsLong()));
    }

    /**
     * A craft launched from her carrier's bay: recovery against the carrier only.
     *
     * @param craft the launched ship
     * @param carrier her carrier
     */
    public static void launched(ShipKey craft, ShipKey carrier) {
        if (craft.equals(carrier)) {
            return;
        }
        grants().ifPresent(g -> g.grant(craft, new ContactAuthorizations.Ship(carrier),
                ContactAuthorization.Cause.BAY_LAUNCH, ContactAuthorizations.RECOVERY_TOLERANCE, tick.getAsLong(),
                ContactAuthorizations.MAX_RECOVERY_TICKS));
    }

    /**
     * A controlled approach between two ships (a bay recovering or boarding her craft, a tractor in DOCK), refreshed
     * while it lasts, at {@link ContactAuthorizations#CONTROLLED_TOLERANCE}.
     *
     * @param ship one ship
     * @param other the other
     * @param cause {@code BAY_RECOVERY} or {@code TRACTOR_DOCK}
     */
    public static void controlled(ShipKey ship, ShipKey other, ContactAuthorization.Cause cause) {
        requireKind(cause, ContactAuthorization.Kind.CONTROLLED);
        if (ship.equals(other)) {
            return;
        }
        grants().ifPresent(g -> g.grant(ship, new ContactAuthorizations.Ship(other), cause,
                ContactAuthorizations.CONTROLLED_TOLERANCE, tick.getAsLong(), CONTROLLED_TICKS));
    }

    /** How long a tractor DOCK grant lasts at most without a further transition, ticks (ten minutes). */
    public static final long DOCK_TICKS = 12_000;

    /**
     * A committed tractor transition: a link in DOCK grants a controlled approach between the emitter's ship and her
     * target; leaving DOCK or ending ends it. TOW grants nothing: a towed ship striking her tug is an impact.
     *
     * @param event the transition
     */
    public static void onTractorEvent(dev.voidcraft.domain.tractor.TractorLinkHook.Event event) {
        if (event.target().isEmpty() || event.target().get().equals(event.source())) {
            return;
        }
        ShipKey source = event.source();
        ShipKey target = event.target().get();
        boolean docking = event.mode() == dev.voidcraft.model.tractor.TractorMode.DOCK
                && (event.kind() == dev.voidcraft.domain.tractor.TractorLinkHook.Kind.LATCHED
                || event.kind() == dev.voidcraft.domain.tractor.TractorLinkHook.Kind.MODE_CHANGED);
        grants().ifPresent(g -> {
            if (docking) {
                g.grant(source, new ContactAuthorizations.Ship(target), ContactAuthorization.Cause.TRACTOR_DOCK,
                        ContactAuthorizations.CONTROLLED_TOLERANCE, tick.getAsLong(), DOCK_TICKS);
            } else {
                // Only this link's target: another emitter docking another ship keeps her grant.
                g.revoke(source, ContactAuthorization.Cause.TRACTOR_DOCK, new ContactAuthorizations.Ship(target));
            }
        });
    }

    /**
     * End a ship's grants of one cause (a clamp released, a bay cleared).
     *
     * @param ship the ship
     * @param cause the cause
     */
    public static void end(ShipKey ship, ContactAuthorization.Cause cause) {
        grants().ifPresent(g -> g.revoke(ship, cause));
    }

    /**
     * Match staging, countdown, reset or despawn: every open episode of the ship ends with an explicit terminal state,
     * and what she settles onto next is recovery.
     *
     * @param ship the ship
     */
    public static void matchStaged(ShipKey ship) {
        book.get().ifPresent(b -> {
            b.forget(ship, tick.getAsLong());
            b.authorizations().recover(ship, ContactAuthorization.Cause.MATCH_STAGING, tick.getAsLong());
        });
    }

    private static void requireKind(ContactAuthorization.Cause cause, ContactAuthorization.Kind kind) {
        if (cause.kind() != kind) {
            throw new IllegalArgumentException(cause + " does not grant " + kind);
        }
    }
}
