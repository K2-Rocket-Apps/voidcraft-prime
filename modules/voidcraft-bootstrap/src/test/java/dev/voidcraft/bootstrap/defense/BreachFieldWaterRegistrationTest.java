package dev.voidcraft.bootstrap.defense;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.defense.BreachFieldBlock;
import dev.voidcraft.adapter.fabric.defense.DefenseRegistrations;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Water beside a breach field does not wash it away. Vanilla's flow never asks a block's {@code canBeReplaced}: a block
 * with no collision, like a torch, is washed off, and a breach field has none. A field that seals a flooded hole has
 * water against it, so it would be gone again a few ticks after it formed.
 *
 * <p>Asks vanilla's own flow rule about the real registered block. Building it needs the registries open, so this is
 * tagged {@code registry} and runs in a JVM of its own in {@code ./gradlew registryTest}.
 */
@Tag("registry")
class BreachFieldWaterRegistrationTest {

    @BeforeAll
    static void blocksCanBeBuilt() throws ReflectiveOperationException {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                setField(registry, "frozen", false);
            }
            for (Registry<?> intrusive : List.of(BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM)) {
                setField(intrusive, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            }
            DefenseRegistrations.registerAll();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                registry.freeze();
            }
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    private static void setField(Object registry, String name, Object value) throws ReflectiveOperationException {
        Field field = MappedRegistry.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(registry, value);
    }

    @Test
    @DisplayName("neither water nor lava flows into a breach field's cell, in any phase")
    void fluidDoesNotFlowIntoAField() throws ReflectiveOperationException {
        assertTrue(flowsInto(Blocks.TORCH.defaultBlockState(), Fluids.WATER), "the rule asked is the one that washes");
        assertFalse(flowsInto(Blocks.STONE.defaultBlockState(), Fluids.WATER));
        for (BreachFieldBlock.Phase phase : BreachFieldBlock.Phase.values()) {
            BlockState field = DefenseRegistrations.BREACH_FIELD_BLOCK.defaultBlockState()
                    .setValue(BreachFieldBlock.PHASE, phase);
            field.initCache();
            for (Fluid fluid : List.of(Fluids.WATER, Fluids.FLOWING_WATER, Fluids.LAVA, Fluids.FLOWING_LAVA)) {
                assertFalse(flowsInto(field, fluid), fluid + " washes away a " + phase + " breach field");
            }
        }
    }

    /** Vanilla's own answer to "may this fluid flow into this block's cell". */
    private static boolean flowsInto(BlockState state, Fluid fluid) throws ReflectiveOperationException {
        Method rule = FlowingFluid.class.getDeclaredMethod("canHoldFluid", BlockGetter.class, BlockPos.class,
                BlockState.class, Fluid.class);
        rule.setAccessible(true);
        return (boolean) rule.invoke(Fluids.WATER, EmptyBlockGetter.INSTANCE, BlockPos.ZERO, state, fluid);
    }
}
