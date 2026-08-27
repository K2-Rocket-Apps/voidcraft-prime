package dev.voidcraft.domain.repair;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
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
 * normal low-rating conduit component, so overload, breaker isolation, network publication, and
 * cleanup all travel through the already-authoritative topology path.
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

    /** Expiry is a bounded P8 removal plan, never an out-of-band topology edit. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int expire(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        int committed = 0;
        int examined = 0;
        List<EmergencyCable> due = cables.values().stream()
                .flatMap(byCell -> byCell.values().stream())
                .filter(cable -> cable.expiresAtTick() <= tick.tick())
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
            dirty.remove(ship);
            retired.add(ship);
        }
    }

    private void remove(EmergencyCable cable) {
        cables.computeIfPresent(cable.ship().ship(), (ship, byCell) -> {
            byCell.remove(cable.cell());
            return byCell.isEmpty() ? null : byCell;
        });
        dirty.add(cable.ship().ship());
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
