package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What each seat was last told, kept for the ship computer's read tools (ADR-0136 D5).
 *
 * <p>The replication hooks hand every per-observer projection they deliver to this tap as well, so a read tool answers
 * from exactly the record the player's own console or HUD was sent — built by the same role-scoped projector, gated
 * by the same entitlement — and can say nothing that console was not told. It is keyed by observer id (a player's
 * physical seat's id is their actor id) and holds at most one record of each kind per observer, so it costs one map
 * write per delivery and is emptied when the player leaves.
 */
public final class SeatProjections {

    /**
     * One record and the ship it was about.
     *
     * @param ship the ship it describes
     * @param value the record
     * @param <T> its type
     */
    public record Seen<T>(ShipKey ship, T value) {

        public Seen {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(value, "value");
        }
    }

    private final Map<Long, Seen<BridgeReadoutProjection>> readouts = new HashMap<>();
    private final Map<Long, Seen<TacticalReadinessProjection>> readiness = new HashMap<>();
    private final Map<Long, Seen<ShipSystemsProjection>> systems = new HashMap<>();
    private final Map<Long, Seen<ShipAlertProjection>> alerts = new HashMap<>();
    private final Map<Long, ScienceProjection> science = new HashMap<>();
    private final Map<Long, Seen<FireResultProjection>> fireResults = new HashMap<>();

    /** @param observer the observer @param ship the ship @param value what was delivered */
    public void readout(long observer, ShipKey ship, BridgeReadoutProjection value) {
        readouts.put(observer, new Seen<>(ship, value));
    }

    /** @param observer the observer @param ship the ship @param value what was delivered */
    public void readiness(long observer, ShipKey ship, TacticalReadinessProjection value) {
        readiness.put(observer, new Seen<>(ship, value));
    }

    /** @param observer the observer @param ship the ship @param value what was delivered */
    public void systems(long observer, ShipKey ship, ShipSystemsProjection value) {
        systems.put(observer, new Seen<>(ship, value));
    }

    /** @param observer the observer @param ship the ship @param value what was delivered */
    public void alerts(long observer, ShipKey ship, ShipAlertProjection value) {
        alerts.put(observer, new Seen<>(ship, value));
    }

    /** @param observer the observer @param value the seat's own contact picture */
    public void science(long observer, ScienceProjection value) {
        science.put(observer, Objects.requireNonNull(value, "value"));
    }

    /** @param observer the observer @param ship the ship @param value what was delivered */
    public void fireResults(long observer, ShipKey ship, FireResultProjection value) {
        fireResults.put(observer, new Seen<>(ship, value));
    }

    /**
     * A channel cleared one observer's record.
     *
     * @param observer the observer
     * @param kind which record
     */
    public void clear(long observer, Kind kind) {
        switch (kind) {
            case READOUT -> readouts.remove(observer);
            case READINESS -> readiness.remove(observer);
            case SYSTEMS -> systems.remove(observer);
            case ALERTS -> alerts.remove(observer);
            case SCIENCE -> science.remove(observer);
            case FIRE_RESULTS -> fireResults.remove(observer);
        }
    }

    /** Which record. */
    public enum Kind {
        READOUT, READINESS, SYSTEMS, ALERTS, SCIENCE, FIRE_RESULTS
    }

    /** @param observer the observer @param ship the ship @return its last readout about that ship */
    public Optional<BridgeReadoutProjection> readout(long observer, ShipKey ship) {
        return on(readouts.get(observer), ship);
    }

    /** @param observer the observer @param ship the ship @return its last readiness report about that ship */
    public Optional<TacticalReadinessProjection> readiness(long observer, ShipKey ship) {
        return on(readiness.get(observer), ship);
    }

    /** @param observer the observer @param ship the ship @return its last systems display about that ship */
    public Optional<ShipSystemsProjection> systems(long observer, ShipKey ship) {
        return on(systems.get(observer), ship);
    }

    /** @param observer the observer @param ship the ship @return its last alert projection about that ship */
    public Optional<ShipAlertProjection> alerts(long observer, ShipKey ship) {
        return on(alerts.get(observer), ship);
    }

    /** @param observer the observer @return its own contact picture */
    public Optional<ScienceProjection> science(long observer) {
        return Optional.ofNullable(science.get(observer));
    }

    /** @param observer the observer @param ship the ship @return its last fire results about that ship */
    public Optional<FireResultProjection> fireResults(long observer, ShipKey ship) {
        return on(fireResults.get(observer), ship);
    }

    /**
     * Forgets everything kept for an observer who left.
     *
     * @param observer the observer
     */
    public void forget(long observer) {
        for (Kind kind : Kind.values()) {
            clear(observer, kind);
        }
    }

    private static <T> Optional<T> on(Seen<T> seen, ShipKey ship) {
        return seen != null && seen.ship().equals(ship) ? Optional.of(seen.value()) : Optional.empty();
    }
}
