package dev.voidcraft.replication.alert;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.station.CommandDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Routes one ship's live alerts to one observer: Issue #161's station relevance and disclosure rule.
 *
 * <p>Relevance is read from the seat's granted {@link CommandDomain}s — which the entitlement rule
 * takes from {@code StationPermissions}, the server's own role table — against each kind's declared
 * domains ({@link ShipAlertKind#domains()}). There is no second routing table: a role an add-on
 * mints and grants {@code POWER} receives exactly what Engineering does.
 *
 * <p>Three tiers, and the widest is decided by what the deck already shows
 * ({@link ShipAlertKind#visibility()}):
 *
 * <ul>
 *   <li><b>Relevant</b> — a seat receives every alert whose kind shares a domain with its role, with
 *       its subject. Engineering does not receive {@link ShipAlertKind#TARGET_LOCK_LOST}; Tactical
 *       does not receive {@link ShipAlertKind#COOLANT_LOW}.
 *   <li><b>Announced</b> — every seat, and every player aboard and not seated, also receives the
 *       {@link ShipAlertKind.Visibility#ANNOUNCED} kinds — a shield hit or collapse, a breach, point
 *       defense firing — without a subject, because a shield flash, missing hull and tracers are
 *       already visible from the deck. A seat is never shown less than a passenger.
 *   <li><b>Overview</b> — a seat granted {@code COMMAND} (the Captain) receives every alert, and the
 *       subject only where it is also relevant.
 * </ul>
 *
 * <p>The ship level is ADR-0068's ship condition, the same for every scope: it is what the console
 * alert lights show everyone aboard, what the bridge readout shows every seat, and it is derived
 * from state rather than from events, so a torpedo inbound or a lock lost is a row with its own
 * severity and never moves it. A player aboard and not seated therefore reads the level the lights
 * already show them — and, as before, none of the causes behind a seat.
 */
public final class ShipAlertProjector {

    /**
     * Projects one ship's live alerts for one observer.
     *
     * @param view the ship's live alerts, already aggregated
     * @param observer who is asking, and under what seat
     * @param now the projecting tick, for remaining lifetimes
     * @return the projection, before a transport version is stamped on it
     */
    public ShipAlertProjection project(ShipAlertView view, Observer observer, long now) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(observer, "observer");
        ShipAlertProjection.Scope scope = observer.scope();
        List<ShipAlertEntry> routed = new ArrayList<>();
        int rolledUp = 0;
        for (ShipAlert alert : view.alerts()) {
            if (alert.ticksRemaining(now) == 0L) {
                continue;
            }
            ShipAlertKind.Visibility visibility = alert.kind().visibility();
            boolean relevant = scope != ShipAlertProjection.Scope.HUD && relevant(alert.kind(), observer.granted());
            boolean announced = visibility == ShipAlertKind.Visibility.ANNOUNCED;
            if (!relevant && !announced && scope != ShipAlertProjection.Scope.OVERVIEW) {
                continue;
            }
            ShipAlertEntry entry = entryOf(alert, now);
            if (!relevant) {
                entry = entry.withoutSubject();
            }
            if (routed.size() < ShipAlertProjection.MAX_ENTRIES) {
                routed.add(entry);
            } else {
                rolledUp++;
            }
        }
        return new ShipAlertProjection(true, 0L, scope, view.shipLevel(), routed, rolledUp);
    }

    /**
     * Whether a kind is relevant to a set of granted domains.
     *
     * @param kind the alert kind
     * @param granted the domains a seat's role is granted
     * @return true when they share at least one domain
     */
    public static boolean relevant(ShipAlertKind kind, Set<CommandDomain> granted) {
        for (CommandDomain domain : kind.domains()) {
            if (granted.contains(domain)) {
                return true;
            }
        }
        return false;
    }

    private static ShipAlertEntry entryOf(ShipAlert alert, long now) {
        int remaining = alert.held()
                ? 0
                : (int) Math.min(ShipAlertEntry.MAX_REMAINING_TICKS, alert.ticksRemaining(now));
        return new ShipAlertEntry(
                alert.kind(), alert.level(), alert.subject(), alert.count(), alert.held(), remaining);
    }

    /**
     * One observer and the scope derived for this ship.
     *
     * @param id the observer's actor id, positive
     * @param seated whether they hold an open station session on this ship
     * @param granted the domains their seat's role is granted; empty when not seated
     */
    public record Observer(long id, boolean seated, Set<CommandDomain> granted) {

        public Observer {
            granted = Set.copyOf(Objects.requireNonNull(granted, "granted"));
            if (id <= 0L) {
                throw new IllegalArgumentException("observer id must be positive");
            }
            if (!seated && !granted.isEmpty()) {
                throw new IllegalArgumentException("an unseated observer holds no domain");
            }
        }

        /** @return the disclosure tier this observer is projected under */
        public ShipAlertProjection.Scope scope() {
            if (!seated) {
                return ShipAlertProjection.Scope.HUD;
            }
            return granted.contains(CommandDomain.COMMAND)
                    ? ShipAlertProjection.Scope.OVERVIEW
                    : ShipAlertProjection.Scope.STATION;
        }
    }
}
