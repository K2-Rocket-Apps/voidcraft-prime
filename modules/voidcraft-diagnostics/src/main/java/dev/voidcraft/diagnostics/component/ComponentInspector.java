package dev.voidcraft.diagnostics.component;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Bounded diagnostic inspection of the component registry.
 *
 * <p>This is a read-only view for operators and tests. It never mutates the registry and never
 * returns a type's raw extension payload — only the bounded {@link
 * dev.voidcraft.model.component.ComponentExtension#diagnosticSummary()} phrase.
 */
public final class ComponentInspector {

    /** Default cap on a per-ship inspection. */
    public static final int DEFAULT_SHIP_LIMIT = 64;

    private final ComponentRegistry registry;
    private final int shipLimit;

    /**
     * @param registry the live registry
     */
    public ComponentInspector(ComponentRegistry registry) {
        this(registry, DEFAULT_SHIP_LIMIT);
    }

    /**
     * @param registry the live registry
     * @param shipLimit the maximum number of records {@link #inspectShip(ShipKey)} will return
     */
    public ComponentInspector(ComponentRegistry registry, int shipLimit) {
        this.registry = Objects.requireNonNull(registry, "registry");
        if (shipLimit < 1) {
            throw new IllegalArgumentException("ship inspection limit must be at least 1, got " + shipLimit);
        }
        this.shipLimit = shipLimit;
    }

    /**
     * Inspects one component.
     *
     * @param key the component
     * @return the inspection, or empty when the key is unknown
     */
    public Optional<ComponentInspection> inspect(ComponentKey key) {
        return registry.get(key).value().map(this::inspectionOf);
    }

    /**
     * Inspects a ship, up to {@code shipLimit} records, in registration order.
     *
     * @param ship the ship
     * @return the bounded inspections and whether the live set was larger than the bound
     */
    public ShipInspection inspectShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<ComponentRecord> records = registry.recordsOf(ship);
        boolean truncated = records.size() > shipLimit;
        int count = Math.min(records.size(), shipLimit);
        List<ComponentInspection> inspections = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            inspections.add(inspectionOf(records.get(i)));
        }
        return new ShipInspection(ship, records.size(), truncated, List.copyOf(inspections));
    }

    private ComponentInspection inspectionOf(ComponentRecord record) {
        String extensionSummary = record.extension().map(ext -> ext.diagnosticSummary()).orElse("");
        return new ComponentInspection(
                record.key(),
                record.ship(),
                record.typeId(),
                registry.capabilitiesOf(record),
                record.placement(),
                record.health(),
                record.operatingState(),
                record.revision(),
                record.lastCause(),
                record.changedAt(),
                extensionSummary);
    }

    /**
     * One component as an operator can see it.
     *
     * @param key the component
     * @param ship the owning ship
     * @param typeId the type
     * @param capabilities the type's capabilities
     * @param placement ship-local placement
     * @param health integrity
     * @param operatingState operating state
     * @param revision optimistic-concurrency version
     * @param lastCause why it last changed
     * @param changedAt when it last changed
     * @param extensionSummary bounded extension phrase, empty when there is no extension
     */
    public record ComponentInspection(
            ComponentKey key,
            ShipKey ship,
            ComponentTypeId typeId,
            Set<CapabilityId> capabilities,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            ComponentRevision revision,
            ComponentCause lastCause,
            TickStamp changedAt,
            String extensionSummary) {

        public ComponentInspection {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(typeId, "typeId");
            Objects.requireNonNull(capabilities, "capabilities");
            capabilities = Set.copyOf(capabilities);
            Objects.requireNonNull(placement, "placement");
            Objects.requireNonNull(health, "health");
            Objects.requireNonNull(operatingState, "operatingState");
            Objects.requireNonNull(revision, "revision");
            Objects.requireNonNull(lastCause, "lastCause");
            Objects.requireNonNull(changedAt, "changedAt");
            Objects.requireNonNull(extensionSummary, "extensionSummary");
        }
    }

    /**
     * A bounded per-ship inspection.
     *
     * @param ship the ship
     * @param liveCount how many components the registry actually holds for the ship
     * @param truncated whether {@link #inspections()} is shorter than {@code liveCount}
     * @param inspections the records actually returned
     */
    public record ShipInspection(
            ShipKey ship, int liveCount, boolean truncated, List<ComponentInspection> inspections) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(inspections, "inspections");
            inspections = List.copyOf(inspections);
            if (liveCount < 0) {
                throw new IllegalArgumentException("live count must not be negative, got " + liveCount);
            }
        }
    }
}
