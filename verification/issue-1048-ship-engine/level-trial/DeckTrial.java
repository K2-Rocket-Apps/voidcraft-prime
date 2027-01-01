package dev.voidcraft.trial;

import dev.voidcraft.adapter.fabric.aboard.ShipCellShapes;
import dev.voidcraft.engine.live.BodySlide;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Real state and neighbour lookups in a private level. The moving box is a probe, not a connected player. */
final class DeckTrial {
    private static final BlockPos BASE = new BlockPos(ShipBand.ORIGIN_XZ, 1280, ShipBand.ORIGIN_XZ);
    private static final DimensionKey WORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipFrame FRAME = new ShipFrame(WORLD, ShipBand.PIVOT, WorldPoint.ORIGIN,
            Rotation.IDENTITY, 1);

    static void run(MinecraftServer server) throws Exception {
        var host = server.overworld();
        int loaded = host.getChunkSource().getLoadedChunksCount();
        try (var deck = new ShipLevel(server, host); var twin = new ShipLevel(server, host)) {
            var door = Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                    Direction.NORTH);
            var gate = Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                    Direction.NORTH);
            var hatch = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                    Direction.NORTH);
            for (boolean opened : new boolean[] {false, true, false}) {
                door(deck, door, opened);
                door(twin, door, !opened);
                checkPath(deck, "door", opened, false, true);
                checkPath(twin, "other ship door", !opened, false, true);
                put(deck, BASE.above(), Blocks.AIR.defaultBlockState());
                put(deck, BASE, gate.setValue(BlockStateProperties.OPEN, opened));
                checkPath(deck, "gate", opened, false, false);
                put(deck, BASE, hatch.setValue(BlockStateProperties.OPEN, opened));
                checkPath(deck, "trapdoor", opened, true, false);
            }
            put(deck, BASE, Blocks.STONE_SLAB.defaultBlockState());
            var start = standing(0.5, 2, 0.5);
            var fall = BodySlide.resolve(start, new WorldVector(0, -5, 0), FRAME, shapes(deck, BASE));
            if (Math.abs(fall.travelled().y() + 1.5) > 1e-10) throw new AssertionError("slab " + fall);
            System.out.println("LEVEL_TRIAL slab feet stopped at 0.5");
            put(deck, BASE, Blocks.LADDER.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                    Direction.NORTH));
            checkPath(deck, "ladder", false, false, false);
            put(deck, BASE, Blocks.AIR.defaultBlockState());
            checkPlate(deck);
        }
        int after = host.getChunkSource().getLoadedChunksCount();
        if (after != loaded) throw new AssertionError("Host chunk count " + loaded + " -> " + after);
        System.out.println("LEVEL_TRIAL DECK host chunks before=" + loaded + " after=" + after);
    }

    private static WorldAabb standing(double x, double y, double z) {
        return new WorldAabb(WORLD, new WorldPoint(x - 0.3, y, z - 0.3),
                new WorldPoint(x + 0.3, y + 1.8, z + 0.3));
    }

    private static void door(ShipLevel level, BlockState state, boolean open) {
        var door = state.setValue(BlockStateProperties.OPEN, open);
        put(level, BASE, door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
        put(level, BASE.above(), door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
    }

    private static void put(ShipLevel level, BlockPos pos, BlockState state) {
        var chunk = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
        var section = chunk.getSection(level.getSectionIndex(pos.getY()));
        section.setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, state, false);
        if (level.getBlockState(pos) != state) throw new AssertionError("lost state at " + pos);
    }

    private static List<BodySlide.Shape> shapes(ShipLevel level, BlockPos pos) {
        var cell = new BlockCell(pos.getX(), pos.getY(), pos.getZ());
        var boxes = ShipCellShapes.read(level, cell, CollisionContext.empty());
        if (Boolean.getBoolean("voidcraft.cubeFault") && !level.getBlockState(pos).isAir()) {
            boxes = List.of(BlockCollisionBox.FULL_CELL);
        }
        return boxes.stream().map(box -> new BodySlide.Shape(cell, box)).toList();
    }

    private static void checkPath(ShipLevel deck, String name, boolean open, boolean vertical, boolean both) {
        var cells = new ArrayList<>(shapes(deck, BASE));
        if (both) cells.addAll(shapes(deck, BASE.above()));
        var move = vertical ? new WorldVector(0, -4, 0) : new WorldVector(0, 0, 4);
        var body = vertical ? standing(0.5, 2, 0.5) : standing(0.5, 0, -1);
        var answer = BodySlide.resolve(body, move, FRAME, cells);
        boolean clear = answer.contacts().isEmpty() && answer.travelled().equals(move);
        System.out.println("LEVEL_TRIAL " + name + " open=" + open + " clear=" + clear
                + " travelled=" + answer.travelled().length() + " boxes=" + cells.size());
        if (answer.embedded() || clear != open || !open && answer.travelled().length() >= move.length()) {
            throw new AssertionError("Wrong passage through " + name + " open=" + open + " " + answer);
        }
    }

    private static void checkPlate(ShipLevel deck) {
        for (int x = -16; x < 16; x++) {
            for (int z = -16; z < 16; z++) {
                put(deck, BASE.offset(x, -1, z), Blocks.IRON_BLOCK.defaultBlockState());
            }
        }
        // At each pose drop a fresh world-axis box toward the actual top of the tilted plate.
        var plate = new ArrayList<BodySlide.Shape>();
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) plate.addAll(shapes(deck, BASE.offset(x, -1, z)));
        }
        double worst = 0;
        for (int tick = 0; tick <= 1200; tick++) {
            var turn = Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(tick));
            var roll = Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(Math.min(tick, 60)));
            var orientation = Rotation.normalized(turn.y() * roll.z(), turn.y() * roll.w(),
                    turn.w() * roll.z(), turn.w() * roll.w());
            var frame = new ShipFrame(WORLD, ShipBand.PIVOT, new WorldPoint(tick, 72, 0), orientation, 1);
            var up = frame.toWorld(new ModelVector(0, 1, 0));
            var centre = frame.worldAnchor().plus(up.scaled(2));
            var body = standing(centre.x(), centre.y() - 0.9, centre.z());
            double radius = 0.3 * (Math.abs(up.x()) + Math.abs(up.z())) + 0.9 * Math.abs(up.y());
            var drop = BodySlide.resolve(body, up.scaled(-3), frame, plate);
            double error = Math.abs(drop.travelled().dot(up) + 2 - radius);
            if (drop.embedded() || drop.contacts().isEmpty() || error > 1e-8) {
                throw new AssertionError("plate sample " + tick + " error=" + error + " " + drop);
            }
            worst = Math.max(worst, error);
        }
        System.out.println("LEVEL_TRIAL DECK plate=32x32 samples=1201 speed=20 yaw=20 roll=60 worstMetres=" + worst);
    }
}
