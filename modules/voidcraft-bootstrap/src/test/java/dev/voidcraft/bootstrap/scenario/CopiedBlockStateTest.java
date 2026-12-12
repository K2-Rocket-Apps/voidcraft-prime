package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.reflect.ClassPath;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.Property;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Which block-state properties a ship copy carries (ADR-0144), and the guard that keeps the answer honest: every
 * property a Voidcraft block class declares must be classified here as built configuration or as a projection of
 * runtime state, so a new block with a new property cannot be copied wrongly by default.
 */
class CopiedBlockStateTest {

    private static final BlockTypeId BREAKER = new BlockTypeId("voidcraft", "power_breaker");
    private static final BlockTypeId TRAPDOOR = new BlockTypeId("minecraft", "oak_trapdoor");

    @BeforeAll
    static void bootstrapVanilla() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    @Test
    @DisplayName("a Voidcraft block's projections are dropped and its configuration kept")
    void projectionsAreDroppedAndConfigurationKept() {
        BlockProperties both = BlockProperties.of(Map.of("open", "true", "heat", "3", "load", "2", "alert_level", "1",
                "flight_style", "6", "flight_comparison", "true"));
        assertEquals(Map.of("flight_style", "6", "flight_comparison", "true"),
                CopiedBlockState.carried(BREAKER, both).values());
        var core = new BlockTypeId("voidcraft", "ship_assembly_core");
        assertEquals(Map.of(), CopiedBlockState.carried(core, BlockProperties.of(Map.of("status", "4"))).values());
    }

    @Test
    @DisplayName("a block of any other namespace keeps everything: an open trapdoor was built open")
    void otherNamespacesKeepEverything() {
        BlockProperties open = BlockProperties.of(Map.of("open", "true", "half", "top"));
        assertSame(open, CopiedBlockState.carried(TRAPDOOR, open));
        assertSame(BlockProperties.NONE, CopiedBlockState.carried(BREAKER, BlockProperties.NONE));
    }

    @Test
    @DisplayName("every property a Voidcraft block class declares is classified, and nothing classified is stale")
    void everyDeclaredPropertyIsClassified() throws IOException {
        Set<String> declared = new TreeSet<>();
        ClassLoader loader = CopiedBlockStateTest.class.getClassLoader();
        // Every package of the mod: this test's own, less its last three segments (bootstrap.scenario).
        String own = CopiedBlockStateTest.class.getPackageName();
        String mod = own.substring(0, own.lastIndexOf('.', own.lastIndexOf('.', own.lastIndexOf('.') - 1) - 1));
        for (ClassPath.ClassInfo info : ClassPath.from(loader).getTopLevelClassesRecursive(mod)) {
            Class<?> type;
            try {
                type = Class.forName(info.getName(), false, loader);
            } catch (ClassNotFoundException | LinkageError unloadable) {
                continue;
            }
            if (!Block.class.isAssignableFrom(type)) {
                continue;
            }
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && Property.class.isAssignableFrom(field.getType())) {
                    try {
                        field.setAccessible(true);
                        Property<?> property = (Property<?>) field.get(null);
                        if (property != null && !property.getName().equals("facing")) {
                            declared.add(property.getName());
                        }
                    } catch (ReflectiveOperationException | LinkageError unreadable) {
                        throw new AssertionError(type.getName() + "." + field.getName()
                                + " cannot be read, so the guard cannot see its property", unreadable);
                    }
                }
            }
        }
        Set<String> classified = new TreeSet<>(CopiedBlockState.RUNTIME_PROJECTIONS);
        classified.addAll(CopiedBlockState.CONFIGURATION);
        Set<String> unclassified = new TreeSet<>(declared);
        unclassified.removeAll(classified);
        assertTrue(unclassified.isEmpty(), "Voidcraft blocks declare properties " + unclassified
                + " that CopiedBlockState has not classified: add each to RUNTIME_PROJECTIONS if a server tick writes"
                + " it from component state, or to CONFIGURATION if a builder sets it (ADR-0144)");
        Set<String> stale = new TreeSet<>(classified);
        stale.removeAll(declared);
        assertTrue(stale.isEmpty(), "CopiedBlockState classifies " + stale + ", which no Voidcraft block declares; "
                + "declared: " + declared);
    }
}
