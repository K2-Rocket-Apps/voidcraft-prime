package dev.voidcraft.contract.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.List;
import java.util.Objects;

/**
 * One observer's Issue #161 alert picture of one ship: the ship-level state and the highest-priority
 * alerts this observer may see, already aggregated, routed and redacted on the server.
 *
 * <p>Three scopes, decided server-side from the observer's seat and {@code StationPermissions}:
 *
 * <ul>
 *   <li>{@link Scope#STATION} — a seated operator: the alerts relevant to a domain the seat's role
 *       is granted, each with its own-ship subject, and the kinds announced to everyone aboard,
 *       without one.
 *   <li>{@link Scope#OVERVIEW} — a seat granted {@code COMMAND} (the Captain): every alert, and the
 *       subject only where the seat is also relevant to it. Context without the detail each station
 *       holds, which is VISION's "without bypassing station authority".
 *   <li>{@link Scope#HUD} — a player aboard and not seated: only the kinds announced to everyone
 *       aboard, never a subject, and the ship level the console alert lights already show.
 * </ul>
 *
 * @param available whether this observer may see this ship's alerts at all
 * @param stateVersion the per-observer transport version; zero when unavailable
 * @param scope which of the three scopes this was projected under
 * @param shipLevel the ship-wide level; for {@link Scope#HUD}, only what the bridge lights show
 * @param entries at most {@link #MAX_ENTRIES} alerts, in priority order
 * @param rolledUp how many further alerts this observer is routed that did not fit
 */
public record ShipAlertProjection(
        boolean available,
        long stateVersion,
        Scope scope,
        AlertLevel shipLevel,
        List<ShipAlertEntry> entries,
        int rolledUp) {

    /**
     * The most alerts one projection carries.
     *
     * <p>Eight: twice the HUD's display cap, so a client can drop what expires locally before the
     * next delivery and still have the next alert in hand, and a hard wire bound independent of how
     * much is going wrong.
     */
    public static final int MAX_ENTRIES = 8;

    public ShipAlertProjection {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(shipLevel, "shipLevel");
        entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
        if (entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("alert projection must not exceed " + MAX_ENTRIES + " entries");
        }
        if (stateVersion < 0L || rolledUp < 0) {
            throw new IllegalArgumentException("alert projection counters must not be negative");
        }
        for (ShipAlertEntry entry : entries) {
            Objects.requireNonNull(entry, "entry");
            if (scope == Scope.HUD && entry.subject().isPresent()) {
                throw new IllegalArgumentException("a HUD-scope alert never names a subject");
            }
            // ADR-0068: the ship level is the condition, which only held conditions set; an event row
            // (a torpedo inbound, a lock lost) keeps its own severity and may read above it.
            if (entry.held() && entry.level().compareTo(shipLevel) > 0) {
                throw new IllegalArgumentException("a held condition cannot be worse than the ship level");
            }
        }
        if (!available && (stateVersion != 0L || shipLevel != AlertLevel.NOMINAL || !entries.isEmpty()
                || rolledUp != 0)) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /** @return the projection a non-crew observer receives, which never reaches a wire */
    public static ShipAlertProjection omitted() {
        return new ShipAlertProjection(false, 0L, Scope.HUD, AlertLevel.NOMINAL, List.of(), 0);
    }

    /**
     * This projection stamped with the transport version it is delivered as.
     *
     * @param version positive, monotonic per observer and ship
     * @return the stamped projection
     */
    public ShipAlertProjection withStateVersion(long version) {
        if (!available) {
            throw new IllegalStateException("an omitted projection is never delivered");
        }
        if (version <= 0L) {
            throw new IllegalArgumentException("delivered state version must be positive");
        }
        return new ShipAlertProjection(true, version, scope, shipLevel, entries, rolledUp);
    }

    /** Which disclosure tier a projection was built under. */
    public enum Scope {

        /** Aboard, not seated: announced kinds and counts, never subjects. */
        HUD,

        /** A seated operator: relevant kinds with subjects, announced kinds without. */
        STATION,

        /** A seat granted COMMAND: every kind, subjects only where otherwise relevant. */
        OVERVIEW
    }
}
