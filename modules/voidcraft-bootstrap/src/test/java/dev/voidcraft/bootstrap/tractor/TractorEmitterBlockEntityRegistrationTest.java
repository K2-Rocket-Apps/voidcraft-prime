package dev.voidcraft.bootstrap.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.tractor.TractorEmitterBlock;
import dev.voidcraft.adapter.fabric.tractor.TractorEmitterBlockEntity;
import dev.voidcraft.adapter.fabric.tractor.TractorEmitterBlockEntityUpgrade;
import dev.voidcraft.adapter.fabric.tractor.TractorIds;
import dev.voidcraft.adapter.fabric.tractor.TractorRegistrations;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The tractor emitter's drawing-only block entity (tractor v2, picture plan P1): every emitter class makes one, the
 * one type accepts all five blocks in all six facings, and a chunk saved before the emitter had one gains it on load.
 */
@Tag("registry")
class TractorEmitterBlockEntityRegistrationTest {

    private static final List<ResourceLocation> EMITTERS = List.of(
            TractorIds.TRACTOR_EMITTER_LIGHT, TractorIds.TRACTOR_EMITTER, TractorIds.TRACTOR_EMITTER_CAPITAL,
            TractorIds.TRACTOR_EMITTER_SUPERCAPITAL, TractorIds.TRACTOR_EMITTER_STRATEGIC);

    @BeforeAll
    static void registerIntoTheRealRegistries() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                setField(registry, "frozen", false);
            }
            setField(BuiltInRegistries.BLOCK, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            setField(BuiltInRegistries.ITEM, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            TractorRegistrations.registerAll();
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
    @DisplayName("every emitter class makes the one drawing block entity, accepted in all six facings")
    void everyEmitterMakesItsBlockEntity() {
        ResourceLocation typeId = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(TractorRegistrations.EMITTER_BLOCK_ENTITY);
        assertEquals(TractorIds.TRACTOR_EMITTER, typeId, "the type's id");
        assertTrue(TractorEmitterBlockEntityUpgrade.listening(), "registration listens for chunk loads");
        for (ResourceLocation id : EMITTERS) {
            Block block = BuiltInRegistries.BLOCK.get(id);
            assertTrue(block != Blocks.AIR, id + " is registered");
            TractorEmitterBlock emitter = assertInstanceOf(TractorEmitterBlock.class, block, id.toString());
            assertInstanceOf(EntityBlock.class, emitter, id + " is an entity block");
            for (Direction facing : Direction.values()) {
                BlockState state = emitter.defaultBlockState().setValue(TractorEmitterBlock.FACING, facing);
                assertTrue(state.hasBlockEntity(), id + " " + facing + " has a block entity");
                BlockEntity entity = ((EntityBlock) emitter).newBlockEntity(BlockPos.ZERO, state);
                assertNotNull(entity, id + " " + facing + " makes one");
                TractorEmitterBlockEntity drawn = assertInstanceOf(TractorEmitterBlockEntity.class, entity);
                assertTrue(entity.getType().isValid(state), id + " " + facing + " is accepted by the type");
                assertEquals(facing, drawn.facing(), id + " its facing");
                assertEquals(RenderShape.MODEL, emitter.getRenderShape(state),
                        id + " keeps its plain model (drawn beyond the mesh's far level)");
            }
        }
    }

    @Test
    @DisplayName("a chunk saved before the emitter had a block entity gains one per emitter, once, and only there")
    void oldChunksGainTheBlockEntity() {
        FakeChunk chunk = new FakeChunk(3);
        BlockState standard = TractorRegistrations.TRACTOR_EMITTER_BLOCK.defaultBlockState();
        BlockState capital = TractorRegistrations.TRACTOR_EMITTER_CAPITAL_BLOCK.defaultBlockState()
                .setValue(TractorEmitterBlock.FACING, Direction.UP);
        chunk.put(1, 3, 4, 5, standard, false);
        chunk.put(1, 6, 7, 8, capital, true);
        chunk.put(2, 0, 0, 0, capital, false);
        chunk.put(2, 1, 0, 0, Blocks.STONE.defaultBlockState(), false);

        assertEquals(2, TractorEmitterBlockEntityUpgrade.upgrade(chunk), "two emitters lacked one");
        assertEquals(Set.of(List.of(1, 3, 4, 5), List.of(2, 0, 0, 0)), chunk.created, "made where they lacked one");
        assertTrue(chunk.scanned.stream().noneMatch(cell -> cell.get(0) == 0),
                "a section whose palette holds no emitter is never read cell by cell");

        chunk.created.clear();
        assertEquals(0, TractorEmitterBlockEntityUpgrade.upgrade(chunk), "a second load makes none");
        assertTrue(chunk.created.isEmpty());
    }

    /** Three sections of 16^3 cells; air unless put. */
    private static final class FakeChunk implements TractorEmitterBlockEntityUpgrade.Chunk {
        private final int sections;
        private final Map<List<Integer>, BlockState> states = new HashMap<>();
        private final Set<List<Integer>> entities = new HashSet<>();
        final Set<List<Integer>> created = new HashSet<>();
        final List<List<Integer>> scanned = new ArrayList<>();

        FakeChunk(int sections) {
            this.sections = sections;
        }

        void put(int section, int x, int y, int z, BlockState state, boolean hasEntity) {
            states.put(List.of(section, x, y, z), state);
            if (hasEntity) {
                entities.add(List.of(section, x, y, z));
            }
        }

        @Override
        public int sectionCount() {
            return sections;
        }

        @Override
        public boolean mayHold(int section, Predicate<BlockState> wanted) {
            return states.entrySet().stream().anyMatch(e -> e.getKey().get(0) == section && wanted.test(e.getValue()));
        }

        @Override
        public BlockState state(int section, int x, int y, int z) {
            scanned.add(List.of(section, x, y, z));
            return states.getOrDefault(List.of(section, x, y, z), Blocks.AIR.defaultBlockState());
        }

        @Override
        public boolean ensureBlockEntity(int section, int x, int y, int z) {
            List<Integer> cell = List.of(section, x, y, z);
            if (entities.contains(cell)) {
                return false;
            }
            entities.add(cell);
            created.add(cell);
            return true;
        }
    }
}
