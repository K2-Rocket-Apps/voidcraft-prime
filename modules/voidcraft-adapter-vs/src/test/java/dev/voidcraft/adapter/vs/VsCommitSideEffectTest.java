package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.redstone.NeighborUpdater;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What Minecraft does by itself while a Ship API commit writes its plan. A door whose floor a hit breaks falls off
 * inside the commit's own {@code setBlock}, in a cell the plan never named: nobody was told, so the room it closed
 * went on holding air through an open doorway.
 *
 * <p>The adapter, the mixin's entry point and vanilla's own shape rules (a door's {@code updateShape}, a pane's) are
 * the real ones. The level is a stand-in that keeps blocks in a map, sends the shape updates of one {@code setBlock}
 * as vanilla's level does, and reports every change as {@code LevelBlockChangeMixin} does. The engine only answers
 * which ship a block belongs to.
 */
class VsCommitSideEffectTest {

    private static final long ENGINE_ID = 7L;
    private static final BlockPos FLOOR = new BlockPos(0, 0, 0);
    private static final BlockPos DOOR = FLOOR.above();
    private static final BlockPos DOOR_TOP = DOOR.above();

    private static StandInEngine engine;

    private StandInLevel level;
    private VsShipAdapter adapter;
    private VsShipRecord record;
    private final List<ShipStructureChange> heard = new ArrayList<>();
    private final Set<BlockCell> replaced = new HashSet<>();

    @BeforeAll
    static void standInEngine() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
        engine = StandInEngine.install(OptionalLong.of(ENGINE_ID));
    }

    @AfterAll
    static void realEngine() {
        engine.close();
    }

    @BeforeEach
    void aShipOnAServer() throws ReflectiveOperationException {
        DedicatedServer server = StandInEngine.allocate(DedicatedServer.class);
        level = StandInEngine.allocate(StandInLevel.class);
        level.server = server;
        level.blocks = new HashMap<>();
        level.stubborn = new HashSet<>();
        level.chunks = StandInEngine.allocate(Resident.class);
        StandInEngine.set(MinecraftServer.class, server, "levels", Map.of(Level.OVERWORLD, level));
        StandInEngine.set(MinecraftServer.class, server, "serverThread", Thread.currentThread());

        adapter = StandInEngine.adapter(server);
        record = new VsShipRecord(new ShipKey(1L), ENGINE_ID, new DimensionKey("minecraft", "overworld"), 2,
                new TickStamp(0L));
        record.transitionTo(ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(0L));
        record.transitionTo(ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(0L));
        this.<Map<ShipKey, VsShipRecord>>field("byKey").put(record.key(), record);
        this.<Map<Long, VsShipRecord>>field("byEngineId").put(ENGINE_ID, record);
        this.<Map<MinecraftServer, VsShipAdapter>>field("ACTIVE_BY_SERVER").put(server, adapter);
        adapter.blocks().addStructureListener(heard::add);
        adapter.onBlockReplacement((ship, cell) -> replaced.add(cell));

        level.blocks.put(FLOOR, Blocks.STONE.defaultBlockState());
        level.blocks.put(DOOR, Blocks.IRON_DOOR.defaultBlockState());
        level.blocks.put(DOOR_TOP, Blocks.IRON_DOOR.defaultBlockState()
                .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    @Test
    @DisplayName("a door that falls off when a hit breaks the floor under it is reported, both halves of it")
    void aDoorThatFallsOffDuringAHitIsReported() {
        adapter.blocks().commitWithoutStructureNotification(plan(remove(FLOOR))).orElseThrow();
        assertEquals(Blocks.AIR.defaultBlockState(), level.getBlockState(DOOR), "vanilla took the door away");
        assertEquals(Blocks.AIR.defaultBlockState(), level.getBlockState(DOOR_TOP));

        adapter.beginTick(1L);
        assertEquals(Set.of(cell(DOOR), cell(DOOR_TOP)), reported(),
                "the door's two cells are told to the ship, and the plan's own cell is not told a second time");
        assertEquals(Set.of(cell(DOOR), cell(DOOR_TOP)), replaced, "and whatever wear they carried is gone with them");
        heard.clear();
        adapter.beginTick(2L);
        assertEquals(List.of(), heard, "once");
    }

    @Test
    @DisplayName("so is one that falls off when a repair or a build takes its floor, and one whose plan was undone")
    void anyCommitReportsWhatFellOff() {
        adapter.blocks().commit(plan(remove(FLOOR))).orElseThrow();
        assertEquals(Set.of(cell(FLOOR)), reported(), "the commit's own change, at once");
        heard.clear();
        adapter.beginTick(1L);
        assertEquals(Set.of(cell(DOOR), cell(DOOR_TOP)), reported());
    }

    @Test
    @DisplayName("a plan that fails and is rolled back does not put the door back, so the door is still reported")
    void aRolledBackCommitReportsWhatFellOff() {
        BlockPos stubborn = new BlockPos(3, 0, 0);
        level.blocks.put(stubborn, Blocks.STONE.defaultBlockState());
        level.stubborn.add(stubborn);
        assertThrows(RuntimeException.class, () -> adapter.blocks().commitWithoutStructureNotification(
                plan(remove(FLOOR), remove(stubborn))));
        assertEquals(Blocks.STONE.defaultBlockState(), level.getBlockState(FLOOR), "the floor was put back");
        assertEquals(Blocks.AIR.defaultBlockState(), level.getBlockState(DOOR), "the door was not");
        adapter.beginTick(1L);
        assertEquals(Set.of(cell(DOOR), cell(DOOR_TOP)), reported());
    }

    /** The rule this must not break: a hit is not a player's edit, or every hit restarts her component discovery. */
    @Test
    @DisplayName("a hit on plain plating is still not echoed, nor a pane that only changes shape beside the hole")
    void aHitItselfIsNotEchoed() {
        BlockPos plate = new BlockPos(10, 0, 0);
        BlockPos pane = plate.east();
        level.blocks.put(plate, Blocks.STONE.defaultBlockState());
        BlockState joined = Blocks.GLASS_PANE.defaultBlockState()
                .setValue(net.minecraft.world.level.block.CrossCollisionBlock.WEST, true);
        level.blocks.put(pane, joined);
        adapter.blocks().commitWithoutStructureNotification(plan(remove(plate))).orElseThrow();
        assertEquals(Blocks.GLASS_PANE.defaultBlockState(), level.getBlockState(pane), "the pane let go of the plate");
        adapter.beginTick(1L);
        assertEquals(List.of(), heard);
        assertEquals(Set.of(), replaced);
    }

    private Set<BlockCell> reported() {
        Set<BlockCell> cells = new HashSet<>();
        for (ShipStructureChange change : heard) {
            assertEquals(record.handle(), change.ship());
            for (int x = change.region().min().x(); x <= change.region().max().x(); x++) {
                for (int y = change.region().min().y(); y <= change.region().max().y(); y++) {
                    for (int z = change.region().min().z(); z <= change.region().max().z(); z++) {
                        assertTrue(cells.add(new BlockCell(x, y, z)), "each cell once");
                    }
                }
            }
        }
        return cells;
    }

    private BlockMutationPlan plan(BlockMutation... mutations) {
        return new BlockMutationPlan(record.handle(), new PlanId(1L), List.of(mutations));
    }

    private static BlockMutation remove(BlockPos pos) {
        return new BlockMutation.RemoveBlock(cell(pos));
    }

    private static BlockCell cell(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    /** One dimension's blocks in a map. Never constructed: {@link StandInEngine#allocate}. */
    private static final class StandInLevel extends ServerLevel {
        MinecraftServer server;
        Map<BlockPos, BlockState> blocks;
        /** Cells no write takes in. */
        Set<BlockPos> stubborn;
        ServerChunkCache chunks;

        private StandInLevel() {
            super(null, null, null, null, null, null, null, false, 0L, null, false, null);
        }

        @Override
        public MinecraftServer getServer() {
            return server;
        }

        @Override
        public ServerChunkCache getChunkSource() {
            return chunks;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return Level.OVERWORLD;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos.immutable(), Blocks.AIR.defaultBlockState());
        }

        @Override
        public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursion) {
            BlockPos at = pos.immutable();
            BlockState before = getBlockState(at);
            if (before == state || stubborn.contains(at)) {
                return false;
            }
            blocks.put(at, state);
            if ((flags & Block.UPDATE_KNOWN_SHAPE) == 0 && recursion > 0) {
                state.updateNeighbourShapes(this, at, flags & ~(Block.UPDATE_NEIGHBORS | Block.UPDATE_SUPPRESS_DROPS),
                        recursion - 1);
            }
            VsShipAdapter.observeAuthoredBlockChange(this, at, before.getBlock() != state.getBlock());
            return true;
        }

        @Override
        public void neighborShapeChanged(Direction direction, BlockState state, BlockPos pos, BlockPos from, int flags,
                int recursion) {
            NeighborUpdater.executeShapeUpdate(this, direction, state, pos, from, flags, recursion);
        }

        @Override
        public boolean destroyBlock(BlockPos pos, boolean drop, Entity by, int recursion) {
            return setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL, recursion);
        }
    }

    /** Every chunk is there. */
    private static final class Resident extends ServerChunkCache {
        private Resident() {
            super(null, null, null, null, null, null, 0, 0, false, null, null, null);
        }

        @Override
        public boolean hasChunk(int x, int z) {
            return true;
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T field(String name) throws ReflectiveOperationException {
        Field field = VsShipAdapter.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(adapter);
    }
}
