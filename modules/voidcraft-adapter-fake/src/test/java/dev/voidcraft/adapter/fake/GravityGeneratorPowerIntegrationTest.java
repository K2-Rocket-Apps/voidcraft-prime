package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.gravity.ArtificialGravity;
import dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.gravity.GravityPowerPort;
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
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0079 D1 through the real discovery, power topology and allocation: a gravity generator's field
 * is on only while its network serves it, and Engineering can command it like any other load.
 */
class GravityGeneratorPowerIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell GRAVITY = new BlockCell(2, 9, 0);
    /** A point on her deck well inside the generator's 48-block field. */
    private static final ModelPoint DECK = new ModelPoint(6.5, 10.0, 6.5);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private ArtificialGravity gravity;
    private long nextPlan = 700L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        GravityGeneratorTypes.registerInto(types);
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
        GravityGeneratorDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        gravity = new ArtificialGravity(registry, GravityPowerPort.ofAllocation(allocation));
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
    }

    @Test
    @DisplayName("an unconnected generator projects nothing; wired to a supply its field is on; cut off, it is off")
    void theFieldFollowsServedPower() {
        commit(new BlockMutation.SetBlock(GRAVITY, GravityGeneratorTypes.GENERATOR_BLOCK));
        drainDiscovery();
        solvePower();
        assertTrue(gravity.sourceAt(ship, DECK).isEmpty(), "no network serves it: no deck to stand on");

        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        solvePower();
        assertEquals(generator().key(), gravity.sourceAt(ship, DECK).orElseThrow());

        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        solvePower();
        assertTrue(gravity.sourceAt(ship, DECK).isEmpty(), "cut off from its supply, the field drops");
    }

    @Test
    @DisplayName("Engineering can rank a generator like any other load (it sheds with the arrays by default)")
    void engineeringCanCommandAGenerator() {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(GRAVITY, GravityGeneratorTypes.GENERATOR_BLOCK));
        drainDiscovery();
        solvePower();

        var ranked = allocation.setPriority(world.handleOf(ship), generator().key(), PowerPriority.HIGH);

        assertTrue(ranked.isAvailable(), () -> "a generator is a load Engineering commands: " + ranked.fault());
        assertEquals(PowerPriority.HIGH, ranked.orElseThrow());
    }

    @Test
    @DisplayName("a ship moved between two ticks, as a warp moves her, has not dropped her field: nobody knows it yet")
    void aMoveIsNoLossOfGravity() {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(GRAVITY, GravityGeneratorTypes.GENERATOR_BLOCK));
        drainDiscovery();
        solvePower();
        CrewGravityService crew = new CrewGravityService(world.state(), world.blocks(), gravity);
        CrewGravityService.Verdict before = crew.judgeAt(world.handleOf(ship), DECK);
        assertFalse(before.transientUnknown());

        world.suspend(ship);
        world.reload(ship);
        CrewGravityService.Verdict moved = crew.judgeAt(world.handleOf(ship), DECK);
        assertTrue(moved.transientUnknown(), "moved, her power not worked out yet: " + moved);

        solvePower();
        assertEquals(before, crew.judgeAt(world.handleOf(ship), DECK));
        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        solvePower();
        assertEquals(CrewGravityService.Verdict.NO_FIELD, crew.judgeAt(world.handleOf(ship), DECK),
                "a field that is really gone is told at once");
    }

    private ComponentRecord generator() {
        return registry.byCapability(ship, GravityGeneratorTypes.GENERATOR_CAPABILITY).stream().findFirst()
                .orElseThrow();
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(nextPlan++), List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "gravity discovery did not converge");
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
        throw new AssertionError("gravity power topology did not converge");
    }
}
