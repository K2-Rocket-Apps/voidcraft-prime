package dev.voidcraft.replication.component;

import dev.voidcraft.contract.component.ComponentProjection;
import dev.voidcraft.contract.component.ComponentToken;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds per-observer component projections from authoritative records.
 *
 * <p>Unauthorized observers receive an empty list: hidden enemy component details are not
 * generically replicated as redacted rows. Owners and allies receive core state — type, cell,
 * health, operating state, capabilities — and never the type's extension payload.
 *
 * <p>The token currently equals the {@code ComponentKey} value. That is enough for this issue's
 * spoofed-id and disclosure tests; Issue #34 owns per-observer opaque contacts.
 */
public final class ComponentProjector {

    /**
     * Projects one ship's live components for an observer.
     *
     * @param registry the authoritative registry
     * @param ship the ship
     * @param relation the observer's relationship to the ship
     * @return the projections, empty for {@link ObserverRelation#UNAUTHORIZED}
     */
    public List<ComponentProjection> project(
            ComponentRegistry registry, ShipKey ship, ObserverRelation relation) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return List.of();
        }
        List<ComponentRecord> records = registry.recordsOf(ship);
        List<ComponentProjection> projections = new ArrayList<>(records.size());
        for (ComponentRecord record : records) {
            projections.add(new ComponentProjection(
                    new ComponentToken(record.key().value()),
                    record.typeId(),
                    registry.capabilitiesOf(record),
                    record.placement().cell(),
                    record.health(),
                    record.operatingState()));
        }
        return List.copyOf(projections);
    }
}
