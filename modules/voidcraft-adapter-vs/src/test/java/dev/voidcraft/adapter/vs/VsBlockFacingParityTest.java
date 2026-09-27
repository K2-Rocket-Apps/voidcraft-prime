package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Property;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The block-facing mapping, checked against Minecraft's own {@link Direction}.
 *
 * <p>This test exists because the obvious one is worthless, for exactly the reason
 * {@code VsTestShipPlanDirectionParityTest} gives about the yaw snap. {@link BlockFacing} is a
 * Voidcraft enum because ADR-0002 keeps Minecraft out of every inward module, so a test that
 * asserted {@code NORTH} steps {@code -1} on z against a hand-written table would be asserting
 * the author's belief against a second copy of the same belief. If the belief were wrong, that
 * test would pass and every thruster on every ship would push the wrong way.
 *
 * <p>So this one uses the real thing as the oracle: Minecraft's own {@code getStepX/Y/Z} and
 * {@code getOpposite}. It is a separate class from the pure-JVM facing tests in
 * {@code voidcraft-model} on purpose; those must stay runnable without Minecraft and this one
 * deliberately is not. {@code Direction} is a plain enum with no registry or bootstrap
 * dependency, which is what makes naming it here cheap.
 */
class VsBlockFacingParityTest {

    @Test
    @DisplayName("every Minecraft direction maps to a facing with the same three steps")
    void everyDirectionMapsToTheSameSteps() {
        for (Direction direction : Direction.values()) {
            BlockFacing facing = VsBlockFacings.of(direction);
            assertEquals(direction.getStepX(), facing.stepX(),
                    "x step disagreed for " + direction + " (mapped to " + facing + ")");
            assertEquals(direction.getStepY(), facing.stepY(),
                    "y step disagreed for " + direction + " (mapped to " + facing + ")");
            assertEquals(direction.getStepZ(), facing.stepZ(),
                    "z step disagreed for " + direction + " (mapped to " + facing + ")");
        }
    }

    @Test
    @DisplayName("the mapping is total and injective over all six of Minecraft's directions")
    void theMappingCoversEveryDirectionExactlyOnce() {
        assertEquals(BlockFacing.values().length, Direction.values().length,
                "the two enums must have the same six members or the mapping cannot be total");
        java.util.EnumSet<BlockFacing> mapped = java.util.EnumSet.noneOf(BlockFacing.class);
        for (Direction direction : Direction.values()) {
            assertTrue(mapped.add(VsBlockFacings.of(direction)),
                    direction + " mapped to a facing another direction already claimed");
        }
        assertEquals(java.util.EnumSet.allOf(BlockFacing.class), mapped);
    }

    @Test
    @DisplayName("Minecraft's opposite and Voidcraft's opposite are the same relation")
    void oppositesAgree() {
        for (Direction direction : Direction.values()) {
            assertEquals(
                    VsBlockFacings.of(direction.getOpposite()),
                    VsBlockFacings.of(direction).opposite(),
                    "opposite disagreed for " + direction);
        }
    }

    @Test
    @DisplayName("a facing's ship-local axis is Minecraft's own normal for that face")
    void shipLocalAxisIsMinecraftsOwnNormal() {
        for (Direction direction : Direction.values()) {
            ModelVector axis = BlockFacingAxes.shipLocalAxis(VsBlockFacings.of(direction));
            assertEquals(direction.getStepX(), axis.x(), direction + " x");
            assertEquals(direction.getStepY(), axis.y(), direction + " y");
            assertEquals(direction.getStepZ(), axis.z(), direction + " z");
        }
    }

    @Test
    @DisplayName("a thruster placed on a Minecraft face pushes exactly opposite that face")
    void thrustOpposesMinecraftsOwnFaceNormal() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        ThrusterDiscoveryRules.registerInto(catalog);
        BlockCell cell = new BlockCell(2, 3, 4);
        for (Direction direction : Direction.values()) {
            BlockFacing facing = VsBlockFacings.of(direction);
            ModelVector thrust = catalog.find(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK)
                    .orElseThrow()
                    .rule()
                    .discover(BlockSample.oriented(
                            cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, true, facing))
                    .orElseThrow()
                    .placement()
                    .forward();
            assertEquals(-direction.getStepX(), thrust.x(), "thrust x for a nozzle facing " + direction);
            assertEquals(-direction.getStepY(), thrust.y(), "thrust y for a nozzle facing " + direction);
            assertEquals(-direction.getStepZ(), thrust.z(), "thrust z for a nozzle facing " + direction);
        }
    }

    @Test
    @DisplayName("ofSteps resolves Minecraft's own steps back to the facing it mapped from")
    void stepsRoundTripThroughMinecraft() {
        for (Direction direction : Direction.values()) {
            assertEquals(
                    VsBlockFacings.of(direction),
                    BlockFacing.ofSteps(
                            direction.getStepX(), direction.getStepY(), direction.getStepZ()));
        }
    }

    // Minecraft's three facing properties, built exactly as BlockStateProperties builds them. The
    // constants themselves cannot be loaded here: that class's initialiser registers sounds, which
    // needs the game's registries.
    private static final DirectionProperty FACING = DirectionProperty.create("facing");
    private static final DirectionProperty HORIZONTAL_FACING =
            DirectionProperty.create("facing", Direction.Plane.HORIZONTAL);
    private static final DirectionProperty FACING_HOPPER =
            DirectionProperty.create("facing", direction -> direction != Direction.UP);

    @Test
    @DisplayName("Minecraft's six-way and four-way facing properties are different properties")
    void horizontalFacingIsNotFacing() {
        // The trap the lookup below exists for, asserted against Minecraft's own equality: a state
        // that declares the four-way facing does not have the six-way one, so looking the six-way
        // one up misses every console, viewport, viewscreen and hull camera.
        assertFalse(FACING.equals(HORIZONTAL_FACING));
        assertFalse(FACING.equals(FACING_HOPPER));
        assertEquals(FACING.getName(), HORIZONTAL_FACING.getName());
    }

    @Test
    @DisplayName("the facing property is found whichever of Minecraft's three a block declares")
    void facingPropertyIsFoundForEveryVariant() {
        BooleanProperty powered = BooleanProperty.create("powered");
        for (DirectionProperty facing : List.of(FACING, HORIZONTAL_FACING, FACING_HOPPER)) {
            List<Property<?>> declared = List.of(powered, facing, BooleanProperty.create("waterlogged"));
            Optional<DirectionProperty> found = VsBlockFacings.facingProperty(declared);
            assertTrue(found.isPresent(), "no facing found among " + declared);
            assertSame(facing, found.orElseThrow(), "the lookup must return the property the block declares");
        }
    }

    @Test
    @DisplayName("a block without a facing has none, even with another direction-valued property")
    void noFacingPropertyMeansNone() {
        assertTrue(VsBlockFacings.facingProperty(List.of(EnumProperty.create("axis", Direction.Axis.class),
                BooleanProperty.create("powered"))).isEmpty());
        assertTrue(VsBlockFacings.facingProperty(List.of(DirectionProperty.create("vertical_direction",
                Direction.UP, Direction.DOWN))).isEmpty());
    }

    @Test
    @DisplayName("a four-way facing admits exactly the horizontal facings a plan can ask for")
    void horizontalFacingAdmitsOnlyHorizontalFacings() {
        DirectionProperty horizontal = VsBlockFacings.facingProperty(List.of(HORIZONTAL_FACING)).orElseThrow();
        for (BlockFacing facing : BlockFacing.values()) {
            boolean vertical = facing == BlockFacing.UP || facing == BlockFacing.DOWN;
            assertEquals(!vertical, horizontal.getPossibleValues().contains(VsBlockFacings.toDirection(facing)),
                    facing + " on a four-way block");
        }
    }
}
