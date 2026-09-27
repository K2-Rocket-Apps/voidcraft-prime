package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a placed thruster block becomes, over all six facings, and what an unplaceable one does
 * not become.
 *
 * <p>The orientation cases are the point. Every other discovery rule in the repository authors a
 * constant forward vector, so nothing before this could tell a rule that read the block's facing
 * from one that ignored it.
 */
class ThrusterDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(3, -2, 11);

    @Test
    @DisplayName("both actuator blocks register, naming propulsion state and power topology")
    void bothBlocksRegisterWithTheTopicsTheirConsumersRead() {
        ComponentDiscoveryCatalog catalog = catalog();

        assertEquals(
                ThrusterTypes.MANEUVERING_THRUSTER,
                entry(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK).componentType());
        assertEquals(
                ThrusterTypes.MAIN_ENGINE,
                entry(catalog, ThrusterTypes.MAIN_ENGINE_BLOCK).componentType());
        for (BlockTypeId block : new BlockTypeId[] {
                ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.MAIN_ENGINE_BLOCK}) {
            assertTrue(entry(catalog, block).topics().contains(InvalidationTopic.PROPULSION_STATE),
                    block + " must tell the propulsion system its actuator set changed");
            assertTrue(entry(catalog, block).topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                    block + " must tell the power graph a load appeared");
        }
    }

    @Test
    @DisplayName("a thruster's ship-local thrust axis is the opposite of the face it was placed on")
    void thrustOpposesTheNozzleAcrossAllSixFacings() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockFacing facing : BlockFacing.values()) {
            DiscoveredComponent authored =
                    discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, facing);
            ModelVector expected = new ModelVector(
                    -facing.stepX(), -facing.stepY(), -facing.stepZ());
            assertEquals(expected, authored.placement().forward(),
                    "a nozzle pointing " + facing + " must push the hull the other way");
            assertEquals(CELL, authored.placement().cell(), "a rule may not move its own sample");
        }
    }

    @Test
    @DisplayName("the six facings produce six different thrust axes, so the rule reads the facing")
    void everyFacingProducesADifferentAxis() {
        ComponentDiscoveryCatalog catalog = catalog();
        ModelVector[] axes = new ModelVector[BlockFacing.values().length];
        int index = 0;
        for (BlockFacing facing : BlockFacing.values()) {
            axes[index++] = discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, facing)
                    .placement().forward();
        }
        for (int i = 0; i < axes.length; i++) {
            for (int j = i + 1; j < axes.length; j++) {
                assertFalse(axes[i].equals(axes[j]),
                        "facings " + BlockFacing.values()[i] + " and " + BlockFacing.values()[j]
                                + " authored the same axis, so the facing was ignored");
            }
        }
    }

    @Test
    @DisplayName("the authored thrust axis agrees with the fixture rig's own convention")
    void parityWithTheFixtureConvention() {
        ComponentDiscoveryCatalog catalog = catalog();
        // DevFixtureRig states its layout in ship axes: FORWARD is (0, 0, 1) and pushes the hull
        // toward +Z, matching HelmIntent's starboard/up/forward convention. A block-built rig has
        // to agree, or a hand-built ship flies where a fixture-installed one does not.
        assertEquals(new ModelVector(0, 0, 1),
                discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH)
                        .placement().forward(),
                "a nozzle facing north (-Z) is the rig's FORWARD thruster");
        assertEquals(new ModelVector(0, 0, -1),
                discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH)
                        .placement().forward(),
                "a nozzle facing south (+Z) is the rig's AFT thruster");
        assertEquals(new ModelVector(0, 1, 0),
                discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.DOWN)
                        .placement().forward(),
                "a nozzle facing down is the rig's UP thruster");
        assertEquals(new ModelVector(0, -1, 0),
                discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.UP)
                        .placement().forward());
        assertEquals(new ModelVector(1, 0, 0),
                discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST)
                        .placement().forward(),
                "a nozzle facing west (-X) is the rig's STARBOARD thruster");
        assertEquals(new ModelVector(-1, 0, 0),
                discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.EAST)
                        .placement().forward());
    }

    @Test
    @DisplayName("a maneuvering thruster is authored rated, enabled, unpowered, and unconstrained")
    void maneuveringExtensionIsTheOneAPlayerGets() {
        DiscoveredComponent authored =
                discover(catalog(), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        ThrusterExtension extension = extensionOf(authored);

        assertEquals(ThrusterTypes.MANEUVERING_THRUSTER, extension.typeId());
        assertEquals(ThrusterDiscoveryRules.MANEUVERING_MAX_THRUST_NEWTONS,
                extension.maxThrustNewtons());
        assertEquals(ActuatorControlState.ENABLED, extension.controlState());
        assertEquals(0.0, extension.powerFraction(),
                "a freshly placed thruster has not been allocated any watts yet");
        assertEquals(0.0, extension.demandThrottle());
        assertTrue(extension.alignment().isEmpty(),
                "a maneuvering thruster exists to answer demands off its own axis");
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertEquals(ThrusterDiscoveryRules.DEFAULT_HEALTH, authored.health());
    }

    @Test
    @DisplayName("a main engine is authored with a cone about the axis it actually pushes along")
    void mainEngineCarriesAnAlignmentConeOnItsOwnAxis() {
        for (BlockFacing facing : BlockFacing.values()) {
            DiscoveredComponent authored = discover(catalog(), ThrusterTypes.MAIN_ENGINE_BLOCK, facing);
            ThrusterExtension extension = extensionOf(authored);

            assertEquals(ThrusterDiscoveryRules.MAIN_ENGINE_MAX_THRUST_NEWTONS,
                    extension.maxThrustNewtons());
            AlignmentConstraint cone = extension.alignment().orElseThrow(
                    () -> new AssertionError("a main engine must carry its spinal cone"));
            assertEquals(authored.placement().forward(), cone.axis(),
                    "the cone must be about the direction the engine pushes, not some other axis");
            assertEquals(ThrusterDiscoveryRules.MAIN_ENGINE_CONE_RADIANS, cone.maxAngleRadians());
            assertTrue(cone.admits(authored.placement().forward()),
                    "an engine must admit a demand straight along its own thrust axis");
            assertFalse(cone.admits(authored.placement().forward().scaled(-1.0)),
                    "an engine must not admit a demand pointing backwards down its own axis");
        }
    }

    @Test
    @DisplayName("a lift engine nozzle-down pushes up at a main engine's rating, with no cone")
    void liftEngineCarriesWeightWithoutACone() {
        ComponentDiscoveryCatalog catalog = catalog();
        assertEquals(ThrusterTypes.LIFT_ENGINE, entry(catalog, ThrusterTypes.LIFT_ENGINE_BLOCK).componentType());
        assertTrue(entry(catalog, ThrusterTypes.LIFT_ENGINE_BLOCK).topics().contains(InvalidationTopic.POWER_TOPOLOGY));
        DiscoveredComponent authored = discover(catalog, ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.DOWN);
        ThrusterExtension extension = extensionOf(authored);
        assertEquals(new dev.voidcraft.model.space.ModelVector(0, 1, 0), authored.placement().forward(),
                "exhaust down, push up");
        assertEquals(ThrusterDiscoveryRules.LIFT_ENGINE_MAX_THRUST_NEWTONS, extension.maxThrustNewtons());
        assertTrue(extension.alignment().isEmpty(),
                "a lift engine answers weight support under any maneuver, so it has no cone to leave");
        assertTrue(ThrusterTypes.catalog().contains(ThrusterTypes.LIFT_ENGINE));
        assertTrue(ThrusterDiscoveryRules.isActuatorBlock(ThrusterTypes.LIFT_ENGINE_BLOCK));
        assertTrue(ThrusterTypes.isActuatorType(ThrusterTypes.LIFT_ENGINE));
    }

    @Test
    @DisplayName("a thruster block sampled with no facing is refused, not given a default axis")
    void aSampleWithNoFacingIsRefused() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockTypeId block : new BlockTypeId[] {
                ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.MAIN_ENGINE_BLOCK}) {
            Optional<DiscoveredComponent> refused = entry(catalog, block).rule()
                    .discover(new BlockSample(CELL, block, true));
            assertTrue(refused.isEmpty(),
                    block + " authored an actuator whose thrust axis nobody chose");
        }
    }

    @Test
    @DisplayName("both authored types are types the registry will actually accept")
    void theAuthoredTypesAreRegistered() {
        ComponentTypeCatalog types = ThrusterTypes.catalog();
        assertTrue(types.contains(ThrusterTypes.MANEUVERING_THRUSTER));
        assertTrue(types.contains(ThrusterTypes.MAIN_ENGINE));
    }

    @Test
    @DisplayName("the thrust axis helper and the rule cannot disagree")
    void theHelperIsTheRule() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockFacing facing : BlockFacing.values()) {
            assertEquals(
                    ThrusterDiscoveryRules.thrustAxisOf(facing),
                    discover(catalog, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, facing)
                            .placement().forward());
        }
    }

    @Test
    @DisplayName("isActuatorBlock names both blocks and nothing else")
    void actuatorBlockPredicate() {
        assertTrue(ThrusterDiscoveryRules.isActuatorBlock(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK));
        assertTrue(ThrusterDiscoveryRules.isActuatorBlock(ThrusterTypes.MAIN_ENGINE_BLOCK));
        assertFalse(ThrusterDiscoveryRules.isActuatorBlock(new BlockTypeId("voidcraft", "power_conduit")));
        assertFalse(ThrusterDiscoveryRules.isActuatorBlock(BlockTypeId.AIR));
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        ThrusterDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(
            ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        return catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no discovery rule, so placing one does nothing"));
    }

    private static DiscoveredComponent discover(
            ComponentDiscoveryCatalog catalog, BlockTypeId block, BlockFacing facing) {
        return entry(catalog, block).rule()
                .discover(BlockSample.oriented(CELL, block, true, facing))
                .orElseThrow(() -> new AssertionError(
                        block + " facing " + facing + " authored nothing"));
    }

    private static ThrusterExtension extensionOf(DiscoveredComponent authored) {
        Object extension = authored.extension().orElseThrow(
                () -> new AssertionError("both actuator types require an extension"));
        assertSame(ThrusterExtension.class, extension.getClass());
        return (ThrusterExtension) extension;
    }
}
