package dev.voidcraft.domain.hazard;

import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.CombustionConditions;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Bounded server-authoritative fire state seeded only by committed physical damage.
 *
 * <p>A damage observer deliberately queues no mutation: P8 has already committed the plan, and
 * P6 advances only this retained state. That keeps an aborted damage plan from creating a fire,
 * avoids a whole-ship scan, and leaves a later suppression/repair command on the same task surface
 * as Issue #30 bulkheads.
 */
@CalledOn(ThreadRole.GAME)
public final class HazardSystem implements
        ComponentListener, DamageCommitObserver, ShipLifecycleListener, HazardViewSource {

    private static final Comparator<BlockCell> CELL_ORDER = Comparator
            .comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y)
            .thenComparingInt(BlockCell::z);

    private final HazardTuning tuning;
    private final HazardEnvironment environment;
    private final HazardSpreadPort spread;
    private final Optional<ComponentRegistry> components;
    private final Optional<HazardBlockDamagePort> blockDamage;
    private final Map<ShipKey, ShipWork> ships = new LinkedHashMap<>();
    private final Set<ShipKey> dirty = new LinkedHashSet<>();
    private final Set<ShipKey> retired = new LinkedHashSet<>();

    public HazardSystem(HazardTuning tuning) {
        this(
                tuning,
                (ship, cell) -> new CombustionConditions(true, 1.0, Double.MAX_VALUE),
                (ship, cell, limit) -> List.of(), Optional.empty(), Optional.empty());
    }

    public HazardSystem(HazardTuning tuning, HazardEnvironment environment) {
        this(tuning, environment, (ship, cell, limit) -> List.of(), Optional.empty(), Optional.empty());
    }

    public HazardSystem(
            HazardTuning tuning, HazardEnvironment environment, HazardSpreadPort spread) {
        this(tuning, environment, spread, Optional.empty(), Optional.empty());
    }

    public HazardSystem(
            HazardTuning tuning,
            HazardEnvironment environment,
            HazardSpreadPort spread,
            Optional<ComponentRegistry> components) {
        this(tuning, environment, spread, components, Optional.empty());
    }

    public HazardSystem(
            HazardTuning tuning,
            HazardEnvironment environment,
            HazardSpreadPort spread,
            Optional<ComponentRegistry> components,
            Optional<HazardBlockDamagePort> blockDamage) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.spread = Objects.requireNonNull(spread, "spread");
        this.components = Objects.requireNonNull(components, "components");
        this.blockDamage = Objects.requireNonNull(blockDamage, "blockDamage");
    }

    @Override
    @CalledIn(TickPhase.P8_COMMIT)
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        double ignition = switch (plan.kind()) {
            case BLAST -> 0.9;
            case RAY, SECONDARY_BLAST -> 0.55;
            case CONTACT, ENVIRONMENT -> 0;
        };
        if (ignition == 0) {
            return;
        }
        ShipWork work = ships.computeIfAbsent(plan.ship().ship(), ignored -> new ShipWork());
        if (work.lifecycle != ShipLifecycleState.ACTIVE) {
            return;
        }
        List<BlockCell> cells = plan.dirtyCells().stream().distinct().sorted(CELL_ORDER)
                .limit(tuning.maxIgnitionsPerCommit()).toList();
        for (BlockCell cell : cells) {
            if (canIgnite(work, plan.ship().ship(), cell)) {
                ignite(work, cell, ignition, plan.causeRef(), tick);
            }
        }
        while (work.fires.size() > tuning.maxActivePerShip()) {
            work.fires.remove(work.fires.keySet().iterator().next());
            work.exhausted = true;
        }
        dirty.add(plan.ship().ship());
    }

    /**
     * Thermal overload and explosion damage reach this listener through the ordinary component
     * registry. A component only becomes an ignition source after its DAMAGE mutation committed;
     * an alert, a prediction, or a client report cannot create one.
     */
    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event.cause() != ComponentCause.DAMAGE || !(event instanceof ComponentEvent.Updated update)) {
            return;
        }
        ComponentRecord after = update.after();
        if (after.operatingState() != ComponentOperatingState.DESTROYED
                && after.operatingState() != ComponentOperatingState.INOPERATIVE) {
            return;
        }
        ShipWork work = ships.get(after.ship());
        if (work == null || work.lifecycle != ShipLifecycleState.ACTIVE) {
            return;
        }
        if (canIgnite(work, after.ship(), after.placement().cell())) {
            ignite(work, after.placement().cell(), 0.7,
                    "component:" + after.key().value() + ":damage", event.tick());
            dirty.add(after.ship());
        }
    }

    /** Advances only already-active hazards; no block or entity query is performed here. */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = ships.get(ship);
        if (work == null || work.lifecycle != ShipLifecycleState.ACTIVE) {
            return;
        }
        List<BlockCell> extinguished = new ArrayList<>();
        for (Map.Entry<BlockCell, HazardState> entry : work.fires.entrySet()) {
            HazardState prior = entry.getValue();
            CombustionConditions conditions = environment.conditionsAt(ship, prior.cell());
            double decay = sustains(conditions)
                    ? tuning.decayPerTick()
                    : tuning.oxygenStarvedDecayPerTick();
            double next = prior.severity() - decay;
            if (next <= 0.0) {
                extinguished.add(entry.getKey());
            } else {
                entry.setValue(new HazardState(prior.kind(), prior.cell(), next, prior.causeRef(), tick));
            }
        }
        extinguished.forEach(work.fires::remove);
        spread(work, ship, tick);
        stageComponentDamage(work, ship);
        stageBlockDamage(work);
        List<HazardState> hazards = List.copyOf(work.fires.values());
        List<DamageControlTask> tasks = hazards.stream()
                .sorted(Comparator.comparingDouble(HazardState::severity)
                        .reversed()
                        .thenComparing(HazardState::cell, CELL_ORDER))
                .map(hazard -> new DamageControlTask(
                        DamageControlTaskKind.SUPPRESS_HAZARD,
                        hazard.cell(),
                        Optional.empty(),
                        Optional.empty(),
                        hazard.severity(),
                        new DamageControlTaskContext(
                                DamageControlTaskContext.fit(hazard.causeRef()),
                                List.of("hazard:fire"),
                                List.of("reachability:verify"),
                                List.of("voidcraft:fire_suppression"),
                                DamageControlTaskAccessibility.UNKNOWN,
                                "suppress")))
                .toList();
        MaterialState material = new MaterialState(hazards, tasks, work.exhausted);
        if (!material.equals(work.material)) {
            work.version++;
            work.material = material;
            dirty.add(ship);
        }
        work.last = new HazardShipView(ship, tick, work.version, hazards, tasks, work.exhausted);
        work.exhausted = false;
    }

    /**
     * Server-only suppression hook for future repair equipment. It can only remove retained state;
     * it cannot create, intensify, or nominate a client-owned outcome.
     */
    public boolean activeAt(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        ShipWork work = ships.get(ship);
        return work != null && work.lifecycle == ShipLifecycleState.ACTIVE && work.fires.containsKey(cell);
    }

    /** Whether the retained fire at this cell is strong enough to damage machinery this tick. */
    public boolean damagesMachineryAt(ShipKey ship, BlockCell cell) {
        ShipWork work = ships.get(ship);
        if (work == null || work.lifecycle != ShipLifecycleState.ACTIVE) {
            return false;
        }
        HazardState fire = work.fires.get(cell);
        return fire != null && fire.severity() >= tuning.minimumSpreadSeverity();
    }

    /**
     * Server-only suppression hook for future repair equipment. It can only remove retained state;
     * it cannot create, intensify, or nominate a client-owned outcome.
     */
    public boolean suppress(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        ShipWork work = ships.get(ship);
        if (work == null || work.lifecycle != ShipLifecycleState.ACTIVE
                || work.fires.remove(cell) == null) {
            return false;
        }
        dirty.add(ship);
        return true;
    }

    /** P8 applies only component revisions P6 observed; damage races refuse cleanly. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commitComponentDamage(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = ships.get(ship);
        if (work == null || work.lifecycle != ShipLifecycleState.ACTIVE) {
            return 0;
        }
        int committed = 0;
        for (StagedComponentDamage staged : List.copyOf(work.componentDamage.values())) {
            var updated = components.orElseThrow().update(
                    staged.record().key(),
                    ship,
                    staged.record().revision(),
                    staged.health(),
                    staged.state(),
                    staged.record().extension(),
                    ComponentCause.DAMAGE,
                    tick);
            if (updated.isAvailable()) {
                committed++;
            }
        }
        work.componentDamage.clear();
        return committed;
    }

    /** P8 applies bounded, revalidated configured fuel-block burns. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commitBlockDamage(ShipKey ship) {
        ShipWork work = ships.get(Objects.requireNonNull(ship, "ship"));
        if (work == null || work.lifecycle != ShipLifecycleState.ACTIVE || work.handle == null
                || blockDamage.isEmpty() || work.blockDamage.isEmpty()) {
            return 0;
        }
        List<BlockCell> staged = List.copyOf(work.blockDamage);
        work.blockDamage.clear();
        return blockDamage.orElseThrow().damage(work.handle, staged);
    }

    @Override
    public Optional<HazardShipView> last(ShipKey ship) {
        ShipWork work = ships.get(Objects.requireNonNull(ship, "ship"));
        return work == null ? Optional.empty() : Optional.ofNullable(work.last);
    }

    /** Immutable snapshots for P10 persistence; no mutable live collection escapes. */
    public List<HazardShipSnapshot> snapshotDirty() {
        List<HazardShipSnapshot> snapshots = new ArrayList<>();
        for (ShipKey ship : dirty) {
            ShipWork work = ships.get(ship);
            if (work != null && work.lifecycle != ShipLifecycleState.RETIRED) {
                snapshots.add(new HazardShipSnapshot(ship, List.copyOf(work.fires.values())));
            }
        }
        return List.copyOf(snapshots);
    }

    /** Acknowledge only snapshots that match the current retained fire state. */
    public void acknowledge(List<HazardShipSnapshot> snapshots) {
        Objects.requireNonNull(snapshots, "snapshots");
        for (HazardShipSnapshot snapshot : snapshots) {
            ShipWork work = ships.get(snapshot.ship());
            if (work != null && List.copyOf(work.fires.values()).equals(snapshot.hazards())) {
                dirty.remove(snapshot.ship());
            }
        }
    }

    /** Restores a previously validated snapshot after the matching ship becomes active. */
    public void install(HazardShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        ShipWork work = ships.get(snapshot.ship());
        if (work == null || work.lifecycle != ShipLifecycleState.ACTIVE) {
            return;
        }
        work.fires.clear();
        for (HazardState hazard : snapshot.hazards()) {
            if (hazard.kind() == HazardKind.FIRE && work.fires.size() < tuning.maxActivePerShip()) {
                work.fires.put(hazard.cell(), hazard);
            }
        }
        work.material = null;
        dirty.remove(snapshot.ship());
    }

    public Set<ShipKey> trackedShips() {
        return Set.copyOf(ships.keySet());
    }

    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retired);
    }

    public void acknowledgeRetired(Set<ShipKey> ships) {
        retired.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipWork work = ships.computeIfAbsent(transition.after().ship(), ignored -> new ShipWork());
        work.lifecycle = transition.to();
        work.handle = transition.to() == ShipLifecycleState.ACTIVE ? transition.after() : null;
        if (transition.to() == ShipLifecycleState.RETIRED) {
            work.fires.clear();
            work.last = null;
            work.material = null;
            work.componentDamage.clear();
            work.blockDamage.clear();
            dirty.remove(transition.after().ship());
            retired.add(transition.after().ship());
        }
    }

    private record MaterialState(List<HazardState> hazards, List<DamageControlTask> tasks, boolean exhausted) {
    }

    private void ignite(
            ShipWork work, BlockCell cell, double ignition, String causeRef, TickStamp tick) {
        HazardState previous = work.fires.get(cell);
        double severity = previous == null ? ignition : Math.min(1.0, previous.severity() + ignition);
        work.fires.put(cell, new HazardState(HazardKind.FIRE, cell, severity, causeRef, tick));
    }

    private boolean sustains(CombustionConditions conditions) {
        return conditions.known()
                && conditions.oxygenFraction() >= tuning.minimumOxygenFraction()
                && conditions.pressurePascals() >= tuning.minimumPressurePascals();
    }

    private boolean canIgnite(ShipWork work, ShipKey ship, BlockCell cell) {
        return work.handle != null
                && sustains(environment.conditionsAt(ship, cell))
                && spread.ignitable(work.handle, cell);
    }

    private void spread(ShipWork work, ShipKey ship, TickStamp tick) {
        if (work.handle == null || tuning.maximumSpreadsPerTick() == 0) {
            return;
        }
        int remaining = tuning.maximumSpreadsPerTick();
        for (HazardState source : List.copyOf(work.fires.values())) {
            if (remaining == 0 || source.severity() < tuning.minimumSpreadSeverity()
                    || !sustains(environment.conditionsAt(ship, source.cell()))) {
                continue;
            }
            List<BlockCell> targets = spread.targets(work.handle, source.cell(), remaining).stream()
                    .distinct()
                    .sorted(CELL_ORDER)
                    .toList();
            for (BlockCell target : targets) {
                if (remaining == 0 || work.fires.containsKey(target)
                        || work.fires.size() >= tuning.maxActivePerShip()) {
                    break;
                }
                ignite(work, target, tuning.spreadIgnitionSeverity(), source.causeRef(), tick);
                remaining--;
                dirty.add(ship);
            }
        }
    }

    private void stageComponentDamage(ShipWork work, ShipKey ship) {
        if (components.isEmpty()) {
            return;
        }
        int remaining = tuning.maximumComponentDamagesPerTick();
        for (HazardState hazard : work.fires.values()) {
            if (remaining == 0) {
                return;
            }
            if (hazard.severity() < tuning.minimumSpreadSeverity()) {
                continue;
            }
            var nearby = components.orElseThrow().inRegion(ship, BlockRegion.of(hazard.cell()));
            if (!nearby.isAvailable()) {
                continue;
            }
            for (ComponentRecord record : nearby.orElseThrow()) {
                if (remaining == 0) {
                    return;
                }
                if (record.health().current() == 0) {
                    continue;
                }
                if (work.componentDamage.containsKey(record.key())) {
                    continue;
                }
                ComponentHealth nextHealth = record.health().withCurrent(record.health().current() - 1);
                ComponentOperatingState nextState = nextHealth.current() == 0
                        ? ComponentOperatingState.DESTROYED
                        : record.operatingState() == ComponentOperatingState.INOPERATIVE
                                ? ComponentOperatingState.INOPERATIVE
                                : ComponentOperatingState.DEGRADED;
                work.componentDamage.put(record.key(),
                        new StagedComponentDamage(record, nextHealth, nextState));
                remaining--;
            }
        }
    }

    private void stageBlockDamage(ShipWork work) {
        if (blockDamage.isEmpty()) {
            return;
        }
        for (HazardState hazard : work.fires.values()) {
            if (work.blockDamage.size() >= tuning.maximumComponentDamagesPerTick()) {
                return;
            }
            if (hazard.severity() >= tuning.minimumSpreadSeverity()) {
                work.blockDamage.add(hazard.cell());
            }
        }
    }

    private record StagedComponentDamage(
            ComponentRecord record, ComponentHealth health, ComponentOperatingState state) {
    }

    private static final class ShipWork {
        private ShipLifecycleState lifecycle = ShipLifecycleState.UNTRACKED;
        private ShipHandle handle;
        private final LinkedHashMap<BlockCell, HazardState> fires = new LinkedHashMap<>();
        private final LinkedHashMap<ComponentKey, StagedComponentDamage> componentDamage =
                new LinkedHashMap<>();
        private final LinkedHashSet<BlockCell> blockDamage = new LinkedHashSet<>();
        private HazardShipView last;
        private MaterialState material;
        private long version;
        private boolean exhausted;
    }
}
