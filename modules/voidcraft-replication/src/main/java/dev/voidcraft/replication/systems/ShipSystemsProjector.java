package dev.voidcraft.replication.systems;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsPowerFeed;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsHullDefense;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.hullfield.HullFieldPresentation;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.SectionState;
import java.util.HashMap;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.block.BlockTypeId;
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
 * <p>Only the observer's own hull is read, and every list it sends is bounded by the projection's
 * own ceilings. The one piece of state this projector keeps is {@link CompartmentBounds}'
 * measurement, which {@link #retain} clears for hulls no longer published.
 *
 * <p>Cost: one pass over the list of the hull's component records the registry hands back (two
 * walks of it, systems then conduits; a hull's component count is bounded by the registry's own
 * region limit, not by this projection), one pass over its reactors, compartments and shield faces,
 * at most {@link #DAMAGE_SCAN} integrity entries each checked against the block standing in its cell,
 * at most {@link ShipSystemsProjection#MAXIMUM_BREACHES} breach cells read without copying the rest,
 * and — at most once every {@link CompartmentBounds#REMEASURE_TICKS} ticks and only when the
 * topology changed — one walk of at most {@link CompartmentBounds#MAXIMUM_CELLS} compartment
 * members. The coordinator runs it at most once per hull per publish and only for a hull with a
 * Captain seated.
 */
public final class ShipSystemsProjector {

    /** The most partial-integrity entries examined for the most damaged blocks. */
    static final int DAMAGE_SCAN = 1_024;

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
     * @param tick the publishing tick
     * @return the projection
     */
    public ShipSystemsProjection project(ShipSystemsSources sources, ShipKey ship, long tick) {
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(ship, "ship");
        Optional<PowerAllocationView> allocation = sources.allocation().apply(ship);
        List<String> types = new ArrayList<>();
        List<SystemsComponentRow> components = new ArrayList<>();
        List<ComponentRecord> records = sources.components().recordsOf(ship);
        // Two passes over the one list the registry hands back: systems first, then conduits, so a
        // hull past the ceiling loses plumbing the schematic already draws from its blocks.
        for (boolean conduits : new boolean[] {false, true}) {
            for (ComponentRecord record : records) {
                if (record.typeId().equals(PowerTypes.CONDUIT) != conduits
                        || components.size() == ShipSystemsProjection.MAXIMUM_COMPONENTS) {
                    continue;
                }
                String type = record.typeId().toString();
                int index = types.indexOf(type);
                if (index < 0) {
                    if (types.size() == ShipSystemsProjection.MAXIMUM_TYPES
                            || !ShipSystemsProjection.acceptsTypeId(type)) {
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
                        allocation.flatMap(view -> shareOf(view, record.key())).map(ShipSystemsProjector::feedOf),
                        record.grade()));
            }
        }
        List<SystemsReactorRow> reactors = new ArrayList<>();
        int omittedReactors = reactorsOf(sources, ship, reactors);
        List<SystemsCompartmentRow> compartments = new ArrayList<>();
        int omittedCompartments = compartmentsOf(sources, ship, compartments, tick);
        List<BlockCell> breaches = sources.breaches().first(ship, ShipSystemsProjection.MAXIMUM_BREACHES);
        int breachTotal = Math.max(breaches.size(), sources.breaches().count(ship));
        List<SystemsHullDamage> damage = new ArrayList<>();
        int damagedBlocks = damageOf(sources, ship, damage);
        return new ShipSystemsProjection(
                types,
                components,
                saturate(records.size() - components.size()),
                shieldsOf(sources, ship),
                powerOf(sources, ship, allocation),
                reactors,
                saturate(omittedReactors),
                compartments,
                saturate(omittedCompartments),
                breaches,
                saturate(breachTotal - breaches.size()),
                damage,
                damagedBlocks,
                colourOf(sources, ship),
                Math.min(ShipSystemsProjection.MAXIMUM_COUNT,
                        Math.max(0, sources.destroyedBlocks().applyAsInt(ship))),
                defenseOf(sources, ship))
                .withEnvironment(sources.environment().apply(ship));
    }

    /**
     * The hull's defenses at display resolution (ADR-0158): the Defense console's own report, with each emitter's
     * reach and each breach field's box from the presentation the hull-field replication already builds. Empty for a
     * hull with no emitter, no cloaking device and no field.
     */
    static Optional<SystemsHullDefense> defenseOf(ShipSystemsSources sources, ShipKey ship) {
        Optional<HullFieldReport> reported = sources.defense().report(ship);
        if (reported.isEmpty()) {
            return Optional.empty();
        }
        HullFieldReport report = reported.get();
        if (report.emitters().isEmpty() && report.devices().isEmpty() && report.fields().isEmpty()) {
            return Optional.empty();
        }
        Optional<HullFieldPresentation> presentation = sources.defense().presentation(ship);
        Map<BlockCell, Integer> reach = new HashMap<>();
        Map<Integer, BlockRegion> boxes = new HashMap<>();
        presentation.ifPresent(drawn -> {
            drawn.emitters().forEach(emitter -> reach.put(emitter.cell(), emitter.radius()));
            for (HullFieldPresentation.Field field : drawn.fields()) {
                boundsOf(field.cells().keySet()).ifPresent(box -> boxes.put(field.id(), box));
            }
        });
        int step = ShipSystemsProjection.DISPLAY_STEP_PERMILLE;
        List<SystemsHullDefense.Section> sections = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            HullFieldReport.Section section = report.sections().get(region);
            if (section == null) {
                sections.add(new SystemsHullDefense.Section(region, SectionState.OFF, 0, false, 0));
                continue;
            }
            sections.add(new SystemsHullDefense.Section(region, section.state(),
                    permille(section.charge(), section.capacity(), step), section.paused(),
                    permille(section.coveredCells(), section.exteriorCells(), step)));
        }
        List<HullFieldReport.Emitter> allEmitters = new ArrayList<>(report.emitters());
        allEmitters.sort(Comparator.comparing(HullFieldReport.Emitter::cell, CELL_ORDER));
        List<SystemsHullDefense.Emitter> emitters = new ArrayList<>();
        for (HullFieldReport.Emitter emitter : allEmitters) {
            if (emitters.size() == SystemsHullDefense.MAXIMUM_EMITTERS) {
                break;
            }
            emitters.add(new SystemsHullDefense.Emitter(emitter.cell(), emitter.grade(), emitter.online(),
                    emitter.tripped(), over(emitter.heat()),
                    Math.min(SystemsHullDefense.MAXIMUM_SMALL, Math.max(0, reach.getOrDefault(emitter.cell(), 0))),
                    Math.min(SystemsHullDefense.MAXIMUM_SMALL, Math.max(0, emitter.fields()))));
        }
        List<HullFieldReport.Device> allDevices = new ArrayList<>(report.devices());
        allDevices.sort(Comparator.comparing(HullFieldReport.Device::cell, CELL_ORDER));
        List<SystemsHullDefense.Device> devices = new ArrayList<>();
        for (HullFieldReport.Device device : allDevices) {
            if (devices.size() == SystemsHullDefense.MAXIMUM_DEVICES) {
                break;
            }
            devices.add(new SystemsHullDefense.Device(device.cell(), device.grade(), device.online(),
                    device.tripped(), over(device.heat())));
        }
        // Fields that stand first, then by id, so a hull with more than the ceiling shows the holes held open now.
        List<HullFieldReport.Field> allFields = new ArrayList<>(report.fields());
        allFields.sort(Comparator.comparing((HullFieldReport.Field field) -> !field.phase().hasBlocks())
                .thenComparingInt(HullFieldReport.Field::id));
        List<SystemsHullDefense.Field> fields = new ArrayList<>();
        for (HullFieldReport.Field field : allFields) {
            if (fields.size() == SystemsHullDefense.MAXIMUM_FIELDS) {
                break;
            }
            int recover = field.recoverInTicks() <= 0 ? 0
                    : Math.min(SystemsHullDefense.MAXIMUM_RECOVER_SECONDS, (field.recoverInTicks() + 19) / 20);
            fields.add(new SystemsHullDefense.Field(
                    Math.min(ShipSystemsProjection.MAXIMUM_COUNT, Math.max(0, field.id())),
                    field.phase(),
                    Math.min(SystemsHullDefense.MAXIMUM_SMALL, Math.max(0, field.cells())),
                    permille(field.integrity(), field.maxIntegrity(), step),
                    recover,
                    Optional.ofNullable(boxes.get(field.id()))));
        }
        HullFieldReport.Stealth stealth = report.stealth();
        SystemsHullDefense.Stealth field = new SystemsHullDefense.Stealth(
                stealth.mode(),
                stealth.phase(),
                steps(clamp(stealth.progressPermille()), step, ShipSystemsProjection.FULL_PERMILLE),
                over(stealth.loadPermille()),
                steps(clamp(stealth.stabilityPermille()), step, ShipSystemsProjection.FULL_PERMILLE),
                steps(clamp(stealth.concealmentPermille()), step, ShipSystemsProjection.FULL_PERMILLE),
                Math.min(ShipSystemsProjection.MAXIMUM_COUNT,
                        significant(Math.round(Math.max(0.0, stealth.ratingNewtons()) / 1_000.0))),
                stealth.weaponsLocked(),
                faultOf(stealth.lastFault()));
        return Optional.of(new SystemsHullDefense(
                report.polarized(),
                Math.max(1, Math.min(SystemsHullDefense.MAXIMUM_POWER_LEVEL, report.powerLevel())),
                sections,
                emitters,
                saturate(allEmitters.size() - emitters.size()),
                devices,
                saturate(allDevices.size() - devices.size()),
                fields,
                saturate(allFields.size() - fields.size()),
                field,
                significant(Math.max(0, report.demandWatts())),
                significant(Math.max(0, report.servedWatts()))));
    }

    /** The box a field's cells fill, or empty for none. */
    private static Optional<BlockRegion> boundsOf(Set<BlockCell> cells) {
        if (cells.isEmpty()) {
            return Optional.empty();
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : cells) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        return Optional.of(BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
    }

    /** A fault the hull field system named, as its code; a name this build does not know is no fault at all. */
    private static Optional<HullFieldFaultCode> faultOf(String name) {
        if (name == null || name.isEmpty()) {
            return Optional.empty();
        }
        for (HullFieldFaultCode code : HullFieldFaultCode.values()) {
            if (code.name().equals(name)) {
                return Optional.of(code);
            }
        }
        return Optional.empty();
    }

    /** A permille reading that may run past its limit (heat, load), stepped and capped at twice it. */
    private static int over(int permille) {
        return steps(Math.max(0, permille), ShipSystemsProjection.DISPLAY_STEP_PERMILLE,
                SystemsHullDefense.MAXIMUM_OVER_PERMILLE);
    }

    private static int clamp(int permille) {
        return Math.max(0, Math.min(ShipSystemsProjection.FULL_PERMILLE, permille));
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
                        ? share.fraction() > 0.0 ? ShipSystemsProjection.FULL_PERMILLE : 0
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
            for (Map.Entry<PowerNodeId, Integer> energy : allocated.storedEnergy().entrySet()) {
                // Only energy the capacity below counts: a store that was destroyed or cut off still
                // holds its charge in the allocator's ledger, but none of it is on any network.
                if (view.networkOf().containsKey(energy.getKey()) && !view.isolated().containsKey(energy.getKey())) {
                    stored += energy.getValue();
                }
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
            // The profile the thermal step ran, chosen by declared capacity and component class.
            long heat = status.heatPermille(ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE);
            int ceiling = status.state().ceilingWatts();
            rows.add(new SystemsReactorRow(
                    record.orElseThrow().placement().cell(),
                    status.state().mode(),
                    significant(ceiling),
                    permille(status.utilizedWatts(), ceiling, ShipSystemsProjection.DISPLAY_STEP_PERMILLE),
                    steps(heat, ShipSystemsProjection.DISPLAY_STEP_PERMILLE,
                            ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE),
                    status.alarmLevel()));
        }
        return omitted;
    }

    /** Fills {@code rows} with the hull's compartments, largest first, and answers how many it left out. */
    private int compartmentsOf(
            ShipSystemsSources sources, ShipKey ship, List<SystemsCompartmentRow> rows, long tick) {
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
        Map<CompartmentId, BlockRegion> boxes = topology.map(published -> bounds.of(ship, published,
                tick)).orElse(Map.of());
        int included = Math.min(ordered.size(), ShipSystemsProjection.MAXIMUM_COMPARTMENTS);
        for (CompartmentAtmosphereStatus status : ordered.subList(0, included)) {
            rows.add(new SystemsCompartmentRow(
                    status.id().value(),
                    Optional.ofNullable(boxes.get(status.id())),
                    status.volumeCells(),
                    steps(status.pressurePascals(), ShipSystemsProjection.PRESSURE_STEP_PASCALS,
                            ShipSystemsProjection.MAXIMUM_PRESSURE_PASCALS),
                    steps(status.oxygenFraction() * ShipSystemsProjection.FULL_PERMILLE,
                            ShipSystemsProjection.OXYGEN_STEP_PERMILLE, ShipSystemsProjection.FULL_PERMILLE),
                    status.breached(),
                    status.lifeSupportStarved()));
        }
        return ordered.size() - included;
    }

    /**
     * Fills {@code rows} with the most damaged of the first {@link #DAMAGE_SCAN} partial-integrity
     * entries whose block still stands, in cell order, and answers how many hull blocks are damaged.
     *
     * <p>The damage state invalidates an entry lazily: a block mined out or replaced after a hit keeps
     * its entry until the damage or repair path next touches that cell. So each entry examined is
     * checked against the block standing there now, exactly as the damage path itself would read it,
     * and one whose block has changed is neither shown nor counted. Entries past the scan are counted
     * unchecked, which makes the total exact whenever a hull holds no more than {@link #DAMAGE_SCAN}.
     */
    private static int damageOf(ShipSystemsSources sources, ShipKey ship, List<SystemsHullDamage> rows) {
        int held = sources.damage().integrityCount(ship);
        if (held == 0) {
            return 0;
        }
        List<DamageIntegrityEntry> scanned =
                sources.damage().snapshotIntegrityAfter(ship, Optional.empty(), DAMAGE_SCAN).entries();
        List<DamageIntegrityEntry> standing = new ArrayList<>(scanned.size());
        for (DamageIntegrityEntry entry : scanned) {
            Optional<BlockTypeId> now = sources.blocks().typeAt(ship, entry.cell());
            if (now.isEmpty() || now.get().equals(entry.type())) {
                standing.add(entry);
            }
        }
        standing.sort(Comparator
                .comparingDouble((DamageIntegrityEntry entry) -> entry.remaining() / (double) entry.maximum())
                .thenComparing(DamageIntegrityEntry::cell, CELL_ORDER));
        List<DamageIntegrityEntry> worst =
                new ArrayList<>(standing.subList(0, Math.min(standing.size(), ShipSystemsProjection.MAXIMUM_DAMAGE)));
        worst.sort(Comparator.comparing(DamageIntegrityEntry::cell, CELL_ORDER));
        for (DamageIntegrityEntry entry : worst) {
            rows.add(new SystemsHullDamage(
                    entry.cell(),
                    permille(entry.remaining(), entry.maximum(), ShipSystemsProjection.DISPLAY_STEP_PERMILLE)));
        }
        return standing.size() + Math.max(0, held - scanned.size());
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
     * A non-negative reading rounded to a display step and capped, where a positive reading never
     * shows as nothing.
     *
     * @param value the reading
     * @param step the display step
     * @param maximum the largest value the field carries
     * @return the display value
     */
    static int steps(double value, int step, int maximum) {
        if (!(value > 0.0)) {
            return 0;
        }
        long nearest = Math.round(value / step) * step;
        return (int) Math.min(maximum, Math.max(step, nearest));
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
