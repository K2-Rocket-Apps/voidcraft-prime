package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #130 end to end through the fake Ship API: placed thruster blocks become commandable
 * actuators, a rotated one changes the ship's force envelope, a broken one leaves it, and a
 * block-built bank produces the same allocation as the equivalent fixture-installed rig.
 *
 * <p>Composes only module edges adapter-fake may use: domain systems and model values, no
 * application driver and no projector.
 */
class ThrusterPlacementIntegrationTest {

    /**
     * The rig's layout, taken about the plate's real centre of mass at {@code (8, 6.5, 8)}.
     *
     * <p>Geometry is not decoration here. A pair whose members' cell centres straddle the centre
     * of mass in x — cells 7 and 8, centres 7.5 and 8.5 — produces equal and opposite yaw torques
     * that cancel exactly, so an axial demand is answered with axial force and the allocator's
     * answer is the demand rather than whatever a badly conditioned solve converged on. That is
     * the same straddle-the-centre-of-mass rule {@code DevFixtureRig} states for the fixture
     * bank, which is what makes the oracle comparison below a comparison of two rigs rather than
     * of two accidents. {@code ROW_Y} is the layer whose cell centres sit at the centre of mass's
     * own height, so an axial thrust produces no pitch either.
     */
    private static final int ROW_Y = 6;

    /** The two columns whose centres straddle the centre of mass in x. */
    private static final int STARBOARD_COLUMN = 7;
    private static final int PORT_COLUMN = 8;

    /** Where the forward-pushing pair sits, and where the aft-pushing pair sits. */
    private static final int FORE_Z = 5;
    private static final int AFT_Z = 11;

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private PropulsionSystem propulsion;
    private PropulsionCommands commands;
    private IncrementalComponentDiscovery discovery;
    private long plan = 900L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        ThrusterTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(
                registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        propulsion = new PropulsionSystem(registry);
        commands = new PropulsionCommands(propulsion, registry);
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(propulsion);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(propulsion);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        ThrusterDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(
                registry, rules, world.blocks(), world.lifecycle());
        // The fake's initial ship was born ACTIVE before any listener existed; one unload/reload
        // round is the honest way for a late subscriber to observe its lifecycle.
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    @Test
    @DisplayName("placing a thruster authors an actuator whose thrust axis is the block's facing")
    void placingAuthorsAnActuatorOrientedByItsFacing() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();

        ComponentRecord authored = onlyActuator();
        assertEquals(ThrusterTypes.MANEUVERING_THRUSTER, authored.typeId());
        assertEquals(fore(STARBOARD_COLUMN), authored.placement().cell());
        assertEquals(new ModelVector(0, 0, 1), authored.placement().forward(),
                "a nozzle pointing north must push the hull toward +Z");
        assertEquals(1, registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).size());
        assertTrue(discovery.provenanceOf(authored.key()).isPresent(),
                "a discovered component must record the block it came from");
    }

    @Test
    @DisplayName("placing a thruster raises PROPULSION_STATE on the cell, not a whole-ship rescan")
    void placementRaisesTheTopicThePropulsionSystemReads() {
        // The assembly pass this ship was reloaded with left its own whole-ship consequence in
        // the queue, and a later offer coalesces into it. Draining first is what makes the
        // assertion below about the placement rather than about the reload.
        drainInvalidations();
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();

        List<TopologyInvalidation> raised = discovery.invalidations().snapshot(key, 64);
        assertFalse(raised.isEmpty(), "placing a thruster told nothing downstream anything");
        assertTrue(raised.stream().anyMatch(entry ->
                        entry.topics().contains(InvalidationTopic.PROPULSION_STATE)),
                "nothing told the propulsion system its actuator set changed");
        assertTrue(raised.stream().anyMatch(entry ->
                        entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY)),
                "nothing told the power graph a load appeared");
        assertTrue(raised.stream().noneMatch(TopologyInvalidation::wholeShip),
                "one placed block must not invalidate the whole ship: " + raised);
        assertTrue(raised.stream()
                        .filter(entry -> entry.topics().contains(InvalidationTopic.PROPULSION_STATE))
                        .allMatch(entry -> entry.component().isPresent()
                                || entry.region()
                                        .filter(region -> region.contains(fore(STARBOARD_COLUMN))).isPresent()),
                "every actuator invalidation must name the cell or the component: " + raised);
    }

    @Test
    @DisplayName("rotating a placed thruster re-authors it with the new axis")
    void rotatingChangesTheAuthoredAxis() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        ComponentRecord before = onlyActuator();

        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.DOWN);
        drainDiscovery();
        ComponentRecord after = onlyActuator();

        assertEquals(new ModelVector(0, 1, 0), after.placement().forward(),
                "a nozzle turned to point down must push the hull up");
        assertNotEquals(before.key(), after.key(),
                "placement is immutable, so a rotated block is a new component rather than a "
                        + "revalidated one still carrying the old axis");
        assertEquals(1, registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).size(),
                "a rotation must not leave the old actuator behind beside the new one");
    }

    @Test
    @DisplayName("breaking a thruster removes its component and re-solves the feasible set")
    void breakingRemovesTheActuator() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        place(fore(PORT_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        powerEverything();
        assertEquals(2, feasibleCount(forward()));

        commit(new BlockMutation.RemoveBlock(fore(PORT_COLUMN)));
        drainDiscovery();
        powerEverything();

        assertEquals(1, registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).size());
        assertEquals(1, feasibleCount(forward()));
        assertTrue(registry.inRegion(key, BlockRegion.of(fore(PORT_COLUMN))).orElseThrow().isEmpty(),
                "the broken block's component outlived the block");
    }

    @Test
    @DisplayName("a thruster block with no facing authors nothing rather than a guessed axis")
    void aThrusterWithNoFacingIsRefused() {
        // A plan names a type and never a facing, which is exactly the sample a rule must refuse:
        // the fake's commit path clears any facing the cell had, so this is a genuinely
        // facing-less thruster block rather than a contrived one.
        commit(new BlockMutation.SetBlock(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK));
        drainDiscovery();

        assertTrue(registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).isEmpty(),
                "a rule that cannot know the thrust axis must not author an actuator anyway");
        assertTrue(discovery.refusedSamples(key) > 0,
                "a refusal has to be countable, or a bank that authored nothing looks like a "
                        + "bank nobody placed");
    }

    @Test
    @DisplayName("a thruster whose facing is lost stops being an actuator rather than keeping one")
    void losingAFacingRetractsTheActuator() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        assertEquals(1, registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).size());

        commit(new BlockMutation.SetBlock(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK));
        drainDiscovery();

        assertTrue(registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).isEmpty(),
                "a refused sample must retract what discovery managed there");
    }

    @Test
    @DisplayName("a block-built bank and the equivalent fixture rig allocate identically")
    void blockBuiltMatchesTheFixtureOracle() {
        // Four placed thrusters: a mirrored pair pushing +Z and a mirrored pair pushing -Z.
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        place(fore(PORT_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        place(aft(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        place(aft(PORT_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        drainDiscovery();
        powerEverything();
        PropulsionSolution built = solve(forward());

        // The same four actuators, installed the way `fixture install` installs them: authored
        // directly into the registry with no block behind them at all.
        //
        // Installed in the order discovery produced, deliberately. ADR-0014's allocator is a
        // bounded iterative solve, so a saturating demand's last fraction of a newton depends on
        // the order it sweeps its actuators in — that is the allocator's own documented
        // behaviour and this issue changes none of it. Mirroring the order is what makes the
        // comparison below about the two rigs' geometry, which is what is actually being claimed,
        // rather than about which of them happened to be registered first.
        ThrusterPlacementIntegrationTest oracle = new ThrusterPlacementIntegrationTest();
        oracle.setUp();
        for (ComponentRecord discovered
                : registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR)) {
            oracle.installFixtureThruster(
                    discovered.placement().cell(), discovered.placement().forward());
        }
        oracle.powerEverything();
        PropulsionSolution installed = oracle.solve(oracle.forward());

        assertEquals(4, registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).size());

        assertEquals(installed.feasibility().feasible().size(), built.feasibility().feasible().size());
        assertEquals(installed.feasibility().exclusions().size(),
                built.feasibility().exclusions().size());
        assertEquals(installed.allocation().outcome(), built.allocation().outcome());
        assertEquals(installed.allocation().achieved().forceNewtons(),
                built.allocation().achieved().forceNewtons(),
                "a hand-built rig must push exactly as hard as the fixture-installed one");
        assertEquals(installed.allocation().achieved().torqueNewtonMetres(),
                built.allocation().achieved().torqueNewtonMetres());
        assertEquals(installed.allocation().residual().forceNewtons(),
                built.allocation().residual().forceNewtons());
    }

    @Test
    @DisplayName("losing one side's thrusters changes the envelope and the allocator's residual")
    void asymmetricLossChangesTheEnvelopeAndResidual() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        place(fore(PORT_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        powerEverything();
        PropulsionSolution whole = solve(forward());

        commit(new BlockMutation.RemoveBlock(fore(PORT_COLUMN)));
        drainDiscovery();
        powerEverything();
        PropulsionSolution damaged = solve(forward());

        assertEquals(2, whole.feasibility().feasible().size());
        assertEquals(1, damaged.feasibility().feasible().size());
        assertTrue(damaged.allocation().achieved().forceNewtons().length()
                        < whole.allocation().achieved().forceNewtons().length(),
                "half the bank must push less hard than the whole bank");
        assertTrue(damaged.allocation().residual().forceNewtons().length()
                        > whole.allocation().residual().forceNewtons().length(),
                "what the surviving half cannot answer has to show up as residual");
        assertNotEquals(
                whole.allocation().achieved().torqueNewtonMetres(),
                damaged.allocation().achieved().torqueNewtonMetres(),
                "an off-centre survivor torques the hull the cancelled pair did not");
    }

    @Test
    @DisplayName("a placed thruster beside a conduit is powered and a gapped one is not")
    void powerFollowsAdjacencyForPlacedThrusters() {
        commit(
                new BlockMutation.SetBlock(new BlockCell(5, ROW_Y, FORE_Z), PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(6, ROW_Y, FORE_Z), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        place(new BlockCell(13, ROW_Y, FORE_Z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                BlockFacing.NORTH);
        drainDiscovery();
        PowerPublishedView published = drainTopology();
        assertEquals(1, published.aggregates().size(),
                "only the attached run is a network; the lone thruster is isolated demand");

        PowerAllocationView view = allocation.solve(world.handleOf(key), world.tick()).orElseThrow();
        ComponentRecord attached = actuatorAt(fore(STARBOARD_COLUMN));
        ComponentRecord isolated = actuatorAt(new BlockCell(13, ROW_Y, FORE_Z));

        assertEquals(1.0, view.attachedFraction(attached.key()).orElseThrow());
        assertEquals(0.0, view.attachedFraction(isolated.key()).orElseThrow());
        assertEquals(PowerShedReason.ISOLATED, view.attached().get(isolated.key()).reason());
        assertEquals(1.0, extensionOf(attached.key()).powerFraction());
        assertEquals(0.0, extensionOf(isolated.key()).powerFraction(),
                "a thruster bolted to bare hull must be reported unpowered");
    }

    @Test
    @DisplayName("a freshly placed thruster is unpowered until the allocator says otherwise")
    void aFreshlyPlacedThrusterStartsUnpowered() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();

        assertEquals(0.0, extensionOf(onlyActuator().key()).powerFraction(),
                "placing a block must not grant one tick of thrust on a supply it never had");
        assertEquals(ActuatorExclusionReason.POWER_STARVED,
                solve(forward()).feasibility().exclusions().values().iterator().next());
    }

    @Test
    @DisplayName("a placed main engine is excluded from a demand outside its own cone")
    void aPlacedMainEngineCarriesItsCone() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        powerEverything();

        assertEquals(1, feasibleCount(forward()),
                "an engine must answer a demand straight along its own axis");
        PropulsionSolution sideways = solve(new AccelerationRequest(new ModelVector(1, 0, 0),
                ModelVector.ZERO));
        assertTrue(sideways.feasibility().feasible().isEmpty());
        assertEquals(ActuatorExclusionReason.ALIGNMENT_EXCLUDED,
                sideways.feasibility().exclusions().values().iterator().next());
        assertEquals(AllocationOutcome.INFEASIBLE, sideways.allocation().outcome());
    }

    @Test
    @DisplayName("a thruster's rated thrust survives an unload and reload of the ship")
    void placedActuatorsSurviveAReload() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST);
        drainDiscovery();
        ComponentRecord before = onlyActuator();

        world.suspend(key);
        world.reload(key);
        drainDiscovery();

        ComponentRecord after = onlyActuator();
        assertEquals(before.key(), after.key(),
                "revalidation matches on placement now, so a facing that read back differently "
                        + "would silently mint a new component and reset its condition on every "
                        + "reload");
        assertEquals(before.placement(), after.placement(),
                "revalidation must read the same facing off the same block");
        assertEquals(new ModelVector(1, 0, 0), after.placement().forward());
        assertEquals(ThrusterDiscoveryRules.MANEUVERING_MAX_THRUST_NEWTONS,
                extensionOf(after.key()).maxThrustNewtons());
    }

    @Test
    @DisplayName("rotating a thruster re-authors it without repairing or re-enabling it")
    void rotationDoesNotRepairOrReEnable() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        ComponentRecord damaged = damage(onlyActuator(), new ComponentHealth(10, 100),
                ComponentOperatingState.INOPERATIVE);

        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.DOWN);
        drainDiscovery();
        ComponentRecord rotated = onlyActuator();

        assertEquals(new ModelVector(0, 1, 0), rotated.placement().forward());
        assertEquals(damaged.health(), rotated.health(),
                "turning a shot-up thruster must not repair it");
        assertEquals(ComponentOperatingState.INOPERATIVE, rotated.operatingState(),
                "turning a knocked-out thruster must not bring it back");
        // The extension is re-derived on purpose: a main engine's alignment cone has to follow
        // the new axis, which is the same reason a deliberately disabled actuator comes back
        // enabled. See ADR-0046 D4.
        assertEquals(ThrusterDiscoveryRules.MANEUVERING_MAX_THRUST_NEWTONS,
                extensionOf(rotated.key()).maxThrustNewtons());
    }

    @Test
    @DisplayName("a rotated main engine's alignment cone follows its new axis")
    void aRotatedMainEngineConeFollowsTheAxis() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        assertEquals(new ModelVector(0, 0, 1),
                extensionOf(onlyActuator().key()).alignment().orElseThrow().axis());

        place(fore(STARBOARD_COLUMN), ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.WEST);
        drainDiscovery();

        ComponentRecord rotated = onlyActuator();
        assertEquals(new ModelVector(1, 0, 0), rotated.placement().forward());
        assertEquals(new ModelVector(1, 0, 0),
                extensionOf(rotated.key()).alignment().orElseThrow().axis(),
                "a cone left on the old axis would admit demands the engine cannot serve and "
                        + "refuse the ones it can");
    }

    @Test
    @DisplayName("a plan that carries the facing restores the axis it was placed with")
    void anOrientedPlanRestoresTheAxis() {
        // The damage-rollback shape. LiveDamageHull captures the whole BlockSample before it
        // mutates and rebuilds the inverse plan from it, so the facing survives. Before the
        // mutation carried one, a rollback put the thruster back pointing north whatever the
        // player had bolted on, and the allocator then pushed the hull that way.
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST);
        drainDiscovery();
        ComponentPlacement before = onlyActuator().placement();
        assertEquals(new ModelVector(1, 0, 0), before.forward());

        commit(new BlockMutation.RemoveBlock(fore(STARBOARD_COLUMN)));
        drainDiscovery();
        assertTrue(registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).isEmpty());

        commit(BlockMutation.SetBlock.oriented(
                fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST));
        drainDiscovery();

        assertEquals(before.forward(), onlyActuator().placement().forward(),
                "a restoration that dropped the facing would put the thruster back pointing "
                        + "north and the hull would accelerate toward a heading nobody chose");
    }

    @Test
    @DisplayName("a plan that carries no facing places a default-oriented block, and is refused")
    void anUnorientedPlanIsStillRefused() {
        commit(new BlockMutation.SetBlock(
                fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK));
        drainDiscovery();

        assertTrue(registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).isEmpty(),
                "a plan that names only a type says nothing about the axis, and the rule must "
                        + "not invent one");
        assertTrue(discovery.refusedSamples(key) > 0);
    }

    @Test
    @DisplayName("placing a bank of thrusters is incremental work, not a whole-ship rescan")
    void aBankOfThrustersDrivesIncrementalDiscovery() {
        for (int i = 0; i < 12; i++) {
            place(new BlockCell(2 + i, ROW_Y, FORE_Z),
                    ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        }
        int passes = drainDiscovery();

        assertEquals(12, registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).size());
        assertTrue(passes <= 12,
                "twelve authored cells took " + passes + " discovery passes, which means each "
                        + "placement rescanned the hull instead of its own dirty region");
        assertTrue(discovery.invalidations().maxObserved() <= discovery.invalidations().capacity());
    }

    @Test
    @DisplayName("two thrusters placed in the same tick yield one deterministic actuator set")
    void sameTickPlacementsConvergeOnOneDeterministicSet() {
        // Two players bolting a thruster on in the same tick is one dirty region's worth of work
        // and must not depend on which callback ran first. Both orders are driven here, on two
        // independent worlds, and the resulting actuator sets have to agree cell for cell and
        // axis for axis.
        List<String> first = placeInOrderAndDescribe(true);
        List<String> second = placeInOrderAndDescribe(false);

        assertEquals(first, second,
                "the same two placements in a different order produced different actuator sets");
        assertEquals(2, first.size());
    }

    @Test
    @DisplayName("a block-built ship publishes exactly one actuator frame per tick")
    void oneActuatorFramePerShipPerTick() {
        place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        place(fore(PORT_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        drainDiscovery();
        powerEverything();
        solve(forward());

        // ADR-0014's invariant, asserted against a hull whose actuators came from blocks: the
        // thing most likely to be broken accidentally by adding a second authorship path is a
        // second frame, and nothing here may add one however many blocks were placed.
        List<ActuatorFrame> published = new ArrayList<>();
        ShipPhysicsPort delegate = world.physics();
        ShipPhysicsPort counting = new ShipPhysicsPort() {
            @Override
            public void publish(ActuatorFrame frame) {
                published.add(frame);
                delegate.publish(frame);
            }

            @Override
            public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
                return delegate.drainResults(ship, consumer);
            }
        };
        propulsion.publish(counting, world.directory(), world.tick());

        assertEquals(1, published.size(),
                "one active ship must publish one frame, got " + published.size());
        assertEquals(world.handleOf(key), published.get(0).ship());
        assertEquals(world.tick(), published.get(0).sourceTick());
    }

    /**
     * Places the same two thrusters in one of two orders and describes the resulting actuator set.
     *
     * <p>A fresh world per order, because the point is that the order of two authored edits within
     * one dirty region does not change the answer — not that re-placing a block on the same hull
     * converges, which is a different and weaker claim.
     *
     * @param starboardFirst whether the starboard-column thruster is placed first
     * @return one sorted line per actuator, cell and axis
     */
    private List<String> placeInOrderAndDescribe(boolean starboardFirst) {
        ThrusterPlacementIntegrationTest run = new ThrusterPlacementIntegrationTest();
        run.setUp();
        // The same two (cell, facing) pairs either way round. Only the sequence of the two
        // authored edits changes, which is the whole claim: swapping which pair is placed would
        // be a different input rather than a different order.
        if (starboardFirst) {
            run.place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
            run.place(fore(PORT_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        } else {
            run.place(fore(PORT_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
            run.place(fore(STARBOARD_COLUMN), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        }
        run.drainDiscovery();
        return run.registry.byCapability(run.key, ThrusterTypes.PROPULSION_ACTUATOR).stream()
                .map(record -> record.placement().cell() + " -> " + record.placement().forward())
                .sorted()
                .toList();
    }

    private ComponentRecord damage(
            ComponentRecord record, ComponentHealth health, ComponentOperatingState state) {
        return registry.update(
                record.key(),
                key,
                record.revision(),
                health,
                state,
                record.extension(),
                ComponentCause.DAMAGE,
                world.tick()).orElseThrow();
    }

    private void powerEverything() {
        for (ComponentRecord record : registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR)) {
            ThrusterExtension extension = extensionOf(record.key());
            registry.update(
                    record.key(),
                    key,
                    record.revision(),
                    record.health(),
                    record.operatingState(),
                    Optional.of(extension.withPowerFraction(1.0)),
                    ComponentCause.EXPLICIT_MUTATION,
                    world.tick()).orElseThrow();
        }
    }

    private ComponentRecord installFixtureThruster(BlockCell cell, ModelVector forward) {
        return registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(cell, forward),
                ThrusterDiscoveryRules.DEFAULT_HEALTH,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(ThrusterDiscoveryRules.defaultExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, forward)),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
    }

    private AccelerationRequest forward() {
        return new AccelerationRequest(new ModelVector(0, 0, 1), ModelVector.ZERO);
    }

    private int feasibleCount(AccelerationRequest request) {
        return solve(request).feasibility().feasible().size();
    }

    private PropulsionSolution solve(AccelerationRequest request) {
        propulsion.bindActiveShips(world.directory(), world.state());
        commands.requestAcceleration(
                PropulsionCommandOrigin.SERVER, world.handleOf(key), request).orElseThrow();
        return propulsion.solveOne(world.handleOf(key), world.tick()).orElseThrow();
    }

    private ComponentRecord onlyActuator() {
        List<ComponentRecord> actuators = registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR);
        assertEquals(1, actuators.size(), "expected exactly one actuator, got " + actuators.size());
        return actuators.get(0);
    }

    private ComponentRecord actuatorAt(BlockCell cell) {
        return registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR).stream()
                .filter(record -> record.placement().cell().equals(cell))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no actuator at " + cell));
    }

    private ThrusterExtension extensionOf(dev.voidcraft.model.component.ComponentKey component) {
        return (ThrusterExtension) registry.get(component, key).orElseThrow()
                .extension().orElseThrow();
    }

    private void place(BlockCell cell, BlockTypeId type, BlockFacing facing) {
        world.placeOriented(key, cell, type, facing);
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

    /** A cell in the forward bank's row. */
    private static BlockCell fore(int x) {
        return new BlockCell(x, ROW_Y, FORE_Z);
    }

    /** A cell in the aft bank's row. */
    private static BlockCell aft(int x) {
        return new BlockCell(x, ROW_Y, AFT_Z);
    }
}
