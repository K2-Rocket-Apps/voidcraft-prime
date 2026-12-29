package dev.voidcraft.bootstrap.power;

import dev.voidcraft.adapter.fabric.computer.ComputerViews;
import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.domain.power.LifeSupportLock;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Builds the Engineering power panel's report from the live power systems. Breakers are numbered as the ship
 * computer and the Automation Console number them, so "breaker 2" is the same breaker on every screen.
 */
public final class PowerPanelProjector {
    private static final int[][] FACES = {{0, 0, 0}, {0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1},
        {0, 0, -1}};
    private static final java.util.Comparator<BlockCell> CELL_ORDER = java.util.Comparator.comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z);

    private final PowerNetworkSystem power;
    private final PowerAllocationSystem allocation;
    private final Function<ShipKey, List<ComputerViews.Fixture>> fixtures;
    private final Function<ShipKey, Optional<CompartmentLookup>> rooms;
    private final Function<ShipKey, Map<BlockCell, String>> names;

    /**
     * @param power the breakers
     * @param allocation the batteries and the lock
     * @param fixtures each ship's numbered fixtures
     * @param rooms each ship's compartments, empty while they are not known
     * @param names each ship's named cells
     */
    public PowerPanelProjector(PowerNetworkSystem power, PowerAllocationSystem allocation,
            Function<ShipKey, List<ComputerViews.Fixture>> fixtures,
            Function<ShipKey, Optional<CompartmentLookup>> rooms, Function<ShipKey, Map<BlockCell, String>> names) {
        this.power = Objects.requireNonNull(power, "power");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.fixtures = Objects.requireNonNull(fixtures, "fixtures");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
        this.names = Objects.requireNonNull(names, "names");
    }

    /**
     * @param ship a ship
     * @return her panel report, empty when she has no power graph
     */
    public Optional<PowerPanelReport> report(ShipKey ship) {
        if (power.graph(ship).isEmpty()) {
            return Optional.empty();
        }
        Map<ComponentKey, PowerNetworkSystem.BreakerRow> rows = power.breakerRows(ship);
        Function<BlockCell, String> label = labels(ship);
        List<PowerPanelReport.Breaker> breakers = new ArrayList<>();
        for (ComputerViews.Fixture fixture : fixtures.apply(ship)) {
            if (fixture.kind() != AutomationActionKind.BREAKER || breakers.size() == PowerPanelReport.MAX_BREAKERS) {
                continue;
            }
            int number = breakers.size() + 1;
            PowerNetworkSystem.BreakerRow row = rows.get(new ComponentKey(fixture.component()));
            // A numbered breaker the graph does not hold yet keeps its number and reads unavailable. The cell is the
            // numbering's own, which an order must name again (PowerPanelOrder version 2).
            breakers.add(row == null
                    ? new PowerPanelReport.Breaker(number, fixture.cell(), label.apply(fixture.cell()), false, true,
                            false, false, BreakerMover.AS_BUILT)
                    : new PowerPanelReport.Breaker(number, fixture.cell(), label.apply(fixture.cell()), row.closed(),
                            row.damaged(), row.autoMayUse(), row.tie(), row.lastBy()));
        }
        long charge = 0;
        long discharge = 0;
        for (PowerNetworkFlow flow : allocation.last(ship).map(view -> List.copyOf(view.flows().values()))
                .orElse(List.of())) {
            charge += flow.storageCharge();
            discharge += flow.storageDischarge();
        }
        LifeSupportLock.Status status = allocation.lifeSupportStatus(ship);
        var lock = new PowerPanelReport.Lock(status.active(), status.overridden(), status.recovering(),
                status.active() ? status.secondsLeft() : 0, Math.min(255, status.lockedNetworks()),
                PowerPanelReport.LockCause.valueOf(status.cause().name()));
        return Optional.of(new PowerPanelReport(ship, power.emergency().mode(ship), breakers,
                Math.max(0, rows.size() - breakers.size()), status.stored(), status.capacity(), status.reserve(),
                (int) Math.min(Integer.MAX_VALUE, charge), (int) Math.min(Integer.MAX_VALUE, discharge), lock));
    }

    /** The name of the room a cell stands in or beside, empty when the compartments or the name are not known. */
    private Function<BlockCell, String> labels(ShipKey ship) {
        return labels(rooms.apply(ship), names.apply(ship));
    }

    /**
     * A breaker's name: of the named cells in the rooms it stands in or beside, the nearest to it, and of two equally
     * near the lower cell (x, then y, then z). So it follows the ship's own geometry, never the order her names were
     * recorded in, which differs from one server run to the next.
     */
    static Function<BlockCell, String> labels(Optional<CompartmentLookup> lookup, Map<BlockCell, String> named) {
        if (lookup.isEmpty() || named.isEmpty()) {
            return cell -> "";
        }
        Map<CompartmentId, List<BlockCell>> byRoom = new HashMap<>();
        named.keySet().forEach(cell -> lookup.get().compartmentAt(cell)
                .ifPresent(room -> byRoom.computeIfAbsent(room, key -> new ArrayList<>()).add(cell)));
        return cell -> {
            BlockCell best = null;
            long bestDistance = Long.MAX_VALUE;
            for (int[] face : FACES) {
                var room = lookup.get().compartmentAt(new BlockCell(cell.x() + face[0], cell.y() + face[1],
                        cell.z() + face[2]));
                for (BlockCell mark : room.map(byRoom::get).orElse(List.of())) {
                    long distance = distanceSquared(cell, mark);
                    if (best == null || distance < bestDistance
                            || distance == bestDistance && CELL_ORDER.compare(mark, best) < 0) {
                        best = mark;
                        bestDistance = distance;
                    }
                }
            }
            return best == null ? "" : PowerPanelReport.label(named.get(best));
        };
    }

    private static long distanceSquared(BlockCell a, BlockCell b) {
        long x = a.x() - b.x();
        long y = a.y() - b.y();
        long z = a.z() - b.z();
        return x * x + y * y + z * z;
    }
}
