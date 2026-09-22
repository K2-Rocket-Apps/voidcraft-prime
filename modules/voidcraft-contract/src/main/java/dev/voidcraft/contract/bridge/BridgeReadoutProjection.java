package dev.voidcraft.contract.bridge;

import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.model.bridge.BridgeAlertView;
import java.util.List;
import java.util.Objects;

/**
 * One observer's whole bridge readout for one ship, already scoped to the role they are seated in.
 *
 * <p>Four projections travel together rather than on four channels because they are four answers
 * to one question — "what does this seat show" — computed from the same tick's committed state for
 * the same observer. Splitting them would let a console draw an alert list from one tick beside a
 * power reading from another, which a bridge crew reads as a malfunction rather than as a network
 * detail.
 *
 * <p>Each member keeps its own disclosure rule rather than being re-gated here: {@code helm} is
 * present only for a seat granted {@code FLIGHT}, {@code engineering} only for one granted
 * {@code POWER}, and {@code alerts} names an individual cause only for the domain that cause
 * belongs to. A readout with every subsystem member omitted is still a legitimate readout — it is
 * what a crew member seated at a role with no permitted surface receives, and it still carries the
 * ambient alert level and the crew roster, which are crew information. It is distinct from
 * {@link #omitted()}, which is what a non-crew observer receives and which is never put on a wire.
 *
 * @param available whether this observer is crew of this ship at all
 * @param stateVersion the transport version, assigned per observer/ship pair by the coordinator so
 *     a client can reject a delivery it has already applied; zero when unavailable
 * @param alerts the alert list and ambient severity this seat may see
 * @param helm Helm's own station detail, omitted unless this seat is flight-permitted
 * @param engineering Engineering's own station detail, omitted unless this seat is power-permitted
 * @param crew the ship's crew roster as this observer may see it, bounded; every row is present
 * @param omittedCrewCount seats beyond {@link #MAX_CREW} that this roster did not carry
 * @param control the control state of the station this observer is seated at
 * @param tactical Tactical's own station detail, omitted unless this seat is shields-permitted
 * @param science Science's own station detail, omitted unless this seat is sensors-permitted
 * @param damageControl Damage Control's own station detail, omitted unless this seat is
 *     damage-control-permitted
 */
public record BridgeReadoutProjection(
        boolean available,
        long stateVersion,
        BridgeAlertProjection alerts,
        HelmStationProjection helm,
        EngineeringStationProjection engineering,
        List<StationSessionProjection> crew,
        int omittedCrewCount,
        ControlLeaseProjection control,
        TacticalStationProjection tactical,
        ScienceStationProjection science,
        DamageControlStationProjection damageControl) {

    /**
     * The most crew rows one readout carries.
     *
     * <p>Eight, against a standard table of six roles: a bridge with every role crewed and a
     * relief seat or two still fits, and a ship that somehow seats more reports the overflow in
     * {@code omittedCrewCount} rather than growing the packet.
     */
    public static final int MAX_CREW = 8;

    /** The most individual alerts one readout carries, matching the view it is derived from. */
    public static final int MAX_ALERTS = BridgeAlertView.MAX_ALERTS;

    public BridgeReadoutProjection {
        Objects.requireNonNull(alerts, "alerts");
        Objects.requireNonNull(helm, "helm");
        Objects.requireNonNull(engineering, "engineering");
        Objects.requireNonNull(crew, "crew");
        Objects.requireNonNull(control, "control");
        crew = List.copyOf(crew);
        if (crew.size() > MAX_CREW) {
            throw new IllegalArgumentException("crew roster must not exceed " + MAX_CREW + " rows");
        }
        if (alerts.entries().size() > MAX_ALERTS) {
            throw new IllegalArgumentException(
                    "alert list must not exceed " + MAX_ALERTS + " entries");
        }
        for (StationSessionProjection seat : crew) {
            Objects.requireNonNull(seat, "seat");
            if (!seat.present()) {
                throw new IllegalArgumentException("an omitted seat is not a roster row");
            }
        }
        if (stateVersion < 0L || omittedCrewCount < 0) {
            throw new IllegalArgumentException("readout counters must not be negative");
        }
        if (!available
                && (stateVersion != 0L
                        || alerts.available()
                        || helm.present()
                        || engineering.present()
                        || !crew.isEmpty()
                        || omittedCrewCount != 0
                        || control.present()
                        || tactical.present()
                        || science.present()
                        || damageControl.present())) {
            throw new IllegalArgumentException("an omitted readout cannot carry any field");
        }
    }

    /**
     * An omitted readout: a non-crew observer receives this, and it never reaches a wire.
     *
     * @return unavailable, with every member omitted
     */
    public static BridgeReadoutProjection omitted() {
        return new BridgeReadoutProjection(
                false,
                0L,
                BridgeAlertProjection.omitted(),
                HelmStationProjection.omitted(),
                EngineeringStationProjection.omitted(),
                List.of(),
                0,
                ControlLeaseProjection.omitted(),
                TacticalStationProjection.omitted(),
                ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());
    }

    /**
     * This readout stamped with the transport version it is being delivered as.
     *
     * @param version the monotonic per-pair version, positive
     * @return the stamped readout
     */
    public BridgeReadoutProjection withStateVersion(long version) {
        if (!available) {
            throw new IllegalStateException("an omitted readout is never delivered");
        }
        if (version <= 0L) {
            throw new IllegalArgumentException("delivered state version must be positive");
        }
        return new BridgeReadoutProjection(
                true, version, alerts, helm, engineering, crew, omittedCrewCount, control,
                tactical, science, damageControl);
    }
}
