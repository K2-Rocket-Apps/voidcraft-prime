package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What a target's physical components tell a scan, read from the authoritative registry.
 *
 * <p>This is the issue's "from physical indexed state" requirement in one class. Every number
 * below is read from a live {@link ComponentRecord} or its type-owned extension — there is no
 * parallel sensor-only model of a ship, and no gameplay value that exists solely to be scanned. A
 * mount that was destroyed stops appearing because the registry says so, not because a sensor
 * cache was invalidated.
 *
 * <p>The work is bounded twice over. The registry read is capped at {@link #scanLimit}, so a hull
 * with ten thousand components costs a scan the same as a hull with sixty; and the disclosed lists
 * are capped again by the disclosure matrix's own per-field entry limits, which is what makes a
 * deep contact's wire cost a number {@code KnowledgeBudget} can be held to. A hull larger than the
 * window has components no single scan resolves, and that is a deliberate ceiling rather than an
 * oversight: an unbounded read here would be the whole-ship-per-tick work the architecture rules
 * forbid, and it would put an unbounded list on the wire.
 *
 * <p>Ordering is by class priority and then stable component key, which matters
 * more than it looks. The inventory, health, and cell lists are parallel — entry {@code i} of each
 * is the same component — and {@link SubsystemIdentity} records that same order server-side, so a
 * Tactical officer selecting "subsystem 3" selects the component the scan actually resolved rather
 * than whatever the registry happened to return this time.
 */
public final class ComponentTruthContributor implements ShipTruthContributor {

    /** How many components one scan reads before it stops, by default. */
    public static final int DEFAULT_SCAN_LIMIT = 64;

    /** The top of the scale a drive output band is bucketed against, in newtons. */
    public static final long ENGINE_SCALE_NEWTONS = 4_000_000L;

    /** The top of the scale an exact reactor output is bucketed against, in declared capacity. */
    public static final long REACTOR_SCALE_CAPACITY = 100_000L;

    private final ComponentRegistry registry;
    private final SubsystemCatalog catalog;
    private final int scanLimit;
    private final SubsystemSurveyIndex index;
    private final Optional<PowerNetworkSystem> power;

    /** Only the published topology may supply network membership. */
    public ComponentTruthContributor(ComponentRegistry registry, SubsystemCatalog catalog, PowerNetworkSystem power) {
        this(registry, catalog, DEFAULT_SCAN_LIMIT, Optional.of(power));
    }

    /**
     * @param registry the authoritative component registry
     * @param catalog how components are classified
     */
    public ComponentTruthContributor(ComponentRegistry registry, SubsystemCatalog catalog) {
        this(registry, catalog, DEFAULT_SCAN_LIMIT);
    }

    /**
     * @param registry the authoritative component registry
     * @param catalog how components are classified
     * @param scanLimit how many components one scan reads, positive
     */
    public ComponentTruthContributor(
            ComponentRegistry registry, SubsystemCatalog catalog, int scanLimit) {
        this(registry, catalog, scanLimit, Optional.empty());
    }

    private ComponentTruthContributor(ComponentRegistry registry, SubsystemCatalog catalog, int scanLimit,
            Optional<PowerNetworkSystem> power) {
        this.power = power;
        this.registry = Objects.requireNonNull(registry, "registry");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        if (scanLimit < 1) {
            throw new IllegalArgumentException("scan limit must be positive, got " + scanLimit);
        }
        this.scanLimit = Math.min(scanLimit, DEFAULT_SCAN_LIMIT);
        this.index = new SubsystemSurveyIndex(registry, catalog);
    }

    /**
     * The subsystems a deep scan of this ship resolves, in the order they are disclosed.
     *
     * <p>The sweep records this list against the observer so that a later subsystem selection
     * resolves to the component the scan actually found. It is derived rather than stored, so it
     * can never disagree with the registry.
     *
     * @param ship the target
     * @return the ordered identities, at most the matrix's inventory cap
     */
    public List<SubsystemIdentity> subsystemsOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return identities(scan(ship, Optional.empty()));
    }

    /** The same bounded read supplies both the reduced fields and the server's index into them. */
    record Scan(List<ComponentRecord> records, Optional<SurveyRegion> region, int offset, long generation) {
        Scan(List<ComponentRecord> records, Optional<SurveyRegion> region) {
            this(records, region, 0, 0);
        }
    }

    Scan scan(ShipKey ship, Optional<SurveyRegion> region) {
        return new Scan(index.window(ship, scanLimit, region), region);
    }

    Scan panelScan(ShipKey ship, Optional<SurveyRegion> region, SurveyDetail pass) {
        return index.panel(ship, scanLimit, region, pass);
    }

    SurveyDetail detail(Scan scan) {
        int reported = DisclosureMatrix.INSTANCE.row(KnowledgeField.SUBSYSTEM_INVENTORY).maximumEntries();
        if (scan.records().size() <= reported && scan.offset() == 0) {
            return SurveyDetail.EMPTY;
        }
        var cells = new ArrayList<SurveyDetail.Cell>();
        for (int i = reported; i < scan.records().size(); i++) {
            var part = scan.records().get(i);
            cells.add(SurveyDetail.Cell.of(i + scan.offset(), part, catalog.classify(registry, part)));
        }
        return new SurveyDetail(cells, 0, scan.offset(), scan.generation());
    }

    List<SubsystemIdentity> identities(Scan scan) {
        List<ComponentRecord> window = resolvedWindow(scan.records());
        Set<ComponentKey> mounts = disclosedMounts(scan);
        Set<ComponentKey> weakness = disclosedWeakness(window, scan.region());
        List<SubsystemIdentity> identities = new ArrayList<>(window.size());
        for (int index = 0; index < window.size(); index++) {
            ComponentRecord record = window.get(index);
            identities.add(new SubsystemIdentity(
                    index,
                    record.key(),
                    record.revision(),
                    catalog.classify(registry, record),
                    record.placement().cell(),
                    mounts.contains(record.key()),
                    weakness.contains(record.key())));
        }
        return List.copyOf(identities);
    }

    /**
     * Exactly the mounts whose cells {@code WEAPON_MOUNT_CELLS} carries, in the same order and
     * under the same cap {@link #contributeWeapons} uses. Derived from one place so the set an
     * observer is entitled to aim at cannot drift from the set they were actually told about.
     *
     * @param ship the target
     * @return the disclosed mounts
     */
    private Set<ComponentKey> disclosedMounts(Scan scan) {
        int cap = DisclosureMatrix.INSTANCE.row(KnowledgeField.WEAPON_MOUNT_CELLS).maximumEntries();
        Set<ComponentKey> disclosed = new LinkedHashSet<>();
        for (ComponentRecord mount : orderedMounts(scan)) {
            if (disclosed.size() >= cap) {
                break;
            }
            disclosed.add(mount.key());
        }
        return disclosed;
    }

    /**
     * Exactly the components whose cells {@code STRUCTURAL_WEAKNESS} carries, on the same ordering
     * and cap {@link #contributeWeakness} uses.
     *
     * @param window the components this scan resolved
     * @return the disclosed weak points
     */
    private static Set<ComponentKey> disclosedWeakness(List<ComponentRecord> window,
            Optional<SurveyRegion> region) {
        int cap = DisclosureMatrix.INSTANCE.row(KnowledgeField.STRUCTURAL_WEAKNESS).maximumEntries();
        Set<ComponentKey> disclosed = new LinkedHashSet<>();
        for (ComponentRecord record : orderedWeakness(window, region)) {
            if (disclosed.size() >= cap) {
                break;
            }
            disclosed.add(record.key());
        }
        return disclosed;
    }

    private List<ComponentRecord> orderedMounts(Scan scan) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : resolvedWindow(scan.records())) {
            if (registry.capabilitiesOf(record).contains(WeaponTypes.WEAPON_MOUNT)) {
                mounts.add(record);
            }
        }
        scan.region().ifPresent(region -> mounts.sort(nearestFace(region)));
        return mounts;
    }

    private static Comparator<ComponentRecord> nearestFace(SurveyRegion region) {
        return Comparator.<ComponentRecord>comparingDouble(record ->
                record.placement().cell().centreInModel().minus(region.face()).length())
                .thenComparingLong(record -> record.key().value());
    }

    private static List<ComponentRecord> orderedWeakness(List<ComponentRecord> window,
            Optional<SurveyRegion> region) {
        List<ComponentRecord> damaged = new ArrayList<>();
        for (ComponentRecord record : window) {
            if (healthFraction(record.health()) < 1.0) {
                damaged.add(record);
            }
        }
        damaged.sort(region.map(ComponentTruthContributor::nearestFace).orElseGet(() -> Comparator
                .<ComponentRecord>comparingDouble(record -> healthFraction(record.health()))
                .thenComparingLong(record -> record.key().value())));
        return damaged;
    }

    /**
     * The components one scan resolves, in disclosure order.
     *
     * <p>Bounded by the registry read and then by the matrix's inventory cap, and totally ordered
     * by priority and key so that entry {@code i} means the same component to the truth, to the
     * projection, and to {@link SubsystemIdentity}.
     */
    private List<ComponentRecord> resolvedWindow(List<ComponentRecord> window) {
        int cap = DisclosureMatrix.INSTANCE.row(KnowledgeField.SUBSYSTEM_INVENTORY).maximumEntries();
        return window.size() <= cap ? List.copyOf(window) : List.copyOf(window.subList(0, cap));
    }

    @Override
    public void contribute(ShipKey ship, ScanTier deepest, ShipTruth.Builder builder) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(deepest, "deepest");
        Objects.requireNonNull(builder, "builder");
        if (!deepest.atLeast(ScanTier.BETTER)) {
            // A bare detection is told which fields exist only from the geometry the sweep already
            // measured. Nothing below this tier discloses a weapon or a drive, so reading them
            // would be a capability query per candidate per sweep for output that is discarded.
            return;
        }
        contribute(scan(ship, Optional.empty()), deepest, builder);
    }

    void contribute(Scan scan, ScanTier deepest, ShipTruth.Builder builder) {
        List<ComponentRecord> records = scan.records();
        contributeWeapons(scan, builder);
        contributeEngines(records, builder);
        if (!deepest.atLeast(ScanTier.DEEP)) {
            // Nobody earned an analysis, so nobody can be told the inventory, the health, the
            // cells, the reactor, the topology, or the weak points. Reading them anyway would be
            // a registry window per candidate per sweep paid for output that is discarded.
            return;
        }
        List<ComponentRecord> window = resolvedWindow(records);
        contributeInventory(builder, window);
        contributePower(records, builder);
        contributeWeakness(builder, window, scan.region());
    }

    private void contributeInventory(ShipTruth.Builder builder, List<ComponentRecord> window) {
        long classScale = SubsystemClass.values().length - 1L;
        for (ComponentRecord record : window) {
            builder.scalar(KnowledgeField.SUBSYSTEM_INVENTORY,
                    catalog.classify(registry, record).ordinal(), classScale);
            var cell = record.placement().cell();
            builder.subsystem(cell.x(), cell.y(), cell.z(),
                    record.typeId().equals(dev.voidcraft.domain.launcher.LauncherTypes.LAUNCHER_MOUNT));
            ComponentHealth health = record.health();
            builder.scalar(KnowledgeField.SUBSYSTEM_HEALTH, health.current(), health.maximum());
        }
    }

    private void contributeWeapons(Scan scan, ShipTruth.Builder builder) {
        List<ComponentRecord> ordered = orderedMounts(scan);
        if (ordered.isEmpty()) {
            return;
        }
        builder.scalar(KnowledgeField.WEAPON_PRESENCE, 1L, 1L);
        long classScale = SubsystemClass.values().length - 1L;
        int cellCap = DisclosureMatrix.INSTANCE.row(KnowledgeField.WEAPON_MOUNT_CELLS).maximumEntries();
        int classCap = DisclosureMatrix.INSTANCE.row(KnowledgeField.WEAPON_CLASS).maximumEntries();
        for (int index = 0; index < ordered.size(); index++) {
            ComponentRecord mount = ordered.get(index);
            if (index < classCap) {
                builder.mountClass(catalog.classify(registry, mount).ordinal(), classScale,
                        WeaponTypes.kindOf(mount.typeId()));
            }
            if (index < cellCap) {
                builder.vector(KnowledgeField.WEAPON_MOUNT_CELLS,
                        mount.placement().cell().x(),
                        mount.placement().cell().y(),
                        mount.placement().cell().z());
            }
        }
    }

    /**
     * Drive output is the thrust the hull's actuators can currently produce, which is their rated
     * thrust scaled by what is left of them. A wrecked engine is still installed and still reads as
     * an engine; what a scan sees fall is the output, which is the number that matters to whoever
     * is deciding whether the target can run.
     */
    private void contributeEngines(List<ComponentRecord> records, ShipTruth.Builder builder) {
        List<ComponentRecord> actuators = records.stream().filter(record -> registry.capabilitiesOf(record)
                .contains(ThrusterTypes.PROPULSION_ACTUATOR)).toList();
        if (actuators.isEmpty()) {
            return;
        }
        builder.scalar(KnowledgeField.ENGINE_PRESENCE, 1L, 1L);
        long thrust = 0L;
        for (ComponentRecord actuator : actuators) {
            Optional<ComponentExtension> extension = actuator.extension();
            if (extension.isPresent() && extension.get() instanceof ThrusterExtension propulsion) {
                thrust += Math.round(propulsion.maxThrustNewtons() * healthFraction(actuator.health()));
            }
        }
        builder.scalar(KnowledgeField.ENGINE_OUTPUT_BAND,
                Math.min(thrust, ENGINE_SCALE_NEWTONS), ENGINE_SCALE_NEWTONS);
    }

    /**
     * The scan reads rated generation. Connectivity comes separately from the last published graph,
     * with labels assigned only after checking the observing seat's disclosure rights.
     */
    private void contributePower(List<ComponentRecord> records, ShipTruth.Builder builder) {
        List<ComponentRecord> nodes = records.stream().filter(record -> registry.capabilitiesOf(record)
                .contains(PowerTypes.POWER_CONNECTABLE)).toList();
        if (nodes.isEmpty()) {
            return;
        }
        long generation = 0L;
        for (ComponentRecord node : nodes) {
            if (!node.typeId().equals(PowerTypes.GENERATOR)) {
                continue;
            }
            Optional<ComponentExtension> extension = node.extension();
            if (extension.isPresent() && extension.get() instanceof PowerLinkExtension link) {
                // Declared capacity, not capacity scaled by health: a scan of somebody else's hull
                // resolves the plant they built. Scaling it here would also have made this reading
                // disagree with ShipEmissionSource's reading of the same quantity.
                generation += link.declaredCapacity();
            }
        }
        if (generation > 0L) {
            builder.scalar(KnowledgeField.REACTOR_OUTPUT_EXACT,
                    Math.min(generation, REACTOR_SCALE_CAPACITY), REACTOR_SCALE_CAPACITY);
        }
    }

    Optional<PowerPublishedView> publishedPower(ShipKey ship) {
        return power.filter(system -> system.computed(ship) && !system.dirty(ship))
                .flatMap(system -> system.published(ship));
    }

    /**
     * The weak points are the components that are already hurt, worst first. That makes structural
     * weakness a consequence of the damage the target has actually taken rather than a static
     * property of its design — and it is why the field is gated to {@code WEAPONS}: it is an
     * aiming instruction, not an intelligence datum.
     */
    private static void contributeWeakness(ShipTruth.Builder builder, List<ComponentRecord> window,
            Optional<SurveyRegion> region) {
        int cap = DisclosureMatrix.INSTANCE.row(KnowledgeField.STRUCTURAL_WEAKNESS).maximumEntries();
        List<ComponentRecord> damaged = orderedWeakness(window, region);
        for (int index = 0; index < damaged.size() && index < cap; index++) {
            ComponentRecord record = damaged.get(index);
            builder.vector(KnowledgeField.STRUCTURAL_WEAKNESS,
                    record.placement().cell().x(),
                    record.placement().cell().y(),
                    record.placement().cell().z());
        }
    }

    private static double healthFraction(ComponentHealth health) {
        return health.maximum() == 0 ? 0.0 : (double) health.current() / health.maximum();
    }
}
