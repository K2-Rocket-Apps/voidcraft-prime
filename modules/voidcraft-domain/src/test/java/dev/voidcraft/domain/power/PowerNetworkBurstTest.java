package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #15 burst behaviour at the component-integration layer: a damage burst converges to the
 * oracle under the per-tick budget, and randomized physical edit sequences never diverge from a
 * full-rebuild oracle fed the same history. Counters, not wall clock, are asserted — ADR-0003
 * budget claims stay on the reference server.
 */
class PowerNetworkBurstTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerTopologyScheduler scheduler;
    private PowerNetworkSystem system;
    private ComponentRegistry oracleRegistry;
    private PowerNetworkSystem oracleSystem;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        registry = new ComponentRegistry(PowerTypes.catalog());
        scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        system = new PowerNetworkSystem(registry, scheduler);
        registry.addListener(system);
        oracleRegistry = new ComponentRegistry(PowerTypes.catalog());
        oracleSystem = new PowerNetworkSystem(oracleRegistry, new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), FullRebuildOracle::new));
        oracleRegistry.addListener(oracleSystem);
    }

    @Test
    @DisplayName("a 60-component damage burst converges bounded and matches the oracle")
    void damageBurstConverges() {
        ShipKey ship = admitBoth(1);
        List<ComponentRecord> live = new ArrayList<>();
        List<ComponentRecord> mirror = new ArrayList<>();
        for (int x = 0; x < 30; x++) {
            for (int z = 0; z < 4; z++) {
                BlockCell cell = new BlockCell(x, 0, z);
                live.add(register(registry, ship, cell));
                mirror.add(register(oracleRegistry, ship, cell));
            }
        }
        drainBoth(ship);

        Random random = new Random(20260815L);
        for (int i = 0; i < 60; i++) {
            int victim = random.nextInt(live.size());
            damage(registry, live.get(victim));
            damage(oracleRegistry, mirror.get(victim));
        }
        int pumps = drainBoth(ship);
        assertTrue(pumps < 200, "burst did not converge in a bounded pump count: " + pumps);
        assertAgrees(ship);
    }

    @Test
    @DisplayName("randomized add/damage/repair/remove sequences never diverge from the oracle")
    void randomizedEditsMatchOracle() {
        ShipKey ship = admitBoth(2);
        Random random = new Random(4242L);
        List<ComponentRecord> live = new ArrayList<>();
        List<ComponentRecord> mirror = new ArrayList<>();
        for (int step = 0; step < 300; step++) {
            int action = random.nextInt(4);
            if (action == 0 || live.isEmpty()) {
                BlockCell cell = new BlockCell(random.nextInt(12), 0, random.nextInt(12));
                if (occupied(cell, live)) {
                    continue;
                }
                live.add(register(registry, ship, cell));
                mirror.add(register(oracleRegistry, ship, cell));
            } else {
                int index = random.nextInt(live.size());
                if (action == 1) {
                    damage(registry, live.get(index));
                    damage(oracleRegistry, mirror.get(index));
                } else if (action == 2) {
                    repair(registry, live.get(index));
                    repair(oracleRegistry, mirror.get(index));
                } else {
                    remove(registry, live.remove(index));
                    remove(oracleRegistry, mirror.remove(index));
                }
            }
            if (step % 25 == 0) {
                drainBoth(ship);
                assertAgrees(ship);
            }
        }
        drainBoth(ship);
        assertAgrees(ship);
    }

    private boolean occupied(BlockCell cell, List<ComponentRecord> live) {
        for (ComponentRecord record : live) {
            if (record.placement().cell().equals(cell)) {
                return true;
            }
        }
        return false;
    }

    private ShipKey admitBoth(long key) {
        admit(oracleSystem, key);
        return admit(system, key);
    }

    private ShipKey admit(PowerNetworkSystem target, long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        target.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        target.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        return ship;
    }

    private ComponentRecord register(ComponentRegistry target, ShipKey ship, BlockCell cell) {
        return target.register(
                ship,
                PowerTypes.CONDUIT,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.CONDUIT, 0, 16, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private void damage(ComponentRegistry target, ComponentRecord record) {
        ComponentRecord live = target.get(record.key(), record.ship()).orElseThrow();
        if (live.operatingState() != ComponentOperatingState.OPERATIONAL) {
            return;
        }
        target.update(
                live.key(),
                live.ship(),
                live.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.INOPERATIVE,
                live.extension(),
                ComponentCause.DAMAGE,
                stamp()).orElseThrow();
    }

    private void repair(ComponentRegistry target, ComponentRecord record) {
        ComponentRecord live = target.get(record.key(), record.ship()).orElseThrow();
        if (live.operatingState() == ComponentOperatingState.OPERATIONAL) {
            return;
        }
        target.update(
                live.key(),
                live.ship(),
                live.revision(),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                live.extension(),
                ComponentCause.REPAIR,
                stamp()).orElseThrow();
    }

    private void remove(ComponentRegistry target, ComponentRecord record) {
        ComponentRecord live = target.get(record.key(), record.ship()).orElseThrow();
        target.remove(
                live.key(), live.ship(), live.revision(), ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }

    private int drainBoth(ShipKey ship) {
        int pumps = drainOn(oracleSystem, ship);
        return Math.max(pumps, drainOn(system, ship));
    }

    private int drainOn(PowerNetworkSystem target, ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = target.published(ship).orElse(null);
            if (view != null && !view.dirty() && !target.dirty(ship)) {
                return i;
            }
            target.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    private void assertAgrees(ShipKey ship) {
        assertEquals(
                oracleSystem.published(ship).orElseThrow().checksum(),
                system.published(ship).orElseThrow().checksum(),
                "incremental partition diverged from the full-rebuild oracle");
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
