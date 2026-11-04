package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldEmitterMount;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #131 end to end through the fake Ship API: placed shield emitter blocks become physical
 * emitters {@code ShieldSystem} associates with the region their ship-local position implies,
 * across all six faces and a tie boundary between them; a hull extension that moves the field box
 * reassociates them correctly rather than leaving them pinned to a stale face; power adjacency and
 * recharge/impact behaviour match a fixture-installed emitter exactly; and a broken emitter leaves
 * its region rather than lingering as a stale key.
 *
 * <p>Composes only module edges adapter-fake may use: domain systems and model values, no
 * application driver and no projector. The world's default plate — a 16x16 stone deck at {@code
 * y=8} — fits a {@link dev.voidcraft.model.shield.ShieldFieldGeometry} centred at model {@code (8,
 * 8.5, 8)} with half-extents {@code (9.5, 2.0, 9.5)}; every cell below is chosen against that exact
 * box, at {@code y=7} or {@code y=9} so nothing collides with the plate itself.
 */
class ShieldEmitterPlacementIntegrationTest {

    private static final ComponentHealth HEALTHY = new ComponentHealth(100, 100);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private ShieldPowerSystem shieldPower;
    private IncrementalComponentDiscovery discovery;
    private long plan = 700L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        types.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(
                registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        shields = new ShieldSystem(registry, Optional.empty(), Optional.of(world.blocks()));
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(shields);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.blocks().addStructureListener(shields);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        ShieldDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(
                registry, rules, world.blocks(), world.lifecycle());
        // The fake's initial ship was born ACTIVE before any listener existed; one unload/reload
        // round is the honest way for a late subscriber to observe its lifecycle, exactly as
        // ThrusterPlacementIntegrationTest's own setUp does.
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
        bindFrames();
    }

    @Test
    @DisplayName("a placed emitter associates to the region its ship-local position implies, on all six faces")
    void placingAssociatesToTheImpliedRegionOnEveryFace() {
        assertRegionOf(place(forward()), ShieldRegion.FORWARD);
        assertRegionOf(place(aft()), ShieldRegion.AFT);
        assertRegionOf(place(starboard()), ShieldRegion.STARBOARD);
        assertRegionOf(place(port()), ShieldRegion.PORT);
        assertRegionOf(place(dorsal()), ShieldRegion.DORSAL);
        assertRegionOf(place(ventral()), ShieldRegion.VENTRAL);
    }

    @Test
    @DisplayName("an emitter on the forward-port boundary is FORWARD, matching the hit classifier's tie order")
    void boundaryEmitterFollowsTheDocumentedTieOrder() {
        // (15, 9, 15): offset (7.5, 1.0, 7.5) normalises to (0.789, 0.5, 0.789) — x and z tie for
        // the largest axis, and ShieldRegion.DEFAULT_TIE_ORDER picks FORWARD over PORT, the
        // exact corner ShieldClassificationGoldenTest#positiveCorner already pins for a hit.
        assertRegionOf(place(new BlockCell(15, 9, 15)), ShieldRegion.FORWARD);
    }

    @Test
    @DisplayName("placing an emitter raises SHIELD_STATE and POWER_TOPOLOGY on the cell, not a whole-ship rescan")
    void placementRaisesTheTopicsItsConsumersRead() {
        drainInvalidations();
        place(forward());

        List<TopologyInvalidation> raised = discovery.invalidations().snapshot(key, 64);
        assertFalse(raised.isEmpty(), "placing an emitter told nothing downstream anything");
        assertTrue(raised.stream().anyMatch(entry -> entry.topics().contains(InvalidationTopic.SHIELD_STATE)),
                "nothing told the shield system a region's emitter set may have changed");
        assertTrue(raised.stream().anyMatch(entry -> entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY)),
                "nothing told the power graph a load appeared");
        assertTrue(raised.stream().noneMatch(TopologyInvalidation::wholeShip),
                "one placed block must not invalidate the whole ship: " + raised);
    }

    @Test
    @DisplayName("place, break, and place elsewhere: authorship, association, and removal all follow the block")
    void placeBreakAndReplace() {
        ComponentRecord first = place(starboard());
        assertRegionOf(first, ShieldRegion.STARBOARD);
        assertTrue(discovery.provenanceOf(first.key()).isPresent(),
                "a discovered emitter must record the block it came from");

        commit(new BlockMutation.RemoveBlock(starboard()));
        drainDiscovery();
        bindFrames();
        assertFalse(registry.get(first.key(), key).isAvailable(),
                "breaking the block must remove the component");
        assertFalse(regionContaining(first.key()).isPresent(),
                "a removed emitter must not linger in any region's list");

        ComponentRecord second = place(port());
        assertRegionOf(second, ShieldRegion.PORT);
        assertEquals(1, registry.byCapability(key, ShieldEmitterTypes.SHIELD_EMITTER).size(),
                "the broken emitter must not still be counted");
    }

    @Test
    @DisplayName("placing and breaking an emitter reassociates regions without resetting the crew's colour")
    void reassociationKeepsTheCrewsColour() {
        // The first emitter raises the hull by a deck, which refits the field box. The colour is set
        // after that, so everything below is emitter reassociation alone against an unchanged box —
        // the path a geometry refit does not cover (ShieldSystemTest pins that one).
        ComponentRecord first = place(starboard());
        ShieldBankSnapshot fitted = shields.snapshot(key).orElseThrow();
        shields.setColour(key, fitted.revision(), ShieldColour.VIOLET).orElseThrow();

        ComponentRecord second = place(port());
        ShieldBankSnapshot placed = shields.snapshot(key).orElseThrow();
        assertEquals(fitted.geometry(), placed.geometry(),
                "the port emitter sits inside the existing extent, so this must be reassociation, not a refit");
        assertRegionOf(second, ShieldRegion.PORT);
        assertEquals(ShieldColour.VIOLET, placed.colour(),
                "placing an emitter rebuilt the bank and reset the crew's colour (ADR-0063 D13)");

        commit(new BlockMutation.RemoveBlock(port()));
        drainDiscovery();
        bindFrames();
        ShieldBankSnapshot broken = shields.snapshot(key).orElseThrow();
        assertEquals(fitted.geometry(), broken.geometry());
        assertFalse(regionContaining(second.key()).isPresent(), "the broken emitter must leave its region");
        assertRegionOf(first, ShieldRegion.STARBOARD);
        assertEquals(ShieldColour.VIOLET, broken.colour(),
                "breaking an emitter rebuilt the bank and reset the crew's colour (ADR-0063 D13)");
    }

    @Test
    @DisplayName("power follows adjacency for a placed emitter, exactly as for a fixture-installed one")
    void powerFollowsAdjacencyForPlacedEmitters() {
        commit(
                new BlockMutation.SetBlock(new BlockCell(0, 9, 0), PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 0), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(2, 9, 0), ShieldEmitterTypes.EMITTER_BLOCK));
        drainDiscovery();
        bindFrames();
        drainTopology();
        ComponentRecord adjacent = emitterAt(new BlockCell(2, 9, 0));

        ShieldQuadrantStatus poweredRegion = tickOnce()
                .region(regionContaining(adjacent.key()).orElseThrow())
                .orElseThrow();
        assertTrue(poweredRegion.deliveredWatts() > 0,
                "an emitter face-adjacent to a generator run must be served watts");

        // An isolated emitter, with nothing adjacent, is unpowered.
        place(new BlockCell(15, 9, 15));
        drainTopology();
        ComponentRecord isolated = emitterAt(new BlockCell(15, 9, 15));
        ShieldQuadrantStatus starvedRegion = tickOnce()
                .region(regionContaining(isolated.key()).orElseThrow())
                .orElseThrow();
        assertEquals(0, starvedRegion.deliveredWatts(),
                "an emitter bolted to bare hull with nothing adjacent must be unpowered");
    }

    @Test
    @DisplayName("a hull extension that moves the fitted field box reassociates an unmoved emitter correctly")
    void hullExtensionReassociatesToTheGeometryThatMoved() {
        ComponentRecord emitter = place(port());
        assertRegionOf(emitter, ShieldRegion.PORT);

        // Extending the hull far to port recentres the fitted box near the new block, so the
        // same, unmoved emitter now sits on the box's *starboard* side relative to the new centre. This
        // is Issue #131's ShipFrame/geometry version-bump interaction: the block never moved, but
        // what region it serves is derived from the box, and the box moved.
        commit(new BlockMutation.SetBlock(new BlockCell(100, 8, 8), FakeShipWorld.STONE));
        drainDiscovery();
        bindFrames();

        assertRegionOf(emitter, ShieldRegion.STARBOARD);
    }

    @Test
    @DisplayName("destroying a placed emitter degrades its region's capacity, exactly as ADR-0021 already does")
    void destroyingAnEmitterDegradesOnlyItsOwnRegion() {
        commit(
                new BlockMutation.SetBlock(new BlockCell(0, 9, 0), PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 0), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(2, 9, 0), ShieldEmitterTypes.EMITTER_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(3, 9, 0), ShieldEmitterTypes.EMITTER_BLOCK));
        drainDiscovery();
        bindFrames();
        drainTopology();
        ShieldRegion region = regionContaining(emitterAt(new BlockCell(2, 9, 0)).key()).orElseThrow();
        assertEquals(region, regionContaining(emitterAt(new BlockCell(3, 9, 0)).key()).orElseThrow(),
                "both emitters were placed to classify the same face");
        ShieldQuadrantStatus withTwo = tickOnce().region(region).orElseThrow();
        assertEquals(2, withTwo.operationalEmitters());

        commit(new BlockMutation.RemoveBlock(new BlockCell(3, 9, 0)));
        drainDiscovery();
        bindFrames();
        drainTopology();
        ShieldQuadrantStatus withOne = tickOnce().region(region).orElseThrow();

        // ADR-0021 D2: nominal capacity — and so demand — is emitter-count-derived, recomputed
        // every tick from ShieldPowerMath#nominalCapacity. Delivered watts is not the signal to
        // read here: the allocator ramps a growing demand up over several ticks rather than
        // granting it in one, so a single-tick comparison of what was *delivered* can hold flat
        // across two different demands that both remain under one tick's rate. Capacity and
        // demand have no such ramp; they are this tick's committed consequence of the emitter
        // count, and that is exactly the bounded degradation the criterion asks for.
        assertEquals(1, withOne.operationalEmitters(),
                "the broken emitter must stop counting toward this region at all");
        assertTrue(withOne.nominalCapacityWattTicks() < withTwo.nominalCapacityWattTicks(),
                "destroying one of two emitters on a region must reduce its emitter-derived "
                        + "capacity, the same bounded consequence ADR-0021 already gives a "
                        + "fixture-installed emitter");
        assertTrue(withOne.demandWatts() < withTwo.demandWatts(),
                "a region with fewer operational emitters must ask the allocator for less");
    }

    @Test
    @DisplayName("a block-built emitter and a fixture-installed one produce the same class of recharge and hit outcome")
    void blockBuiltMatchesTheFixtureOracle() {
        // FORWARD, entirely block-built.
        commit(
                new BlockMutation.SetBlock(new BlockCell(0, 9, 15), PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 15), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(2, 9, 15), ShieldEmitterTypes.EMITTER_BLOCK));
        drainDiscovery();
        bindFrames();
        // AFT, an equivalent trunk and one emitter installed the fixture-rig way: registered
        // EXPLICIT and assigned by an explicit ShieldCommands-style call rather than by position.
        commit(
                new BlockMutation.SetBlock(new BlockCell(0, 9, 0), PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 0), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        ComponentRecord fixtureEmitter = registry.register(
                key,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(2, 9, 0), new ModelVector(0, 1, 0)),
                HEALTHY,
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
        long revision = shields.snapshot(key).orElseThrow().revision();
        shields.setEmitters(key, revision, ShieldRegion.AFT, List.of(fixtureEmitter.key()))
                .orElseThrow();
        bindFrames();
        drainTopology();

        ShieldQuadrantStatus blockBuilt = tickOnce().region(ShieldRegion.FORWARD).orElseThrow();
        ShieldQuadrantStatus fixtureInstalled = tickOnce().region(ShieldRegion.AFT).orElseThrow();
        assertEquals(fixtureInstalled.deliveredWatts(), blockBuilt.deliveredWatts(),
                "one emitter on a matching trunk must be served the same watts whichever way it "
                        + "was registered");

        ShieldImpactOutcome blockBuiltHit = shieldPower.applyTestImpact(
                world.handleOf(key), ShieldRegion.FORWARD, 40, 500, world.tick()).orElseThrow();
        ShieldImpactOutcome fixtureHit = shieldPower.applyTestImpact(
                world.handleOf(key), ShieldRegion.AFT, 40, 500, world.tick()).orElseThrow();
        assertEquals(fixtureHit.absorbedEnergy(), blockBuiltHit.absorbedEnergy(),
                "the same stimulus against an equivalent region must absorb the same energy "
                        + "whichever way its emitter was registered");
        assertEquals(fixtureHit.severity(), blockBuiltHit.severity());
    }

    @Test
    @DisplayName("unload/reload keeps the same component identity and the same region association")
    void unloadReloadPreservesIdentityAndAssociation() {
        ComponentRecord emitter = place(dorsal());
        assertRegionOf(emitter, ShieldRegion.DORSAL);

        world.suspend(key);
        world.reload(key);
        drainDiscovery();
        bindFrames();

        assertEquals(1, registry.byCapability(key, ShieldEmitterTypes.SHIELD_EMITTER).size(),
                "a reload must not duplicate the emitter");
        ComponentRecord reloaded = emitterAt(dorsal());
        assertEquals(emitter.key(), reloaded.key(), "a reload must not mint a new identity");
        assertRegionOf(reloaded, ShieldRegion.DORSAL);
    }

    @Test
    @DisplayName("emitters a player sets on top of the deck anywhere on it all help Dorsal and stack its capacity")
    void placedEmittersAcrossTheWholeDeckAllServeDorsal() {
        // ADR-0048 Amendment 1, the owner's case: emitters stacked on a hull's top. By position alone the deck's edges
        // and corners classify PORT, STARBOARD, FORWARD and AFT (offset normalised by the box), so a Dorsal face grew
        // only by the emitters near its middle. Placed by a player, each is on top of the deck, so each helps Dorsal.
        world.sectionReads(true);
        List<ComponentRecord> placed = new java.util.ArrayList<>();
        for (int x = 0; x <= 15; x += 3) {
            for (int z = 0; z <= 15; z += 3) {
                placed.add(placeByHand(new BlockCell(x, 9, z)));
            }
        }
        for (ComponentRecord emitter : placed) {
            assertRegionOf(emitter, ShieldRegion.DORSAL);
        }
        ShieldQuadrantStatus dorsal = tickOnce().region(ShieldRegion.DORSAL).orElseThrow();
        assertEquals(36, dorsal.operationalEmitters(), "every emitter on the deck is one of Dorsal's");
        assertEquals(36 * ShieldTuning.defaults().perEmitterCapacityWattTicks(), dorsal.nominalCapacityWattTicks(),
                "and each adds a standard emitter's capacity: nothing caps a face's stack");
        for (ShieldRegion side : List.of(ShieldRegion.FORWARD, ShieldRegion.AFT, ShieldRegion.PORT,
                ShieldRegion.STARBOARD, ShieldRegion.VENTRAL)) {
            assertTrue(shields.snapshot(key).orElseThrow().region(side).emitters().isEmpty(),
                    side + " took an emitter that was put on the deck's top");
        }
    }

    @Test
    @DisplayName("a placed emitter beside the deck or under it helps that side; an unplaced one keeps its position")
    void placedEmittersHelpTheSideTheyAreOn() {
        world.sectionReads(true);
        assertRegionOf(placeByHand(new BlockCell(16, 8, 8)), ShieldRegion.PORT);
        assertRegionOf(placeByHand(new BlockCell(8, 8, 16)), ShieldRegion.FORWARD);
        assertRegionOf(placeByHand(new BlockCell(3, 7, 12)), ShieldRegion.VENTRAL);
        // The control: an emitter no player placed (a generated hull's, an older world's) is exactly where it was.
        assertRegionOf(place(new BlockCell(15, 9, 8)), ShieldRegion.PORT);
        assertRegionOf(place(new BlockCell(0, 9, 3)), ShieldRegion.STARBOARD);
    }

    @Test
    @DisplayName("cutting the deck from under a placed emitter re-reads the face it is on, with no component event")
    void changingTheHullAroundAPlacedEmitterReassociatesIt() {
        world.sectionReads(true);
        BlockCell edge = new BlockCell(15, 9, 8);
        assertRegionOf(placeByHand(edge), ShieldRegion.DORSAL);
        // Take away the deck beneath it and beside it, leaving deck within reach only on its -Z side: it now sits
        // beyond the deck's forward edge and helps Forward (by position alone it would be Port), though its own block
        // never changed.
        List<BlockMutation> cut = new java.util.ArrayList<>();
        for (int x = 11; x <= 15; x++) {
            for (int z = 7; z <= 12; z++) {
                cut.add(new BlockMutation.RemoveBlock(new BlockCell(x, 8, z)));
            }
        }
        commit(cut.toArray(BlockMutation[]::new));
        drainDiscovery();
        bindFrames();
        assertRegionOf(emitterAt(edge), ShieldRegion.FORWARD);
        assertEquals(1, registry.byCapability(key, ShieldEmitterTypes.SHIELD_EMITTER).size());
    }

    private void assertRegionOf(ComponentRecord emitter, ShieldRegion expected) {
        ShieldRegion actual = regionContaining(emitter.key()).orElseThrow(
                () -> new AssertionError(emitter.placement().cell() + " was not associated with any region"));
        assertEquals(expected, actual,
                emitter.placement().cell() + " should have associated with " + expected);
    }

    private Optional<ShieldRegion> regionContaining(ComponentKey emitter) {
        var bank = shields.snapshot(key).orElseThrow();
        for (ShieldRegion region : ShieldRegion.values()) {
            if (bank.region(region).emitters().contains(emitter)) {
                return Optional.of(region);
            }
        }
        return Optional.empty();
    }

    private ComponentRecord emitterAt(BlockCell cell) {
        return registry.byCapability(key, ShieldEmitterTypes.SHIELD_EMITTER).stream()
                .filter(record -> record.placement().cell().equals(cell))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no emitter at " + cell));
    }

    private ComponentRecord place(BlockCell cell) {
        commit(new BlockMutation.SetBlock(cell, ShieldEmitterTypes.EMITTER_BLOCK));
        drainDiscovery();
        bindFrames();
        return emitterAt(cell);
    }

    /** Puts an emitter down the way a player does: its block remembers it was placed (ADR-0048 Amendment 1). */
    private ComponentRecord placeByHand(BlockCell cell) {
        commit(new BlockMutation.SetBlock(cell, ShieldEmitterTypes.EMITTER_BLOCK, Optional.empty(),
                BlockProperties.of(java.util.Map.of(ShieldEmitterMount.PLACED_PROPERTY, "true"))));
        drainDiscovery();
        bindFrames();
        return emitterAt(cell);
    }

    private void bindFrames() {
        shields.bindActiveFrames(world.directory(), world.state(), world.tick());
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                        world.handleOf(key), new PlanId(plan++), List.of(mutations)))
                .orElseThrow();
    }

    private int drainDiscovery() {
        int passes = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            if (++passes > 10_000) {
                throw new AssertionError("discovery did not converge");
            }
        }
        return passes;
    }

    private void drainInvalidations() {
        while (discovery.invalidations().poll().isPresent()) {
            // Emptied so a later assertion sees only what the placement under test raised.
        }
    }

    private PowerPublishedView drainTopology() {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = power.published(key).orElse(null);
            if (view != null && !view.dirty() && !power.dirty(key)) {
                return view;
            }
            power.pumpTopology();
        }
        throw new AssertionError("power topology did not converge");
    }

    private ShieldPowerView tickOnce() {
        world.advanceTick();
        shieldPower.declareDemand(world.handleOf(key), world.tick());
        power.pumpTopology();
        allocation.solve(world.handleOf(key), world.tick());
        ShieldPowerView view = shieldPower.step(world.handleOf(key), world.tick()).orElseThrow();
        shieldPower.commitQueued(world.handleOf(key), world.tick());
        return view;
    }

    /** A cell that classifies FORWARD against the fitted plate geometry (centre z + large offset). */
    private static BlockCell forward() {
        return new BlockCell(8, 9, 15);
    }

    private static BlockCell aft() {
        return new BlockCell(8, 9, 0);
    }

    private static BlockCell starboard() {
        return new BlockCell(0, 9, 8);
    }

    private static BlockCell port() {
        return new BlockCell(15, 9, 8);
    }

    private static BlockCell dorsal() {
        return new BlockCell(8, 9, 8);
    }

    private static BlockCell ventral() {
        return new BlockCell(8, 7, 8);
    }
}
