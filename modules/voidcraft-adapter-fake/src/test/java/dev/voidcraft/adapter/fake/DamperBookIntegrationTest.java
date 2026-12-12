package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.domain.collision.CrewEffects;
import dev.voidcraft.domain.collision.CrewJolt;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.gravity.DamperBook;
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
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.gravity.DamperRatings;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #682 (D6) through the real discovery, power topology and allocation: a served generator's damper takes a
 * pulse off the crew standing in its field, saturates, recovers, and is worth less half-powered and nothing
 * unpowered.
 */
class DamperBookIntegrationTest {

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
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
    }

    @Test
    @DisplayName("a served generator absorbs a pulse, saturates on a second, recovers under power")
    void servedDamperSaturatesAndRecovers() {
        wire();
        DamperBook book = book(GravityPowerPort.ofAllocation(allocation));

        DamperBook.Outcome first = book.pulse(ship, DECK, 10.0, 20.0, 100L);
        assertEquals(generator().key(), first.generator().orElseThrow());
        assertTrue(first.absorption().none(), "10 m/s is within a fresh 15 m/s headroom");
        DamperBook.Outcome second = book.pulse(ship, DECK, 10.0, 20.0, 100L);
        assertEquals(5.0, second.absorption().felt(), 1e-9, "the second hit finds 5 m/s left");

        DamperBook.View now = book.view(ship, 100L).get(0);
        assertEquals(0.0, now.headroom(), 1e-9);
        assertEquals(1.0, now.served(), 1e-9);
        DamperBook.View later = book.view(ship, 100L + 5 * DamperBook.TICKS_PER_SECOND).get(0);
        assertEquals(7.5, later.headroom(), 1e-9, "a tenth of 15 m/s a second, five seconds");
        assertTrue(later.line().startsWith("damper "), later.line());
        assertEquals(2L, book.pulses());
        assertEquals(1L, book.saturated());
    }

    @Test
    @DisplayName("the same ram: healthy, half-powered and unpowered generators give three outcomes")
    void sameRamThreeOutcomes() {
        wire();
        GravityPowerPort real = GravityPowerPort.ofAllocation(allocation);
        double healthy = book(real).pulse(ship, DECK, 12.0, 60.0, 1L).absorption().felt();
        double half = book(halved(real)).pulse(ship, DECK, 12.0, 60.0, 1L).absorption().felt();

        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        solvePower();
        DamperBook.Outcome unpowered = book(real).pulse(ship, DECK, 12.0, 60.0, 1L);

        assertTrue(healthy < half, healthy + " < " + half);
        assertTrue(unpowered.generator().isEmpty(), "an unpowered generator holds nobody and damps nothing");
        assertEquals(12.0, unpowered.absorption().felt(), 1e-9);
        assertTrue(half < unpowered.absorption().felt());
        assertFalse(book(real).view(ship, 1L).get(0).capacity().any());
    }

    @Test
    @DisplayName("one ram: two crew in one field share one charge of its damper, each felt once")
    void crewInOneFieldShareOneCharge() {
        wire();
        DamperBook book = book(GravityPowerPort.ofAllocation(allocation));
        CrewEffects effects = new CrewEffects(book, () -> CrewJolt.Ratings.DEFAULTS);
        EpisodeId episode = new EpisodeId(new DimensionKey("minecraft", "overworld"), ship, Optional.empty(), 1, 1,
                0, new BlockCell(0, 0, 0));
        // A 25 m/s stop in one physics step: 15 m/s for the damper, 10 m/s felt by everyone in its field.
        CrewJolt.Pulse ram = new CrewJolt.Pulse(episode, 1, new ModelVector(0, 0, -25), new ModelVector(0, 0, 0),
                DECK, 1.0 / 60.0);
        ContactEpisodeBook.CrewPulse pulse = new ContactEpisodeBook.CrewPulse(ship, world.handleOf(ship), ram,
                ContactSource.terrain(episode.dimension(), new BlockCell(0, 0, 0)));
        ModelVector up = new ModelVector(0, 1, 0);
        CrewEffects.Crew bridge = new CrewEffects.Crew(UUID.randomUUID(), DECK, up, CrewJolt.Posture.STANDING);
        CrewEffects.Crew aft = new CrewEffects.Crew(UUID.randomUUID(), new ModelPoint(4.5, 10.0, 4.5), up,
                CrewJolt.Posture.SEATED);

        List<CrewEffects.Felt> felt = effects.resolve(pulse, List.of(bridge, aft), 1L);

        assertEquals(2, felt.size());
        assertEquals(15.0, felt.get(0).outcome().absorbed(), 1e-9);
        assertEquals(15.0, felt.get(1).outcome().absorbed(), 1e-9, "the same share, not a second charge");
        assertEquals(CrewJolt.Tier.KNOCKDOWN, felt.get(0).outcome().tier(), "10 m/s standing");
        assertEquals(CrewJolt.Tier.STAGGER, felt.get(1).outcome().tier(), "10 m/s seated is 3.5");
        assertEquals(1L, book.pulses(), "the damper was asked once");
        assertTrue(effects.resolve(pulse, List.of(bridge, aft), 2L).isEmpty(), "a pulse is felt once");
        assertEquals(1L, effects.count(CrewJolt.Tier.KNOCKDOWN));
    }

    private DamperBook book(GravityPowerPort port) {
        return new DamperBook(registry, port, () -> DamperRatings.DEFAULTS,
                DamperBook.TransientPort.proportionalTo(port));
    }

    private static GravityPowerPort halved(GravityPowerPort real) {
        return new GravityPowerPort() {
            @Override
            public boolean powered(ShipKey ship, ComponentKey generator) {
                return real.powered(ship, generator);
            }

            @Override
            public double servedFraction(ShipKey ship, ComponentKey generator) {
                return real.servedFraction(ship, generator) * 0.5;
            }
        };
    }

    private void wire() {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(GRAVITY, GravityGeneratorTypes.GENERATOR_BLOCK));
        drainDiscovery();
        solvePower();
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
