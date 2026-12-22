package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.weapon.FlakCannonBlock;
import dev.voidcraft.adapter.fabric.weapon.WeaponMountBlock;
import dev.voidcraft.adapter.fabric.weapon.WeaponRegistrations;
import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentGrade;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every flak cannon the mod registers is drawn with a turret of its own class.
 *
 * <p>The supercapital and strategic cannons (ADR-0174) were registered, fired and had turret shapes, but the renderer
 * found a block's class in a list of three comparisons that nobody added them to, so both stood in the game as a bare
 * base with no gun. This test reads the blocks from the registry the production registration fills, not from a list of
 * its own, so a sixth class fails here by itself. It reopens the built-in registries as
 * {@code ConsoleBlockEntityRegistrationTest} does and so runs in {@code ./gradlew registryTest}, in its own JVM.
 */
@Tag("registry")
class FlakCannonRegistrationTest {

    /** Every flak cannon in the block registry, by its path. */
    private static final Map<String, Block> CANNONS = new TreeMap<>();

    @BeforeAll
    static void registerIntoTheRealRegistries() {
        VanillaRegistries.bootstrap();
        for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
            setField(registry, "frozen", false);
        }
        setField(BuiltInRegistries.BLOCK, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
        setField(BuiltInRegistries.ITEM, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
        WeaponRegistrations.registerAll();
        for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
            registry.freeze();
        }
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof FlakCannonBlock) {
                CANNONS.put(BuiltInRegistries.BLOCK.getKey(block).getPath(), block);
            }
        }
    }

    private static void setField(Object registry, String name, Object value) {
        try {
            Field field = MappedRegistry.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(registry, value);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("cannot reopen " + registry + " (" + name + ")", exception);
        }
    }

    @Test
    @DisplayName("every registered flak cannon resolves to the class its id names")
    void everyRegisteredFlakCannonResolvesToItsClass() {
        Map<String, ComponentGrade> expected = new TreeMap<>();
        Map<String, ComponentGrade> resolved = new TreeMap<>();
        for (ComponentGrade grade : WeaponTypes.FLAK_GRADES) {
            expected.put(GradedBlocks.variant(WeaponTypes.FLAK_CANNON_BLOCK, grade).path(), grade);
        }
        CANNONS.forEach((path, block) -> resolved.put(path, FlakCannonRenderer.gradeOf(block)));
        assertEquals(expected, resolved, "a cannon with no class here has no turret in the game");
    }

    @Test
    @DisplayName("every registered flak cannon gives the renderer a mount in every facing")
    void everyFacingOfEveryCannonHasAMount() {
        List<String> missing = new ArrayList<>();
        CANNONS.forEach((path, block) -> {
            for (Direction facing : Direction.values()) {
                FlakTurretClientState.Mount mount = FlakCannonRenderer.mountOf(
                        block.defaultBlockState().setValue(WeaponMountBlock.FACING, facing));
                if (mount == null || mount.facing() != facing.get3DDataValue()
                        || FlakTurretMotion.spec(mount.grade()).grade() != mount.grade()) {
                    missing.add(path + " facing " + facing + ": " + mount);
                }
            }
        });
        assertEquals(List.of(), missing);
    }

    @Test
    @DisplayName("a block that is no flak cannon has no flak class, even one of a class")
    void otherBlocksHaveNoFlakClass() {
        assertNull(FlakCannonRenderer.gradeOf(Blocks.STONE));
        assertNull(FlakCannonRenderer.gradeOf(WeaponRegistrations.PHASER_ARRAY_CAPITAL_BLOCK));
        assertNull(FlakCannonRenderer.mountOf(Blocks.STONE.defaultBlockState()));
    }
}
