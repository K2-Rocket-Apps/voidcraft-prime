package dev.voidcraft.replication.atmosphere;

import dev.voidcraft.contract.atmosphere.AtmosphereShipProjection;
import dev.voidcraft.contract.atmosphere.CompartmentAtmosphereProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.model.atmosphere.AtmosphereDegradeReason;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds per-observer atmosphere summaries, on the same rules {@code PowerProjector} follows.
 *
 * <p>An unauthorized observer receives {@link AtmosphereShipProjection#omitted()} — no rooms, no
 * counts, no version, and no breach flag. That last omission is the one worth stating: knowing that
 * an enemy ship has a hull opening, and how many, is targeting information of exactly the kind
 * ADR-0034 D7 exists to withhold, so it is not merely redacted from the row; the row is not
 * produced.
 *
 * <p>Owners and allies receive a bounded per-room summary. Nothing in it names a cell, an anchor, or
 * a connection, so even an entitled client cannot assemble the projection into a map of the
 * interior — which matters because an ally today is a source of leaked layout tomorrow. The
 * projector reads retained authoritative state only; it never solves, never mutates, and never
 * clears a dirty flag.
 */
public final class AtmosphereProjector {

    /** Compartments included per projection before {@code omittedCompartmentCount} takes over. */
    public static final int MAX_COMPARTMENTS = 64;

    /**
     * Projects one ship's atmosphere summary for an observer.
     *
     * @param atmosphere the authoritative gas simulation
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public AtmosphereShipProjection project(
            CompartmentAtmosphereSystem atmosphere, ShipKey ship, ObserverRelation relation) {
        return project(atmosphere, ship, relation, MAX_COMPARTMENTS);
    }

    /**
     * The same, with an explicit bound.
     *
     * @param atmosphere the authoritative gas simulation
     * @param ship the ship
     * @param relation the observer's relationship
     * @param maxCompartments rooms to include before reporting the rest as omitted, not negative
     * @return the projection
     */
    public AtmosphereShipProjection project(
            CompartmentAtmosphereSystem atmosphere,
            ShipKey ship,
            ObserverRelation relation,
            int maxCompartments) {
        Objects.requireNonNull(atmosphere, "atmosphere");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (maxCompartments < 0) {
            throw new IllegalArgumentException(
                    "compartment bound must not be negative, got " + maxCompartments);
        }
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return AtmosphereShipProjection.omitted();
        }
        Map<CompartmentId, CompartmentAtmosphereStatus> statuses = atmosphere.statuses(ship);
        AtmosphereShipView view = atmosphere.last(ship).orElse(null);
        if (view == null) {
            return AtmosphereShipProjection.omitted();
        }

        // Largest rooms first, then by id, so the bound keeps the compartments a crew actually
        // cares about and the order is stable enough for record equality to mean "unchanged".
        List<CompartmentAtmosphereStatus> ordered = new ArrayList<>(statuses.values());
        ordered.sort(Comparator
                .comparingInt(CompartmentAtmosphereStatus::volumeCells).reversed()
                .thenComparingLong(status -> status.id().value()));
        int included = Math.min(ordered.size(), maxCompartments);
        List<CompartmentAtmosphereProjection> rooms = new ArrayList<>(included);
        int breached = 0;
        for (CompartmentAtmosphereStatus status : ordered) {
            if (status.breached()) {
                breached++;
            }
        }
        for (CompartmentAtmosphereStatus status : ordered.subList(0, included)) {
            rooms.add(new CompartmentAtmosphereProjection(
                    status.id().value(),
                    status.volumeCells(),
                    status.pressurePascals(),
                    status.oxygenFraction(),
                    status.breached(),
                    status.lifeSupportUnits(),
                    status.lifeSupportStarved()));
        }
        boolean degraded = view.degrade() != AtmosphereDegradeReason.NONE;
        return new AtmosphereShipProjection(
                true,
                view.topologyVersion(),
                degraded,
                degraded ? view.degrade().name() : "",
                rooms,
                breached,
                ordered.size() - included);
    }
}
