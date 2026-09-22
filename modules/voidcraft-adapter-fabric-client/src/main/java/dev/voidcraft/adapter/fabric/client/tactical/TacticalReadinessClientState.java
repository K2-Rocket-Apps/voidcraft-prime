package dev.voidcraft.adapter.fabric.client.tactical;

import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-thread store of the armament report this client's own Tactical seat has been sent, per
 * rendered ship.
 *
 * <p>It computes nothing: every field it holds was decided by the server's projector. A console
 * that finds nothing here draws the armament sections as not reporting, never as an unarmed hull —
 * absence of a report is absence of knowledge, not a report of absence.
 */
public final class TacticalReadinessClientState {

    private static final Map<Long, TacticalReadinessProjection> SHIPS = new LinkedHashMap<>();

    private TacticalReadinessClientState() {
    }

    /**
     * Holds the newest report for one ship.
     *
     * @param shipId the rendered ship id
     * @param report the arriving report
     */
    public static void accept(long shipId, TacticalReadinessProjection report) {
        SHIPS.put(shipId, Objects.requireNonNull(report, "report"));
    }

    /**
     * Forgets one ship's report, on an entitlement removal.
     *
     * @param shipId the rendered ship id
     */
    public static void clear(long shipId) {
        SHIPS.remove(shipId);
    }

    /**
     * What this client currently holds for one ship.
     *
     * @param shipId the rendered ship id
     * @return the report, empty when none has been received
     */
    public static Optional<TacticalReadinessProjection> report(long shipId) {
        return Optional.ofNullable(SHIPS.get(shipId));
    }

    /** Forgets every ship, on connect and on disconnect. */
    public static void reset() {
        SHIPS.clear();
    }
}
