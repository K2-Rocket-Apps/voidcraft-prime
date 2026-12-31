package dev.voidcraft.adapter.fabric.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.client.audio.TransporterLoopClient;
import dev.voidcraft.adapter.fabric.transporter.TransporterIds;
import dev.voidcraft.adapter.fabric.transporter.TransporterMachineBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations;
import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every registered pattern buffer is drawn with a buffer's motes and no core is, and every registered core is heard.
 *
 * <p>The supercapital and strategic buffers (ADR-0174) were left out of the renderer's list, so both showed a core's
 * coil lights across their windows; the two new cores were left out of the sounds' list, so neither hummed, scanned
 * or charged aloud. The blocks come from the registry the production registration fills, so a class
 * added later fails here by itself. It reopens the built-in registries as {@code ConsoleBlockEntityRegistrationTest}
 * does, and so runs in {@code ./gradlew registryTest}, in its own JVM.
 */
@Tag("registry")
class TransporterEquipmentRegistrationTest {

    /** Every transporter cabinet in the block registry, by its path. */
    private static final Map<String, Block> MACHINES = new TreeMap<>();

    @BeforeAll
    static void registerIntoTheRealRegistries() {
        VanillaRegistries.bootstrap();
        for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
            setField(registry, "frozen", false);
        }
        setField(BuiltInRegistries.BLOCK, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
        setField(BuiltInRegistries.ITEM, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
        TransporterRegistrations.registerAll();
        for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
            registry.freeze();
        }
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof TransporterMachineBlock) {
                MACHINES.put(BuiltInRegistries.BLOCK.getKey(block).getPath(), block);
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
    @DisplayName("every pattern buffer, of every class, is drawn as a buffer and every core as a core")
    void everyRegisteredMachineIsDrawnAsWhatItIs() {
        Map<String, Boolean> expected = new TreeMap<>();
        String buffer = TransporterIds.BUFFER.getPath();
        MACHINES.keySet().forEach(path -> expected.put(path, path.equals(buffer) || path.startsWith(buffer + "_")));
        Map<String, Boolean> drawn = new TreeMap<>();
        MACHINES.forEach((path, block) -> drawn.put(path, TransporterEquipmentRenderer.isBuffer(block)));
        assertEquals(expected, drawn);
        assertEquals(4, expected.values().stream().filter(drawnAsBuffer -> drawnAsBuffer).count(),
                "standard, capital, supercapital and strategic");
    }

    @Test
    @DisplayName("every transporter core, of every class, sounds as a core and no buffer does")
    void everyRegisteredCoreIsHeard() {
        Map<String, Boolean> expected = new TreeMap<>();
        String core = TransporterIds.CORE.getPath();
        MACHINES.keySet().forEach(path -> expected.put(path, path.equals(core) || path.startsWith(core + "_")));
        Map<String, Boolean> heard = new TreeMap<>();
        MACHINES.forEach((path, block) -> heard.put(path, TransporterLoopClient.isCore(block)));
        assertEquals(expected, heard);
        assertEquals(5, expected.values().stream().filter(heardAsCore -> heardAsCore).count(), "one of each class");
    }
}
