package dev.voidcraft.replication.systems;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsPowerFeed;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds the Captain's whole-ship systems display from committed state.
 *
 * <p>Nothing here re-derives a rule another system owns. Health and operating state are the
 * component registry's; the power reading is the publishing tick's committed allocation share, keyed
 * exactly as the solver keys it (a node's share by its node id, an adjacent load's by its component
 * key); shield faces are the bank's own snapshot; reactor heat is measured against the reactor
 * tuning's own damage threshold, as {@code EngineeringStationProjector} measures it; compartment air
 * is the gas simulation's retained status, never a re-flood; breaches are the topology's durable
 * breach cells; and hull damage is the damage state's own partial-integrity entries.
 *
 * <p>Only the observer's own hull is read, and every list is bounded before it is built. The one
 * piece of state this projector keeps is {@link CompartmentBounds}' per-version measurement, which
 * {@link #retain} clears for hulls no longer published.
 *
 * <p>Cost: one pass over the hull's component records, one over its reactors, compartments and
 * shield faces, at most {@link #DAMAGE_SCAN} integrity entries, at most
 * {@link ShipSystemsProjection#MAXIMUM_BREACHES} breach cells, and — only when the topology version
 * changed — one budgeted walk of compartment members. The coordinator runs it at most once per hull
 * per publish and only for a hull with a Captain seated.
 */
public final class ShipSystemsProjector {

    /** The most partial-integrity entries examined for the most damaged blocks. */
    static final int DAMAGE_SCAN = 4_096;

    private static final Comparator<BlockCell> CELL_ORDER = Comparator
            .comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y)
            .thenComparingInt(BlockCell::z);

    private final CompartmentBounds bounds = new CompartmentBounds();

    /**
     * Projects one hull for its Captain.
     *
     * @param sources the authoritative state
     * @param ship the hull the seat is bound to
     * @return the projection
     */
    public ShipSystemsProjection project(ShipSystemsSources sources, ShipKey ship) {
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(ship, "ship");
        Optional<PowerAllocationView> allocation = sources.allocation().apply(ship);
        List<String> types = new ArrayList<>();
        List<SystemsComponentRow> components = new ArrayList<>();
        int omittedComponents = 0;
        List<ComponentRecord> conduits = new ArrayList<>();
        List<ComponentRecord> ordered = new ArrayList<>();
        for (ComponentRecord record : sources.components().recordsOf(ship)) {
            if (record.typeId().equals(PowerTypes.CONDUIT)) {
                conduits.add(record);
            } else {
                ordered.add(record);
            }
        }
        ordered.addAll(conduits);
        for (ComponentRecord record : ordered) {
            if (components.size() == ShipSystemsProjection.MAXIMUM_COMPONENTS) {
                omittedComponents++;
                continue;
            }
            String type = record.typeId().toString();
            int index = types.indexOf(type);
            if (index < 0) {
                if (types.size() == ShipSystemsProjection.MAXIMUM_TYPES
                        || type.length() > ShipSystemsProjection.MAXIMUM_TYPE_LENGTH) {
                    omittedComponents++;
                    continue;
                }
                types.add(type);
                index = types.size() - 1;
            }
            components.add(new SystemsComponentRow(
                    index,
                    record.placement().cell(),
                    healthOf(record),
                    record.operatingState(),
                    allocation.flatMap(view -> shareOf(view, record.key())).map(ShipSystemsProjector::feedOf)));
        }
        List<SystemsReactorRow> reactors = new ArrayList<>();
        int omittedReactors = reactorsOf(sources, ship, reactors);
        List<SystemsCompartmentRow> compartments = new ArrayList<>();
        int omittedCompartments = compartmentsOf(sources, ship, compartments);
        List<BlockCell> allBreaches = sources.breaches().apply(ship);
        int breachCount = Math.min(allBreaches.size(), ShipSystemsProjection.MAXIMUM_BREACHES);
        List<BlockCell> breaches = List.copyOf(allBreaches.subList(0, breachCount));
        int damagedBlocks = sources.damage().integrityCount(ship);
        return new ShipSystemsProjection(
                types,
                components,
                saturate(omittedComponents),
                shieldsOf(sources, ship),
                powerOf(sources, ship, allocation),
                reactors,
                saturate(omittedReactors),
                compartments,
                saturate(omittedCompartments),
                breaches,
                saturate(allBreaches.size() - breachCount),
                damageOf(sources, ship, damagedBlocks),
                damagedBlocks,
                colourOf(sources, ship));
    }

    /**
     * Forgets the compartment measurements of every hull not in the given set.
     *
     * @param ships the hulls still being published
     */
    public void retain(Set<ShipKey> ships) {
        bounds.retain(Objects.requireNonNull(ships, "ships"));
    }

    /**
     * How many hulls hold a compartment measurement, for bounded diagnostics and tests.
     *
     * @return the count
     */
    public int retainedMeasurements() {
        return bounds.retained();
    }

    private static int healthOf(ComponentRecord record) {
        if (record.operatingState() == ComponentOperatingState.DESTROYED || !record.health().isIntact()) {
            return 0;
        }
        return permille(
                record.health().current(), record.health().maximum(), ShipSystemsProjection.HEALTH_STEP_PERMILLE);
    }

    private static Optional<PowerConsumerShare> shareOf(PowerAllocationView view, ComponentKey key) {
        PowerConsumerShare attached = view.attached().get(key);
        if (attached != null) {
            return Optional.of(attached);
        }
        return Optional.ofNullable(view.consumers().get(PowerNodeId.ofComponent(key)));
    }

    private static SystemsPowerFeed feedOf(PowerConsumerShare share) {
        return new SystemsPowerFeed(
                significant(share.demand()),
                share.demand() == 0
                        ? ShipSystemsProjection.FULL_PERMILLE
                        : permille(share.served(), share.demand(), ShipSystemsProjection.DISPLAY_STEP_PERMILLE),
                share.reason());
    }

    private static List<SystemsShieldFace> shieldsOf(ShipSystemsSources sources, ShipKey ship) {
        var snapshot = sources.shields().snapshot(ship);
        if (!snapshot.isAvailable()) {
            return List.of();
        }
        ShieldBankSnapshot bank = snapshot.orElseThrow();
        List<SystemsShieldFace> faces = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            var state = bank.region(region);
            faces.add(new SystemsShieldFace(
                    region,
                    permille(state.charge(), state.capacity(), ShipSystemsProjection.DISPLAY_STEP_PERMILLE),
                    (int) Math.min(Integer.MAX_VALUE, Math.max(0L, Math.round(state.capacity()))),
                    state.enabled(),
                    state.collapsed(),
                    Math.min(ShipSystemsProjection.MAXIMUM_EMITTERS, state.emitters().size())));
        }
        return faces;
    }

    /** The colour the crew set the field to; the default for a hull with no bank. */
    private static ShieldColour colourOf(ShipSystemsSources sources, ShipKey ship) {
        var snapshot = sources.shields().snapshot(ship);
        return snapshot.isAvailable() ? snapshot.orElseThrow().colour() : ShieldColour.DEFAULT;
    }

    private static SystemsPowerSummary powerOf(
            ShipSystemsSources sources, ShipKey ship, Optional<PowerAllocationView> allocation) {
        Optional<PowerPublishedView> published = sources.power().published(ship);
        if (published.isEmpty()) {
            return SystemsPowerSummary.unavailable();
        }
        PowerPublishedView view = published.get();
        long generationCapacity = 0L;
        long storageCapacity = 0L;
        long declaredDemand = 0L;
        for (PowerNetworkAggregates aggregates : view.aggregates().values()) {
            generationCapacity += aggregates.generationCapacity();
            storageCapacity += aggregates.storageCapacity();
            declaredDemand += aggregates.consumerDemand();
        }
        long generation = 0L;
        long demand = declaredDemand;
        long served = 0L;
        long stored = 0L;
        if (allocation.isPresent()) {
            PowerAllocationView allocated = allocation.get();
            for (PowerNetworkFlow flow : allocated.flows().values()) {
                generation += flow.generation();
            }
            demand = 0L;
            for (PowerConsumerShare share : allocated.consumers().values()) {
                demand += share.demand();
                served += share.served();
            }
            for (PowerConsumerShare share : allocated.attached().values()) {
                demand += share.demand();
                served += share.served();
            }
            for (int energy : allocated.storedEnergy().values()) {
                stored += energy;
            }
        }
        return new SystemsPowerSummary(
                true,
                Math.min(ShipSystemsProjection.MAXIMUM_COUNT, view.aggregates().size()),
                Math.min(ShipSystemsProjection.MAXIMUM_COUNT, view.isolated().size()),
                significant(generationCapacity),
                significant(generation),
                significant(demand),
                significant(served),
                significant(storageCapacity),
                permille(stored, storageCapacity, ShipSystemsProjection.DISPLAY_STEP_PERMILLE));
    }

    /** Fills {@code rows} with the hull's reactors and answers how many it could not carry. */
    private static int reactorsOf(ShipSystemsSources sources, ShipKey ship, List<SystemsReactorRow> rows) {
        Optional<ReactorThermalView> last = sources.reactors().last(ship);
        if (last.isEmpty()) {
            return 0;
        }
        List<ReactorStatus> statuses = new ArrayList<>(last.get().reactors().values());
        statuses.sort(Comparator.comparingLong(status -> status.node().value()));
        int omitted = 0;
        for (ReactorStatus status : statuses) {
            if (rows.size() == ShipSystemsProjection.MAXIMUM_REACTORS) {
                omitted++;
                continue;
            }
            var record = sources.components().get(new ComponentKey(status.node().value()), ship);
            if (!record.isAvailable()) {
                omitted++;
                continue;
            }
            ReactorProfile profile = sources.reactors().tuning().profileFor(status.declaredCapacityWatts());
            long heat = profile.damageHeat() > 0
                    ? Math.min(ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE,
                            (long) status.state().heat() * ShipSystemsProjection.FULL_PERMILLE / profile.damageHeat())
                    : 0L;
            int ceiling = status.state().ceilingWatts();
            rows.add(new SystemsReactorRow(
                    record.orElseThrow().placement().cell(),
                    status.state().mode(),
                    significant(ceiling),
                    permille(status.utilizedWatts(), ceiling, ShipSystemsProjection.DISPLAY_STEP_PERMILLE),
                    (int) Math.min(ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE,
                            Math.round(heat / (double) ShipSystemsProjection.DISPLAY_STEP_PERMILLE)
                                    * ShipSystemsProjection.DISPLAY_STEP_PERMILLE),
                    status.alarmLevel()));
        }
        return omitted;
    }

    /** Fills {@code rows} with the hull's compartments, largest first, and answers how many it left out. */
    private int compartmentsOf(ShipSystemsSources sources, ShipKey ship, List<SystemsCompartmentRow> rows) {
        Optional<AtmosphereShipView> view = sources.atmosphere().last(ship);
        if (view.isEmpty()) {
            return 0;
        }
        Map<CompartmentId, CompartmentAtmosphereStatus> statuses = sources.atmosphere().statuses(ship);
        List<CompartmentAtmosphereStatus> ordered = new ArrayList<>(statuses.values());
        ordered.sort(Comparator
                .comparingInt(CompartmentAtmosphereStatus::volumeCells).reversed()
                .thenComparingLong(status -> status.id().value()));
        Optional<CompartmentPublishedView> topology = sources.topology().apply(ship);
        Map<CompartmentId, BlockRegion> boxes = topology.map(published -> bounds.of(ship, published)).orElse(Map.of());
        int included = Math.min(ordered.size(), ShipSystemsProjection.MAXIMUM_COMPARTMENTS);
        for (CompartmentAtmosphereStatus status : ordered.subList(0, included)) {
            rows.add(new SystemsCompartmentRow(
                    status.id().value(),
                    Optional.ofNullable(boxes.get(status.id())),
                    status.volumeCells(),
                    (int) Math.min(ShipSystemsProjection.MAXIMUM_PRESSURE_PASCALS,
                            Math.round(status.pressurePascals() / ShipSystemsProjection.PRESSURE_STEP_PASCALS)
                                    * (long) ShipSystemsProjection.PRESSURE_STEP_PASCALS),
                    (int) Math.min(ShipSystemsProjection.FULL_PERMILLE,
                            Math.round(status.oxygenFraction() * ShipSystemsProjection.FULL_PERMILLE
                                    / ShipSystemsProjection.OXYGEN_STEP_PERMILLE)
                                    * (long) ShipSystemsProjection.OXYGEN_STEP_PERMILLE),
                    status.breached(),
                    status.lifeSupportStarved()));
        }
        return ordered.size() - included;
    }

    /** The most damaged of the first {@link #DAMAGE_SCAN} partial-integrity entries, in cell order. */
    private static List<SystemsHullDamage> damageOf(ShipSystemsSources sources, ShipKey ship, int damagedBlocks) {
        if (damagedBlocks == 0) {
            return List.of();
        }
        List<DamageIntegrityEntry> entries = new ArrayList<>(
                sources.damage().snapshotIntegrityAfter(ship, Optional.empty(), DAMAGE_SCAN).entries());
        entries.sort(Comparator
                .comparingDouble((DamageIntegrityEntry entry) -> entry.remaining() / (double) entry.maximum())
                .thenComparing(DamageIntegrityEntry::cell, CELL_ORDER));
        List<DamageIntegrityEntry> worst =
                new ArrayList<>(entries.subList(0, Math.min(entries.size(), ShipSystemsProjection.MAXIMUM_DAMAGE)));
        worst.sort(Comparator.comparing(DamageIntegrityEntry::cell, CELL_ORDER));
        List<SystemsHullDamage> rows = new ArrayList<>(worst.size());
        for (DamageIntegrityEntry entry : worst) {
            rows.add(new SystemsHullDamage(
                    entry.cell(),
                    permille(entry.remaining(), entry.maximum(), ShipSystemsProjection.DISPLAY_STEP_PERMILLE)));
        }
        return rows;
    }

    /**
     * A part of a whole in permille, rounded to a display step, where a positive part never shows as
     * nothing and a partial one never shows as whole.
     *
     * @param part the part
     * @param whole the whole
     * @param step the display step, in permille
     * @return 0 for nothing, 1000 for the whole, otherwise a step in {@code step..1000-step}
     */
    static int permille(double part, double whole, int step) {
        if (!(whole > 0.0) || !(part > 0.0)) {
            return 0;
        }
        if (part >= whole) {
            return ShipSystemsProjection.FULL_PERMILLE;
        }
        long nearest = Math.round(part / whole * ShipSystemsProjection.FULL_PERMILLE / step) * step;
        return (int) Math.max(step, Math.min(ShipSystemsProjection.FULL_PERMILLE - step, nearest));
    }

    /**
     * A non-negative quantity rounded to three significant figures and saturated to an int.
     *
     * @param value the quantity
     * @return the display value
     */
    static int significant(long value) {
        if (value <= 0L) {
            return 0;
        }
        long scale = 1L;
        while (value / scale >= 1_000L) {
            scale *= 10L;
        }
        long rounded = Math.round(value / (double) scale) * scale;
        return (int) Math.min(Integer.MAX_VALUE, rounded);
    }

    private static int saturate(int count) {
        return Math.min(count, ShipSystemsProjection.MAXIMUM_COUNT);
    }
}
