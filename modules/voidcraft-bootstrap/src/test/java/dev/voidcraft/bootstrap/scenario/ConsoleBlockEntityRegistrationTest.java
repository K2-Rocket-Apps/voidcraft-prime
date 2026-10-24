package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlock;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every console block a built-in hull places makes its block entity through the real registrations.
 *
 * <p>The in-process scenarios ({@link ScenarioHarness}) give a console block no block entity: they bind a station at
 * its cell from their own {@link ScenarioHarness#CONSOLES} table. So a console whose block entity the real
 * registration cannot make passed every scenario test while {@code /voidcraftdev ship spawn endeavour} failed at
 * {@code endeavour-fit} on a live server with "no registered bridge station block entity type for
 * voidcraft:computer": {@link BridgeRegistrations#stationBlockEntityTypeFor} had no Computer Station branch, so
 * placing the block threw in {@code BridgeStationBlock#newBlockEntity}.
 *
 * <p>This test bootstraps vanilla, reopens Minecraft's real built-in registries the way they stand while Fabric runs a
 * mod's initializer (unfrozen, the block and item registries handing out intrusive holders: the only state in which a
 * {@link Block} can be made outside Fabric's launch), runs the production {@link BridgeRegistrations#registerAll()}
 * into them and freezes them again. Then it asks every console block the harness's table names, and every bridge
 * station block registered, to make its block entity exactly as placing it in a world does. What it does not have is
 * Fabric Loader itself: no mixins and no registry sync. Because it changes the JVM's registries it runs in a JVM of its
 * own: it is tagged {@code registry} and runs in {@code ./gradlew registryTest}, which {@code check} (and so
 * {@code build}) depends on.
 */
@Tag("registry")
class ConsoleBlockEntityRegistrationTest {

    @BeforeAll
    static void registerIntoTheRealRegistries() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            // Reopen the built-in registries as they stand while Fabric runs every mod's initializer: unfrozen,
            // and the block and item registries handing out intrusive holders. Then the real registration runs and
            // the registries are frozen again, which also validates that every block and item made was registered.
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                setField(registry, "frozen", false);
            }
            setField(BuiltInRegistries.BLOCK, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            setField(BuiltInRegistries.ITEM, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            BridgeRegistrations.registerAll();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                registry.freeze();
            }
        } finally {
            System.setOut(out);
            System.setErr(err);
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
    @DisplayName("every console block a built-in hull places makes its block entity, with the hull's own role")
    void everyHullConsoleMakesItsBlockEntity() {
        List<String> failures = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<BlockTypeId, StationRole> console : ScenarioHarness.CONSOLES.entrySet()) {
            if (console.getValue().equals(StationRoles.CONN)) {
                // The Conn is a seat (ADR-0129), not a bridge station block; SeatRegistrations owns it.
                continue;
            }
            ResourceLocation id = new ResourceLocation(console.getKey().namespace(), console.getKey().path());
            Block block = BuiltInRegistries.BLOCK.get(id);
            if (block == Blocks.AIR) {
                failures.add(id + ": not a registered block");
                continue;
            }
            if (!(block instanceof BridgeStationBlock station)) {
                failures.add(id + ": registered as " + block.getClass().getSimpleName() + ", not a bridge station");
                continue;
            }
            if (!station.role().equals(console.getValue())) {
                failures.add(id + ": declares role " + station.role() + ", the hulls bind " + console.getValue());
                continue;
            }
            String problem = makesItsBlockEntity(id, station);
            if (problem != null) {
                failures.add(problem);
            }
            checked++;
        }
        if (!failures.isEmpty()) {
            fail("console blocks that cannot be placed on a live server:\n  " + String.join("\n  ", failures));
        }
        assertTrue(checked >= 9, "the harness names at least the nine bridge consoles, saw " + checked);
    }

    @Test
    @DisplayName("every registered bridge station block, for every built-in role it declares, makes its block entity")
    void everyRegisteredStationBlockMakesItsBlockEntity() {
        List<String> failures = new ArrayList<>();
        List<StationRole> roles = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof BridgeStationBlock station) {
                ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
                roles.add(station.role());
                String problem = makesItsBlockEntity(id, station);
                if (problem != null) {
                    failures.add(problem);
                }
            }
        }
        if (!failures.isEmpty()) {
            fail("bridge station blocks that cannot be placed:\n  " + String.join("\n  ", failures));
        }
        assertTrue(roles.contains(StationRoles.COMPUTER), "the Computer Station is among them: " + roles);
        for (StationRole role : StationRoles.builtIn()) {
            if (!role.equals(StationRoles.CONN)) {
                assertTrue(roles.contains(role), role + " has a registered bridge station block");
                assertNotNull(BridgeRegistrations.stationBlockEntityTypeFor(role), role + " block entity type");
            }
        }
        assertFalse(roles.isEmpty(), "bridge station blocks are registered");
    }

    /** What placing the block does: {@code newBlockEntity}, and a type that accepts the block's state. */
    private static String makesItsBlockEntity(ResourceLocation id, BridgeStationBlock station) {
        BlockState state = station.defaultBlockState();
        BlockEntity entity;
        try {
            entity = station.newBlockEntity(BlockPos.ZERO, state);
        } catch (RuntimeException exception) {
            return id + ": newBlockEntity threw " + exception;
        }
        if (entity == null) {
            return id + ": newBlockEntity made nothing";
        }
        BridgeStationBlockEntity console = assertInstanceOf(BridgeStationBlockEntity.class, entity, id.toString());
        if (!entity.getType().isValid(state)) {
            return id + ": its block entity type " + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType())
                    + " does not accept the block";
        }
        if (!id.equals(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()))) {
            return id + ": its block entity type is registered as "
                    + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType());
        }
        assertEquals(station.role(), console.role(), id + ": the block entity's role");
        return null;
    }
}
