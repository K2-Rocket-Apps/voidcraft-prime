package dev.voidcraft.domain.repair;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerLinkLoad;
import dev.voidcraft.model.repair.EmergencyCable;
import dev.voidcraft.model.repair.EmergencyCablePersistEntry;
import dev.voidcraft.model.repair.EmergencyCableShipSnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.function.LongSupplier;

/**
 * Retains only the expiry/maintenance state of physically authored emergency-cable blocks.
 *
 * <p>Power topology remains owned by {@code PowerNetworkSystem}: the cable is discovered as its
 * normal low-rating conduit component, so breaker isolation, network publication, and cleanup all
 * travel through the already-authoritative topology path.
 *
 * <p>Overload is the one risk this system does own, and it owns only the bookkeeping. P5 decides
 * whether a cable's rating refused watts — that is an allocated outcome, not a guess — and
 * {@link #observeOverload(PowerAllocationView)} counts the consecutive ticks it happened. A cable
 * that stays overloaded past its budget is marked failed and burns out through exactly the same
 * bounded P8 removal plan an expired one uses, so a temporary path carries visible risk rather
 * than free capacity. A tick that does not overload a cable clears its count: the risk is
 * sustained overload, not a spike. Counts are live risk rather than durable state and start again
 * at zero after a restart, which is the same tick budget a freshly placed cable would get.
 */
@CalledOn(ThreadRole.GAME)
public final class EmergencyCableSystem implements ShipLifecycleListener {

    private static final Comparator<EmergencyCable> ORDER = Comparator
            .comparingLong(EmergencyCable::expiresAtTick)
            .thenComparing(cable -> cable.ship().ship().value())
            .thenComparingInt(cable -> cable.cell().x())
            .thenComparingInt(cable -> cable.cell().y())
            .thenComparingInt(cable -> cable.cell().z());

    private final EmergencyCableTuning tuning;
    private final ShipBlockPort blocks;
    private final LongSupplier planIds;
    private final Map<ShipKey, Map<BlockCell, EmergencyCable>> cables = new LinkedHashMap<>();
    private final Map<ShipKey, Map<BlockCell, Integer>> overloadTicks = new LinkedHashMap<>();
    private final Map<ShipKey, LinkedHashSet<BlockCell>> failed = new LinkedHashMap<>();
    private final Set<ShipKey> dirty = new LinkedHashSet<>();
    private final Set<ShipKey> retired = new LinkedHashSet<>();

    public EmergencyCableSystem(EmergencyCableTuning tuning, ShipBlockPort blocks, LongSupplier planIds) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.planIds = Objects.requireNonNull(planIds, "planIds");
    }

    /** Records a successful physical placement for its bounded lifetime. */
    public boolean install(ShipHandle ship, BlockCell cell, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(tick, "tick");
        if (!canInstall(ship, cell)) {
            return false;
        }
        Map<BlockCell, EmergencyCable> byCell = cables.computeIfAbsent(ship.ship(), ignored -> new LinkedHashMap<>());
        byCell.put(cell, new EmergencyCable(ship, cell, Math.addExact(tick.tick(), tuning.durationTicks())));
        clearRisk(ship.ship(), cell);
        dirty.add(ship.ship());
        return true;
    }

    /** Whether this server can retain one more physical cable at the exact cell. */
    public boolean canInstall(ShipHandle ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Map<BlockCell, EmergencyCable> byCell = cables.get(ship.ship());
        return (byCell == null || !byCell.containsKey(cell))
                && (byCell == null || byCell.size() < tuning.maxCablesPerShip())
                && cableCount() < tuning.maxCablesServer();
    }

    /** Extends a current cable from the later of its prior expiry or this authoritative tick. */
    public boolean maintain(ShipHandle ship, BlockCell cell, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(tick, "tick");
        Map<BlockCell, EmergencyCable> byCell = cables.get(ship.ship());
        if (byCell == null) {
            return false;
        }
        EmergencyCable existing = byCell.get(cell);
        if (existing == null || !existing.ship().equals(ship)) {
            return false;
        }
        long base = Math.max(existing.expiresAtTick(), tick.tick());
        byCell.put(cell, new EmergencyCable(ship, cell, Math.addExact(base, tuning.durationTicks())));
        dirty.add(ship.ship());
        return true;
    }

    /** Whether a cable remains tracked at the exact live ship incarnation and cell. */
    public boolean contains(ShipHandle ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        EmergencyCable cable = Optional.ofNullable(cables.get(ship.ship()))
                .map(byCell -> byCell.get(cell))
                .orElse(null);
        return cable != null && ship.equals(cable.ship());
    }

    /**
     * Counts one tick of allocated overload against every cable of one ship.
     *
     * <p>Reads a committed allocation and writes no blocks: a cable that runs out of overload
     * budget here is only marked, and burns out in P8 with the rest of the due removals.
     *
     * @param allocation this tick's P5 result for one ship
     * @return cables newly marked as burned out by this tick
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public int observeOverload(PowerAllocationView allocation) {
        Objects.requireNonNull(allocation, "allocation");
        if (!allocation.solvable()) {
            // A degraded solve reports no link loads because it allocated nothing, not because
            // the cables coped. Clearing the count here would let ordinary structure churn —
            // exactly what surrounds a cable — defer the budget indefinitely. Hold it instead.
            return 0;
        }
        ShipKey ship = allocation.ship();
        Map<BlockCell, EmergencyCable> byCell = cables.get(ship);
        if (byCell == null || byCell.isEmpty()) {
            return 0;
        }
        List<PowerLinkLoad> overloaded = allocation.overloadedLinks();
        int burned = 0;
        for (BlockCell cell : List.copyOf(byCell.keySet())) {
            if (!isOverloaded(overloaded, cell)) {
                clearCount(ship, cell);
                continue;
            }
            int ticks = overloadTicks
                    .computeIfAbsent(ship, ignored -> new LinkedHashMap<>())
                    .merge(cell, 1, Integer::sum);
            if (ticks >= tuning.overloadTicksToFailure()
                    && failed.computeIfAbsent(ship, ignored -> new LinkedHashSet<>()).add(cell)) {
                burned++;
            }
        }
        return burned;
    }

    /**
     * Consecutive overloaded ticks one live cable has taken.
     *
     * @param ship the ship
     * @param cell the cable's cell
     * @return zero when the cable is keeping up, is unknown, or has already burned out
     */
    public int overloadTicks(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        return Optional.ofNullable(overloadTicks.get(ship)).map(byCell -> byCell.get(cell))
                .orElse(0);
    }

    /**
     * Whether a cable has spent its overload budget and is waiting for P8 to remove it.
     *
     * @param ship the ship
     * @param cell the cable's cell
     * @return true only between the failing tick and its committed removal
     */
    public boolean burnedOut(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        return Optional.ofNullable(failed.get(ship)).map(cells -> cells.contains(cell))
                .orElse(false);
    }

    /** Expiry is a bounded P8 removal plan, never an out-of-band topology edit. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int expire(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        int committed = 0;
        int examined = 0;
        List<EmergencyCable> due = cables.values().stream()
                .flatMap(byCell -> byCell.values().stream())
                .filter(cable -> cable.expiresAtTick() <= tick.tick()
                        || burnedOut(cable.ship().ship(), cable.cell()))
                .sorted(ORDER)
                .toList();
        for (EmergencyCable cable : due) {
            if (examined >= tuning.maxExpiryCommitsPerTick()) {
                break;
            }
            examined++;
            var sample = blocks.sample(cable.ship(), cable.cell());
            if (!sample.isAvailable()) {
                continue;
            }
            if (!sample.orElseThrow().type().equals(PowerTypes.EMERGENCY_CABLE_BLOCK)) {
                remove(cable);
                continue;
            }
            BlockMutationPlan plan = new BlockMutationPlan(
                    cable.ship(),
                    nextPlanId(),
                    List.of(new BlockMutation.RemoveBlock(cable.cell())));
            if (blocks.commit(plan).isAvailable()) {
                remove(cable);
                committed++;
            }
        }
        return committed;
    }

    /** A bounded live snapshot suitable for diagnostics and deterministic tests. */
    public List<EmergencyCable> snapshot(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return Optional.ofNullable(cables.get(ship)).map(byCell -> byCell.values().stream().sorted(ORDER).toList())
                .orElse(List.of());
    }

    /** Restores durable remaining lifetimes only for cells whose temporary block still exists. */
    public void installSnapshot(
            ShipHandle ship, List<EmergencyCablePersistEntry> snapshot, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(tick, "tick");
        Map<BlockCell, EmergencyCable> byCell = cables.computeIfAbsent(ship.ship(), ignored -> new LinkedHashMap<>());
        boolean discarded = false;
        for (EmergencyCablePersistEntry cable : snapshot) {
            if (byCell.size() >= tuning.maxCablesPerShip() || cableCount() >= tuning.maxCablesServer()) {
                discarded = true;
                break;
            }
            var sample = blocks.sample(ship, cable.cell());
            if (sample.isAvailable() && sample.orElseThrow().type().equals(PowerTypes.EMERGENCY_CABLE_BLOCK)) {
                byCell.put(cable.cell(), new EmergencyCable(
                        ship, cable.cell(), Math.addExact(tick.tick(), cable.remainingTicks())));
            } else {
                discarded = true;
            }
        }
        if (byCell.isEmpty()) {
            cables.remove(ship.ship());
        }
        if (discarded) {
            dirty.add(ship.ship());
        }
    }

    /** Immutable durable snapshots for cable changes since the last acknowledged save. */
    public List<EmergencyCableShipSnapshot> snapshotDirty(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        return dirty.stream().sorted(Comparator.comparingLong(ShipKey::value))
                .map(ship -> snapshotFor(ship, tick))
                .toList();
    }

    /** Acknowledges snapshots only when their live remaining durations still match. */
    public void acknowledge(List<EmergencyCableShipSnapshot> snapshots, TickStamp tick) {
        Objects.requireNonNull(snapshots, "snapshots");
        Objects.requireNonNull(tick, "tick");
        for (EmergencyCableShipSnapshot snapshot : snapshots) {
            if (snapshotFor(snapshot.ship(), tick).equals(snapshot)) {
                dirty.remove(snapshot.ship());
            }
        }
    }

    /** Retired ship ids whose temporary cable files must be removed. */
    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retired);
    }

    /** Acknowledges deletion of retired-ship cable state. */
    public void acknowledgeRetired(Set<ShipKey> ships) {
        retired.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() == ShipLifecycleState.RETIRED) {
            ShipKey ship = transition.after().ship();
            cables.remove(ship);
            overloadTicks.remove(ship);
            failed.remove(ship);
            dirty.remove(ship);
            retired.add(ship);
        }
    }

    private void remove(EmergencyCable cable) {
        cables.computeIfPresent(cable.ship().ship(), (ship, byCell) -> {
            byCell.remove(cable.cell());
            return byCell.isEmpty() ? null : byCell;
        });
        clearRisk(cable.ship().ship(), cable.cell());
        dirty.add(cable.ship().ship());
    }

    private static boolean isOverloaded(List<PowerLinkLoad> overloaded, BlockCell cell) {
        for (PowerLinkLoad load : overloaded) {
            if (load.touches(cell)) {
                return true;
            }
        }
        return false;
    }

    private void clearCount(ShipKey ship, BlockCell cell) {
        overloadTicks.computeIfPresent(ship, (key, byCell) -> {
            byCell.remove(cell);
            return byCell.isEmpty() ? null : byCell;
        });
    }

    private void clearRisk(ShipKey ship, BlockCell cell) {
        clearCount(ship, cell);
        failed.computeIfPresent(ship, (key, cells) -> {
            cells.remove(cell);
            return cells.isEmpty() ? null : cells;
        });
    }

    private int cableCount() {
        return cables.values().stream().mapToInt(Map::size).sum();
    }

    private PlanId nextPlanId() {
        long value = planIds.getAsLong();
        if (value <= 0L) {
            throw new IllegalStateException("emergency cable plan-id source must stay positive");
        }
        return new PlanId(value);
    }

    private EmergencyCableShipSnapshot snapshotFor(ShipKey ship, TickStamp tick) {
        List<EmergencyCablePersistEntry> entries = snapshot(ship).stream()
                .filter(cable -> cable.expiresAtTick() > tick.tick())
                .map(cable -> new EmergencyCablePersistEntry(
                        cable.cell(), cable.expiresAtTick() - tick.tick()))
                .toList();
        return new EmergencyCableShipSnapshot(ship, entries);
    }
}
