package dev.voidcraft.client.alert;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The client's Issue #161 alert state: what the server last sent for each ship, and the display
 * policy — ordering, local expiry, and the per-surface display cap with its roll-up count.
 *
 * <p>Engine-agnostic: it names no Minecraft type, so the whole display policy is unit-tested with no
 * game running. It raises nothing of its own. Every row it can show arrived in a server projection;
 * the only things it decides are which of those rows are still live on this client's clock, in what
 * order they are shown, and how many fit. An event-raised alert the server said had {@code n} ticks
 * left is dropped {@code n} ticks after it arrived even if the next delivery is late, so a lost
 * packet can shorten an alert but never make one sticky.
 *
 * <p>Single-threaded: owned by the client thread.
 */
public final class ShipAlertBoard {

    /** The most alert rows the combat HUD shows at once. */
    public static final int HUD_DISPLAY_CAP = 4;

    /** The most alert rows a console's alert strip shows at once. */
    public static final int CONSOLE_DISPLAY_CAP = 3;

    /**
     * Ordering on the client: worst level, then the vocabulary's priority. The sort is stable, so
     * equal rows keep the order the server projected them in, which is its most-recent-first.
     */
    private static final Comparator<ShipAlertEntry> ORDER = Comparator
            .comparing(ShipAlertEntry::level, Comparator.reverseOrder())
            .thenComparing(ShipAlertEntry::kind);

    private final Map<Long, Received> ships = new LinkedHashMap<>();

    /**
     * Applies a projection only if it is newer than the one held for the same ship.
     *
     * @param shipId the rendered ship id
     * @param projection the arriving projection
     * @param clientTick the client tick it arrived on
     * @return whether it was applied
     */
    public boolean accept(long shipId, ShipAlertProjection projection, long clientTick) {
        Objects.requireNonNull(projection, "projection");
        if (!projection.available()) {
            throw new IllegalArgumentException("an omitted projection is never delivered");
        }
        Received current = ships.get(shipId);
        if (current != null && projection.stateVersion() <= current.projection().stateVersion()) {
            return false;
        }
        ships.put(shipId, new Received(projection, clientTick));
        return true;
    }

    /** Forgets one ship, on an entitlement removal. */
    public void clear(long shipId) {
        ships.remove(shipId);
    }

    /** Forgets every ship, on connect and disconnect. */
    public void reset() {
        ships.clear();
    }

    /**
     * What one surface shows for one ship at a client tick.
     *
     * @param shipId the rendered ship id
     * @param clientTick the current client tick
     * @param cap how many rows this surface has room for
     * @return the display, empty when no projection is held for the ship
     */
    public Optional<Display> display(long shipId, long clientTick, int cap) {
        if (cap < 1) {
            throw new IllegalArgumentException("a display shows at least one row");
        }
        Received received = ships.get(shipId);
        if (received == null) {
            return Optional.empty();
        }
        long elapsed = Math.max(0L, clientTick - received.arrivedTick());
        List<ShipAlertEntry> live = new ArrayList<>();
        for (ShipAlertEntry entry : received.projection().entries()) {
            if (entry.held() || elapsed < entry.remainingTicks()) {
                live.add(entry);
            }
        }
        live.sort(ORDER);
        List<ShipAlertEntry> shown = List.copyOf(live.subList(0, Math.min(cap, live.size())));
        int hidden = live.size() - shown.size() + received.projection().rolledUp();
        ShipAlertProjection projection = received.projection();
        return Optional.of(new Display(projection.scope(), projection.shipLevel(), shown, hidden));
    }

    /**
     * One surface's rows.
     *
     * @param scope the disclosure tier the server projected under
     * @param shipLevel the ship-wide level, which a surface always shows
     * @param rows the live alerts that fit, in display order
     * @param hidden live alerts this observer is routed that did not fit, including the server's
     *     roll-up
     */
    public record Display(
            ShipAlertProjection.Scope scope, AlertLevel shipLevel, List<ShipAlertEntry> rows, int hidden) {

        public Display {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(shipLevel, "shipLevel");
            rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
            if (hidden < 0) {
                throw new IllegalArgumentException("hidden count must not be negative");
            }
        }

        /** @return whether there is anything at all to draw */
        public boolean quiet() {
            return shipLevel == AlertLevel.NOMINAL && rows.isEmpty() && hidden == 0;
        }

        /**
         * Whether a kind is currently shown at or above a level, for cue edge detection.
         *
         * @param kind the kind
         * @return its shown level, empty when not shown
         */
        public Optional<AlertLevel> levelOf(ShipAlertKind kind) {
            for (ShipAlertEntry row : rows) {
                if (row.kind() == kind) {
                    return Optional.of(row.level());
                }
            }
            return Optional.empty();
        }
    }

    private record Received(ShipAlertProjection projection, long arrivedTick) {
    }
}
