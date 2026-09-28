package dev.voidcraft.diagnostics.component;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentProvenance;
import dev.voidcraft.domain.component.ComponentTopologyView;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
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
@CalledOn(ThreadRole.GAME)
public final class ComponentInspector {

    /** Default cap on a per-ship inspection. */
    public static final int DEFAULT_SHIP_LIMIT = 64;

    private final ComponentRegistry registry;
    private final ComponentTopologyView topology;
    private final int shipLimit;
    private final int invalidationLimit;
    private final int causalLimit;

    /**
     * @param registry the live registry
     */
    public ComponentInspector(ComponentRegistry registry) {
        this(registry, ComponentTopologyView.EMPTY, DEFAULT_SHIP_LIMIT, 16, 16);
    }

    /**
     * @param registry the live registry
     * @param shipLimit the maximum number of records {@link #inspectShip(ShipKey)} will return
     */
    public ComponentInspector(ComponentRegistry registry, int shipLimit) {
        this(registry, ComponentTopologyView.EMPTY, shipLimit, 16, 16);
    }

    /**
     * @param registry live component registry
     * @param topology provenance, dependencies, causal detail, and queued invalidations
     * @param shipLimit maximum records returned by a ship inspection
     * @param invalidationLimit maximum queued consequences attached to one component inspection
     * @param causalLimit maximum retained causal entries attached to one component inspection
     */
    public ComponentInspector(
            ComponentRegistry registry,
            ComponentTopologyView topology,
            int shipLimit,
            int invalidationLimit,
            int causalLimit) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.topology = Objects.requireNonNull(topology, "topology");
        if (shipLimit < 1 || invalidationLimit < 1 || causalLimit < 1) {
            throw new IllegalArgumentException("inspection limits must be positive");
        }
        this.shipLimit = shipLimit;
        this.invalidationLimit = invalidationLimit;
        this.causalLimit = causalLimit;
    }

    /**
     * Inspects one component.
     *
     * @param key the component
     * @return the inspection, or empty when the key is unknown
     */
    public Optional<ComponentInspection> inspect(ComponentKey key) {
        return registry.get(key).value().map(record -> inspectionOf(record, true));
    }

    /**
     * Inspects a ship, up to {@code shipLimit} records, in registration order.
     *
     * @param ship the ship
     * @return the bounded inspections and whether the live set was larger than the bound
     */
    public ShipInspection inspectShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        int liveCount = registry.countOf(ship);
        List<ComponentRecord> records = registry.recordsOf(ship, shipLimit);
        boolean truncated = liveCount > records.size();
        List<ComponentInspection> inspections = new ArrayList<>(records.size());
        for (ComponentRecord record : records) {
            inspections.add(inspectionOf(record, false));
        }
        return new ShipInspection(
                ship, liveCount, truncated, topology.refusedSamples(ship), List.copyOf(inspections));
    }

    /**
     * One record's inspection, with or without its retained causal chain.
     *
     * <p>A ship listing does not get the chain. {@link ComponentTopologyView#explain} copies the
     * ship's whole retained detail ring per component — 256 entries at ADR-0003's patrol tier —
     * so a 64-component listing paid for 64 copies of the same ring on the game thread, and no
     * caller has ever rendered the result: {@code DevInspections.component} prints the component's
     * type, condition, placement, provenance and extension summary and nothing else. A
     * single-component inspection does get it, which is where "explain this one component" was
     * always going to ask from.
     *
     * @param record the record
     * @param detailed whether to retain the causal chain
     * @return the inspection
     */
    private ComponentInspection inspectionOf(ComponentRecord record, boolean detailed) {
        String extensionSummary = record.extension().map(ext -> ext.diagnosticSummary()).orElse("");
        List<TopologyInvalidation> queued = topology.queuedInvalidationsFor(
                record.ship(), record.key(), record.placement().cell(), invalidationLimit);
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
                extensionSummary,
                topology.provenanceOf(record.key()),
                topology.dependenciesOf(record.key()),
                topology.ownershipInvalidated(record.ship()),
                queued,
                detailed ? topology.explain(record.key(), causalLimit) : List.of(),
                record.grade());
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
     * @param provenance physical upstream block, when incrementally discovered
     * @param dependencies downstream dirty topics declared for this type
     * @param ownershipInvalidated whether split/merge ownership still needs explicit resolution
     * @param queuedInvalidations bounded queued consequences affecting this component
     * @param causalChain bounded retained explanation, root first
     * @param grade the class the component was built in (Issue #271)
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
            String extensionSummary,
            Optional<ComponentProvenance> provenance,
            Set<InvalidationTopic> dependencies,
            boolean ownershipInvalidated,
            List<TopologyInvalidation> queuedInvalidations,
            List<CausalEntry> causalChain,
            ComponentGrade grade) {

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
            Objects.requireNonNull(provenance, "provenance");
            Objects.requireNonNull(dependencies, "dependencies");
            Objects.requireNonNull(queuedInvalidations, "queuedInvalidations");
            Objects.requireNonNull(causalChain, "causalChain");
            Objects.requireNonNull(grade, "grade");
            dependencies = Set.copyOf(dependencies);
            queuedInvalidations = List.copyOf(queuedInvalidations);
            causalChain = List.copyOf(causalChain);
        }

        /**
         * A {@link ComponentGrade#STANDARD} inspection, the shape every inspection had before
         * Issue #271.
         */
        public ComponentInspection(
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
                String extensionSummary,
                Optional<ComponentProvenance> provenance,
                Set<InvalidationTopic> dependencies,
                boolean ownershipInvalidated,
                List<TopologyInvalidation> queuedInvalidations,
                List<CausalEntry> causalChain) {
            this(key, ship, typeId, capabilities, placement, health, operatingState, revision,
                    lastCause, changedAt, extensionSummary, provenance, dependencies,
                    ownershipInvalidated, queuedInvalidations, causalChain, ComponentGrade.STANDARD);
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
    /**
     * One ship's bounded component listing.
     *
     * @param ship the ship
     * @param liveCount how many components it actually holds
     * @param truncated whether the listing is shorter than the live set
     * @param refusedSamples how many sampled cells a discovery rule refused to author for this
     *     ship — a rate rather than a population, and zero for a registry-only view. A refused
     *     cell authors no component, so it appears nowhere else in this inspection
     * @param inspections the listing
     */
    public record ShipInspection(
            ShipKey ship,
            int liveCount,
            boolean truncated,
            long refusedSamples,
            List<ComponentInspection> inspections) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(inspections, "inspections");
            inspections = List.copyOf(inspections);
            if (liveCount < 0) {
                throw new IllegalArgumentException("live count must not be negative, got " + liveCount);
            }
            if (refusedSamples < 0L) {
                throw new IllegalArgumentException(
                        "refusal count must not be negative, got " + refusedSamples);
            }
        }
    }
}
