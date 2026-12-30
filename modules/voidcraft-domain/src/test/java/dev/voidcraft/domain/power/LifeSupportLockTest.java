package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The life support lock is judged per network, and only on a network that carries air. */
class LifeSupportLockTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final int BATTERY = 102_400;
    private static final int AIR = 24;

    private final LifeSupportLock lock = new LifeSupportLock();

    /** A battery-only side of an opened breaker with no air on it is not locked: there is nothing to save. */
    @Test
    void aBatteryOnlyNetworkWithoutAirIsNotLocked() {
        Ship ship = new Ship().grid(0, 0, false, 80);
        assertEquals(Set.of(), ship.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 1));
        assertFalse(lock.status(SHIP).active());
    }

    @Test
    void aMissionKilledShipLocksEveryBatteryNetwork() {
        Ship ship = new Ship().grid(0, 4_096, true, 80).grid(1, 4_096, true, 80);
        assertEquals(Set.of(net(0), net(1)), ship.select(ShipCombatStatus.MISSION_KILLED, AlertLevel.NOMINAL, 1));
        ship.measure();
        assertEquals(LifeSupportLock.Cause.OUT_OF_THE_FIGHT, lock.status(SHIP).cause());
        assertEquals(2, lock.status(SHIP).lockedNetworks());
    }

    @Test
    void aDeadPlantLocksItsNetworkWhenAirIsOnIt() {
        Ship ship = new Ship().grid(0, 0, true, 80);
        assertEquals(Set.of(net(0)), ship.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 1));
        ship.measure();
        assertEquals(LifeSupportLock.Cause.NO_GENERATION, lock.status(SHIP).cause());
    }

    /** A weak plant behind guns that come first leaves air short; at CRITICAL that locks, below it does not. */
    @Test
    void criticalAndShortOfAirLocks() {
        Ship ship = new Ship().grid(0, 10, true, 4_000);
        assertEquals(Set.of(), ship.select(ShipCombatStatus.OPERATIONAL, AlertLevel.WARNING, 1));
        assertEquals(Set.of(net(0)), ship.select(ShipCombatStatus.OPERATIONAL, AlertLevel.CRITICAL, 2));
        ship.measure();
        assertEquals(LifeSupportLock.Cause.CRITICAL_AIR_SHORT, lock.status(SHIP).cause());
    }

    @Test
    void generationCarryingAirForRecoveryTicksUnlocks() {
        Ship dead = new Ship().grid(0, 0, true, 80);
        assertEquals(Set.of(net(0)), dead.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 1));
        Ship back = new Ship().grid(0, 4_096, true, 80);
        long start = 2;
        for (long tick = start; tick < start + EmergencyPowerController.RECOVERY_TICKS; tick++) {
            assertEquals(Set.of(net(0)), back.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, tick),
                    "still locked at tick " + tick);
        }
        back.measure();
        assertTrue(lock.status(SHIP).recovering(), "recovering while the plant proves itself");
        assertEquals(Set.of(), back.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL,
                start + EmergencyPowerController.RECOVERY_TICKS));
    }

    @Test
    void anOffOrderHoldsUntilRecovery() {
        Ship dead = new Ship().grid(0, 0, true, 80);
        dead.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 1);
        assertTrue(lock.release(SHIP));
        assertFalse(lock.release(SHIP), "nothing left to release");
        assertEquals(Set.of(), dead.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 2), "held off");
        dead.measure();
        assertTrue(lock.status(SHIP).overridden());
        Ship back = new Ship().grid(0, 4_096, true, 80);
        for (long tick = 3; tick <= 3 + EmergencyPowerController.RECOVERY_TICKS; tick++) {
            back.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, tick);
        }
        back.measure();
        assertFalse(lock.status(SHIP).overridden(), "the order ends once power returns");
        assertEquals(Set.of(net(0)), dead.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 500),
                "a later plant loss locks again");
    }

    /** A battery network the normal solve names no flow for reads as no generation, not a crash. */
    @Test
    void flowMissingIsNotAnError() {
        Ship ship = new Ship().grid(0, 4_096, true, 80);
        PowerPublishedView empty = new PowerPublishedView(SHIP, 1L, true, false, Map.of(), Map.of(), Map.of(),
                Map.of(), Map.of());
        PowerAllocationView none = PowerAllocator.allocate(empty, Map.of(), Map.of(), Map.of(), List.of());
        assertEquals(Set.of(net(0)), lock.select(SHIP, 1, ship.view(), ship.index(), none, ship.loads,
                ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, ship::generationOnly));
    }

    /** A plant giving 14 W of the 24 W air needs drains the battery at 10 W: the time left is timed at that. */
    @Test
    void secondsLeftUsesTheBatteryDrainNotTheAirDemand() {
        Ship ship = new Ship().grid(0, 14, true, 0);
        ship.stored.put(battery(0), 20_000);
        assertEquals(Set.of(net(0)), ship.select(ShipCombatStatus.MISSION_KILLED, AlertLevel.NOMINAL, 1));
        PowerAllocationView locked = ship.measure();
        assertEquals(10, locked.flow(net(0)).orElseThrow().storageDischarge());
        long left = locked.stored(battery(0)).orElseThrow();
        assertEquals(left / (10 * 20), lock.status(SHIP).secondsLeft(), "seconds at a 10 W drain");
    }

    /** The status counts every battery's life support reserve, which only the air may draw. */
    @Test
    void theStatusCountsTheLifeSupportReserve() {
        Ship ship = new Ship().grid(0, 0, true, 80).grid(1, 0, true, 80);
        ship.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 1);
        ship.measure();
        assertEquals(2L * dev.voidcraft.model.power.PowerBlockRatings.lifeSupportReserve(BATTERY),
                lock.status(SHIP).reserve());
        assertEquals(2L * BATTERY, lock.status(SHIP).capacity());
    }

    /** While a plant carries the air through the recovery count, the batteries feed nothing: the clock is untimed. */
    @Test
    void aPlantCarryingTheAirLeavesTheClockUntimed() {
        Ship dead = new Ship().grid(0, 0, true, 0);
        assertEquals(Set.of(net(0)), dead.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 1));
        Ship back = new Ship().grid(0, 4_096, true, 0);
        assertEquals(Set.of(net(0)), back.select(ShipCombatStatus.OPERATIONAL, AlertLevel.NOMINAL, 2));
        PowerAllocationView locked = back.measure();
        assertEquals(0, locked.flow(net(0)).orElseThrow().storageDischarge(), "the plant feeds the air");
        assertTrue(lock.status(SHIP).recovering());
        assertEquals(LifeSupportLock.Status.UNTIMED, lock.status(SHIP).secondsLeft(), "no battery is feeding the air");
    }

    private static PowerNetworkId net(int n) {
        return new PowerNetworkId(n + 1L);
    }

    private static PowerNodeId battery(int n) {
        return new PowerNodeId(100L * n + 2);
    }

    /** One ship of separate networks, each a plant and a battery side by side, with air and a gun beside them. */
    private final class Ship {
        final Map<PowerNodeId, PowerNetworkId> networkOf = new LinkedHashMap<>();
        final Map<PowerNetworkId, List<PowerNodeId>> members = new LinkedHashMap<>();
        final Map<PowerNetworkId, PowerNetworkAggregates> aggregates = new LinkedHashMap<>();
        final Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        final List<PowerAttachedLoad> loads = new ArrayList<>();
        final Map<PowerNodeId, Integer> stored = new LinkedHashMap<>();
        Set<PowerNetworkId> last = Set.of();
        PowerPublishedView view;
        PowerAllocator.Index index;

        Ship grid(int n, int generation, boolean air, int gun) {
            PowerNetworkId net = net(n);
            PowerNodeId plant = new PowerNodeId(100L * n + 1);
            PowerNodeId store = battery(n);
            int z = 10 * n;
            contributions.put(plant, new PowerNodeContribution(PowerNodeRole.GENERATOR, generation,
                    new BlockCell(0, 0, z)));
            contributions.put(store, new PowerNodeContribution(PowerNodeRole.STORAGE, BATTERY,
                    new BlockCell(1, 0, z)));
            networkOf.put(plant, net);
            networkOf.put(store, net);
            members.put(net, List.of(plant, store));
            aggregates.put(net, new PowerNetworkAggregates(net, generation, BATTERY, 0, 0, 0, 2));
            stored.put(store, BATTERY);
            if (air) {
                loads.add(new PowerAttachedLoad(new ComponentKey(1_000L + n), new BlockCell(-1, 0, z), AIR,
                        PowerPriority.NORMAL, true));
            }
            if (gun > 0) {
                loads.add(new PowerAttachedLoad(new ComponentKey(2_000L + n), new BlockCell(2, 0, z), gun,
                        PowerPriority.HIGH, false));
            }
            view = null;
            return this;
        }

        PowerPublishedView view() {
            if (view == null) {
                view = new PowerPublishedView(SHIP, 1L, true, false, networkOf, members, aggregates, Map.of(),
                        contributions);
                index = PowerAllocator.index(view);
            }
            return view;
        }

        PowerAllocator.Index index() {
            view();
            return index;
        }

        PowerAllocationView normal() {
            return PowerAllocator.allocate(view(), index(), stored, Map.of(), Map.of(), loads, Map.of());
        }

        PowerAllocationView generationOnly() {
            return PowerAllocator.allocate(view(), Map.of(), Map.of(), Map.of(), loads, Map.of());
        }

        Set<PowerNetworkId> select(ShipCombatStatus status, AlertLevel level, long tick) {
            last = lock.select(SHIP, tick, view(), index(), normal(), loads, status, level, this::generationOnly);
            return last;
        }

        PowerAllocationView measure() {
            PowerAllocationView solved = last.isEmpty() ? normal()
                    : PowerAllocator.allocate(view(), index(), stored, Map.of(), Map.of(), loads, Map.of(), last);
            lock.measure(SHIP, view(), solved, () -> solved);
            return solved;
        }
    }
}
