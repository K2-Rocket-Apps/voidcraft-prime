package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271 end to end through the fake Ship API and incremental discovery: a placed class
 * variant becomes a component of its class, a class swap in place is a replacement that takes the
 * new machine's health, a same-class rotation still keeps its condition, and a light thruster is a
 * 4 W load on the network it is bolted to, where a standard one is 8 W and a capital one 32 W.
 */
class ComponentClassPlacementIntegrationTest {

    private static final BlockCell GENERATOR = new BlockCell(5, 6, 5);
    private static final BlockCell CONDUIT = new BlockCell(6, 6, 5);
    private static final BlockCell THRUSTER = new BlockCell(7, 6, 5);

    @Test
    @DisplayName("each placed thruster class is its class's actuator and draws its class's watts")
    void eachClassIsItsOwnLoad() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            Rig rig = new Rig();
            int expected = switch (grade) {
                case LIGHT -> 4;
                case STANDARD -> 8;
                case CAPITAL -> 32;
                case SUPERCAPITAL -> 128;
                case STRATEGIC -> 512;
            };
            rig.commit(new BlockMutation.SetBlock(GENERATOR, PowerTypes.GENERATOR_BLOCK),
                    new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK));
            // ADR-0174: a supercapital or strategic thruster draws more than one 64 W generator makes, so a stack
            // of them above the first feeds it in full.
            for (int extra = 1; extra * PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY < expected; extra++) {
                BlockCell stacked = new BlockCell(GENERATOR.x(), GENERATOR.y() + extra, GENERATOR.z());
                rig.commit(new BlockMutation.SetBlock(stacked, PowerTypes.GENERATOR_BLOCK));
            }
            rig.place(THRUSTER, thruster(grade), BlockFacing.NORTH);
            rig.drainDiscovery();

            ComponentRecord actuator = rig.onlyActuator();
            assertEquals(grade, actuator.grade());
            assertEquals(ThrusterTypes.MANEUVERING_THRUSTER, actuator.typeId(), "a class is not a type");
            assertEquals(grade.freshHealth(), actuator.health());
            assertEquals(ThrusterRatings.maxThrustNewtons(ThrusterRatings.Family.MANEUVERING_THRUSTER, grade),
                    rig.extensionOf(actuator).maxThrustNewtons());

            rig.drainTopology();
            PowerAllocationView view = rig.allocation.solve(rig.world.handleOf(rig.key), rig.world.tick())
                    .orElseThrow();
            PowerConsumerShare share = view.attached().get(actuator.key());
            assertEquals(expected, share.demand(), grade + " thruster demand");
            assertEquals(expected, share.served(), grade + " thruster served in full");
            assertEquals(1.0, view.attachedFraction(actuator.key()).orElseThrow());
        }
    }

    @Test
    @DisplayName("swapping a damaged standard thruster for a light one in place is a new light component")
    void aClassSwapIsAReplacementWithFreshHealth() {
        Rig rig = new Rig();
        rig.place(THRUSTER, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        rig.drainDiscovery();
        ComponentRecord standard = rig.damage(rig.onlyActuator(), new ComponentHealth(40, 100),
                ComponentOperatingState.DEGRADED);

        rig.place(THRUSTER, thruster(ComponentGrade.LIGHT), BlockFacing.NORTH);
        rig.drainDiscovery();
        ComponentRecord light = rig.onlyActuator();

        assertNotEquals(standard.key(), light.key(), "a grade cannot be updated in place, so a swap is a new record");
        assertEquals(ComponentGrade.LIGHT, light.grade());
        assertEquals(standard.placement(), light.placement(), "same cell, same facing");
        assertEquals(ComponentGrade.LIGHT.freshHealth(), light.health(),
                "the new machine's condition, not 40/100 carried onto a class rated 60");
        assertEquals(ComponentOperatingState.OPERATIONAL, light.operatingState());

        // And back up to capital: again a replacement, again the new class's health.
        rig.damage(light, new ComponentHealth(10, 60), ComponentOperatingState.INOPERATIVE);
        rig.place(THRUSTER, thruster(ComponentGrade.CAPITAL), BlockFacing.NORTH);
        rig.drainDiscovery();
        ComponentRecord capital = rig.onlyActuator();
        assertNotEquals(light.key(), capital.key());
        assertEquals(ComponentGrade.CAPITAL.freshHealth(), capital.health());
        assertEquals(ComponentOperatingState.OPERATIONAL, capital.operatingState());
    }

    @Test
    @DisplayName("rotating a damaged capital thruster keeps its class and its damage, as for a standard one")
    void aSameClassRotationKeepsItsCondition() {
        Rig rig = new Rig();
        rig.place(THRUSTER, thruster(ComponentGrade.CAPITAL), BlockFacing.NORTH);
        rig.drainDiscovery();
        ComponentRecord damaged = rig.damage(rig.onlyActuator(), new ComponentHealth(90, 250),
                ComponentOperatingState.INOPERATIVE);

        rig.place(THRUSTER, thruster(ComponentGrade.CAPITAL), BlockFacing.DOWN);
        rig.drainDiscovery();
        ComponentRecord rotated = rig.onlyActuator();

        assertNotEquals(damaged.key(), rotated.key());
        assertEquals(new ModelVector(0, 1, 0), rotated.placement().forward());
        assertEquals(ComponentGrade.CAPITAL, rotated.grade());
        assertEquals(new ComponentHealth(90, 250), rotated.health(), "turning a capital thruster must not repair it");
        assertEquals(ComponentOperatingState.INOPERATIVE, rotated.operatingState());
    }

    @Test
    @DisplayName("an unchanged class variant revalidates to the same component across a reload")
    void aVariantSurvivesAReload() {
        Rig rig = new Rig();
        rig.place(THRUSTER, thruster(ComponentGrade.LIGHT), BlockFacing.WEST);
        rig.drainDiscovery();
        ComponentRecord before = rig.damage(rig.onlyActuator(), new ComponentHealth(30, 60),
                ComponentOperatingState.DEGRADED);

        rig.world.suspend(rig.key);
        rig.world.reload(rig.key);
        rig.drainDiscovery();

        ComponentRecord after = rig.onlyActuator();
        assertEquals(before.key(), after.key(), "revalidation matched type, placement and class");
        assertEquals(ComponentGrade.LIGHT, after.grade());
        assertEquals(new ComponentHealth(30, 60), after.health());
    }

    private static BlockTypeId thruster(ComponentGrade grade) {
        return GradedBlocks.variant(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, grade);
    }

    /** One plate ship with power, propulsion types and discovery, as {@code ThrusterPlacementIntegrationTest}. */
    private static final class Rig {

        private final FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        private final ShipKey key = world.directory().activeShips().iterator().next().ship();
        private final ComponentRegistry registry;
        private final PowerNetworkSystem power;
        private final PowerAllocationSystem allocation;
        private final IncrementalComponentDiscovery discovery;
        private long plan = 900L;

        Rig() {
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            PowerTypes.registerInto(types);
            ThrusterTypes.registerInto(types);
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
            ThrusterDiscoveryRules.registerInto(rules);
            discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
            world.suspend(key);
            world.reload(key);
            drainDiscovery();
        }

        void place(BlockCell cell, BlockTypeId type, BlockFacing facing) {
            world.placeOriented(key, cell, type, facing);
        }

        void commit(BlockMutation... mutations) {
            world.blocks().commit(new BlockMutationPlan(world.handleOf(key), new PlanId(plan++), List.of(mutations)))
                    .orElseThrow();
        }

        void drainDiscovery() {
            int passes = 0;
            while (discovery.hasPendingDiscovery()) {
                discovery.processDiscovery(world.tick(), 64);
                if (++passes > 10_000) {
                    throw new AssertionError("discovery did not converge");
                }
            }
        }

        PowerPublishedView drainTopology() {
            for (int i = 0; i < 1_000; i++) {
                PowerPublishedView view = power.published(key).orElse(null);
                if (view != null && !view.dirty() && !power.dirty(key)) {
                    return view;
                }
                power.pumpTopology();
            }
            throw new AssertionError("power topology did not converge");
        }

        ComponentRecord onlyActuator() {
            List<ComponentRecord> actuators = registry.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR);
            assertEquals(1, actuators.size(), "expected exactly one actuator, got " + actuators);
            return actuators.get(0);
        }

        ThrusterExtension extensionOf(ComponentRecord record) {
            return (ThrusterExtension) registry.get(record.key(), key).orElseThrow().extension().orElseThrow();
        }

        ComponentRecord damage(ComponentRecord record, ComponentHealth health, ComponentOperatingState state) {
            return registry.update(record.key(), key, record.revision(), health, state, record.extension(),
                    ComponentCause.DAMAGE, world.tick()).orElseThrow();
        }
    }
}
