package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.computer.ComputerCoreDiscoveryRules;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.computer.ComputerPowerPort;
import dev.voidcraft.domain.computer.ShipComputers;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.ComputerCoreRatings;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0136 D2 through the real discovery, power topology and allocation: a ship's computer is available only while a
 * core is intact and served, damage short of destruction leaves it running, any one core is enough, the server can
 * switch it off, and a reload of the same blocks re-derives the same answer.
 */
class ComputerCorePowerIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    private static final BlockCell SPARE_CORE = new BlockCell(0, 9, 1);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private ShipComputers computers;
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private long nextPlan = 900L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        ComputerCoreTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        ComputerCoreDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        computers = new ShipComputers(registry, ComputerPowerPort.ofAllocation(allocation), enabled::get);
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
    }

    @Test
    @DisplayName("no core aboard: NO_CORE, never a default of 'working'")
    void aShipWithoutACoreHasNoComputer() {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK));
        drainDiscovery();
        solvePower();

        assertEquals(ComputerStatus.NO_CORE, computers.statusOf(ship));
    }

    @Test
    @DisplayName("an unconnected core is UNPOWERED; wired to a supply it is OPERATIONAL; cut off, UNPOWERED again")
    void availabilityFollowsServedPower() {
        commit(new BlockMutation.SetBlock(CORE, ComputerCoreTypes.CORE_BLOCK));
        drainDiscovery();
        solvePower();
        ComputerStatus unfed = computers.statusOf(ship);
        assertEquals(ComputerAvailability.UNPOWERED, unfed.availability());
        assertEquals(1, unfed.cores());
        assertEquals(1, unfed.inService());
        assertEquals(0, unfed.served());

        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        solvePower();
        ComputerStatus fed = computers.statusOf(ship);
        assertEquals(ComputerAvailability.OPERATIONAL, fed.availability());
        assertEquals(1000, fed.bestHealthPermille());
        assertFalse(fed.damaged());

        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        solvePower();
        assertEquals(ComputerAvailability.UNPOWERED, computers.statusOf(ship).availability(),
                "cut off from its supply, the computer goes silent");
    }

    @Test
    @DisplayName("the core asks for exactly its rated draw from the allocator")
    void theCoreIsAContinuousLoadAtItsRating() {
        wireOneCore();
        var share = allocation.last(ship).orElseThrow().attached().get(core().key());
        assertEquals(ComputerCoreRatings.POWER_DRAW_WATTS, share.demand());
        assertEquals(ComputerCoreRatings.POWER_DRAW_WATTS, share.served());
    }

    @Test
    @DisplayName("a damaged core keeps running and says so; a destroyed core takes the computer with it")
    void damageThenDestruction() {
        wireOneCore();
        ComponentRecord core = core();
        damage(core, new ComponentHealth(40, core.health().maximum()), ComponentOperatingState.DEGRADED);
        solvePower();
        ComputerStatus hurt = computers.statusOf(ship);
        assertEquals(ComputerAvailability.OPERATIONAL, hurt.availability());
        assertTrue(hurt.damaged());
        assertEquals(400, hurt.bestHealthPermille());

        damage(core(), new ComponentHealth(0, core.health().maximum()), ComponentOperatingState.DESTROYED);
        solvePower();
        ComputerStatus gone = computers.statusOf(ship);
        assertEquals(ComputerAvailability.DESTROYED, gone.availability());
        assertEquals(0, gone.inService());
    }

    @Test
    @DisplayName("an inoperative core is out of service even with health left")
    void anInoperativeCoreIsOutOfService() {
        wireOneCore();
        ComponentRecord core = core();
        damage(core, core.health(), ComponentOperatingState.INOPERATIVE);
        solvePower();
        assertEquals(ComputerAvailability.DESTROYED, computers.statusOf(ship).availability());
    }

    @Test
    @DisplayName("any one serving core is enough: losing one of two leaves the computer up")
    void redundantCores() {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(CORE, ComputerCoreTypes.CORE_BLOCK),
                new BlockMutation.SetBlock(SPARE_CORE, ComputerCoreTypes.CORE_BLOCK));
        drainDiscovery();
        solvePower();
        assertEquals(2, computers.statusOf(ship).served());

        ComponentRecord first = registry.byCapability(ship, ComputerCoreTypes.CORE_CAPABILITY).get(0);
        damage(first, new ComponentHealth(0, first.health().maximum()), ComponentOperatingState.DESTROYED);
        solvePower();
        ComputerStatus status = computers.statusOf(ship);
        assertEquals(ComputerAvailability.OPERATIONAL, status.availability());
        assertEquals(2, status.cores());
        assertEquals(1, status.inService());
    }

    @Test
    @DisplayName("the server's switch wins over a working core")
    void theServerCanSwitchItOff() {
        wireOneCore();
        enabled.set(false);
        assertEquals(ComputerStatus.DISABLED, computers.statusOf(ship));
        enabled.set(true);
        assertEquals(ComputerAvailability.OPERATIONAL, computers.statusOf(ship).availability());
    }

    @Test
    @DisplayName("Engineering can rank a core like any other load (it sheds with the arrays by default)")
    void engineeringCanCommandACore() {
        wireOneCore();
        var ranked = allocation.setPriority(world.handleOf(ship), core().key(), PowerPriority.HIGH);
        assertTrue(ranked.isAvailable(), () -> "a core is a load Engineering commands: " + ranked.fault());
        assertEquals(PowerPriority.HIGH, ranked.orElseThrow());
    }

    @Test
    @DisplayName("a reload rediscovers the same blocks and re-derives the same availability: nothing to go stale")
    void aReloadRederivesTheSameAnswer() {
        wireOneCore();
        ComputerStatus before = computers.statusOf(ship);

        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
        solvePower();

        assertEquals(before, computers.statusOf(ship));
    }

    private void wireOneCore() {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(CORE, ComputerCoreTypes.CORE_BLOCK));
        drainDiscovery();
        solvePower();
        assertEquals(ComputerAvailability.OPERATIONAL, computers.statusOf(ship).availability());
    }

    private ComponentRecord core() {
        return registry.byCapability(ship, ComputerCoreTypes.CORE_CAPABILITY).stream().findFirst().orElseThrow();
    }

    private void damage(ComponentRecord record, ComponentHealth health, ComponentOperatingState state) {
        registry.update(record.key(), ship, record.revision(), health, state, record.extension(),
                ComponentCause.DAMAGE, world.tick()).orElseThrow();
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(nextPlan++), List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "computer discovery did not converge");
        }
    }

    private void solvePower() {
        for (int attempts = 0; attempts < 1_000; attempts++) {
            if (power.published(ship).isPresent() && !power.dirty(ship)) {
                allocation.solve(world.handleOf(ship), world.tick()).orElseThrow();
                return;
            }
            power.pumpTopology();
        }
        throw new AssertionError("computer power topology did not converge");
    }
}
