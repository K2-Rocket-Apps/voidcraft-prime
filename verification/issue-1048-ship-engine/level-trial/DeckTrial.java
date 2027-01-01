package dev.voidcraft.trial;

import dev.voidcraft.adapter.fabric.aboard.ShipCellShapes;
import dev.voidcraft.engine.live.BodySlide;
import dev.voidcraft.engine.live.DeckStep;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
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
            follow(deck, 0);
            follow(deck, 0.125);
            duct(deck);
            edge(deck);
            furnished(deck);
            var hull = ScriptedPlate.endeavour();
            hull.forEach((position, state) -> put(twin, position, state));
            hull.replaceAll((position, state) -> twin.getBlockState(position));
            ScriptedPlate.report(hull);
            System.out.println("LEVEL_TRIAL ENDEAVOUR cells=" + hull.size());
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
        if (name.equals("ladder") && Math.abs(answer.travelled().z() - 1.5125) > 1e-10) {
            throw new AssertionError("expected thin north ladder " + answer);
        }
        boolean clear = answer.contacts().isEmpty() && answer.travelled().equals(move);
        System.out.println("LEVEL_TRIAL " + name + " open=" + open + " clear=" + clear
                + " travelled=" + answer.travelled().length() + " boxes=" + cells.size());
        if (answer.embedded() || clear != open || !open && answer.travelled().length() >= move.length()) {
            throw new AssertionError("Wrong passage through " + name + " open=" + open + " " + answer);
        }
    }

    private static List<BodySlide.Shape> nearby(ShipLevel level, BlockRegion area) {
        if (area.cellCount() > 256) throw new AssertionError("unexpected probe volume " + area);
        var boxes = new ArrayList<BodySlide.Shape>();
        // Include neighbours whose shapes can extend into the swept cells. Never load a column.
        for (int x = area.min().x() - 1; x <= area.max().x() + 1; x++) {
            for (int z = area.min().z() - 1; z <= area.max().z() + 1; z++) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                for (int y = area.min().y() - 1; y <= area.max().y() + 1; y++) {
                    if (ShipBand.contains(x, y, z)) boxes.addAll(shapes(level, new BlockPos(x, y, z)));
                }
            }
        }
        return boxes;
    }

    private static ShipFrame platePose(int tick) {
        return ScriptedPlate.frame(tick);
    }

    private static void furnished(ShipLevel deck) {
        var cells = ScriptedPlate.build();
        cells.forEach((position, state) -> put(deck, position, state));
        cells.replaceAll((position, state) -> deck.getBlockState(position));
        ScriptedPlate.report(cells);
        for (int tick : new int[] {0, 30, 60}) {
            var local = ShipBand.PIVOT.plus(new ModelVector(16, 0, 16));
            var drawn = ScriptedPlate.pose(tick).toWorld(local);
            var actual = platePose(tick).toWorld(local);
            if (drawn.minus(actual).length() > 1e-8) throw new AssertionError("plate corner " + tick);
            System.out.println("LEVEL_TRIAL " + ScriptedPlate.marker(tick));
        }
        follow(deck, 0);
        follow(deck, 0.125);
        movingDuct(deck);
        System.out.println("LEVEL_TRIAL FURNISHED complete");
    }

    private static void follow(ShipLevel deck, double stride) {
        var half = new WorldVector(0.3, 0.9, 0.3);
        var feet = ShipBand.PIVOT;
        double distance = 0;
        double worst = 0;
        for (int tick = 1; tick <= 1200; tick++) {
            double dx = (tick - 1) / 80 % 2 == 0 ? stride : -stride;
            distance += dx;
            var result = DeckStep.move(platePose(tick), feet, half, new ModelVector(dx, -0.08, 0),
                    area -> nearby(deck, area));
            feet = result.feet();
            var expected = ShipBand.PIVOT.plus(new ModelVector(distance, 0, 0));
            double error = feet.minus(expected).length();
            if (!result.onDeck() || result.slide().embedded() || error > 0.01) {
                throw new AssertionError("deck tick " + tick + " stride=" + stride + " error=" + error + " " + result);
            }
            worst = Math.max(worst, error);
        }
        System.out.println("LEVEL_TRIAL CONTINUOUS ticks=1200 stride=" + stride + " worstMetres=" + worst);
    }

    private static void edge(ShipLevel deck) {
        var half = new WorldVector(0.3, 0.9, 0.3);
        // Only the last centimetre of the box is still over the last column of the plate.
        var feet = ShipBand.PIVOT.plus(new ModelVector(16.29, 0, 0.5));
        var still = DeckStep.move(platePose(0), feet, half, new ModelVector(0, 0, 0), area -> nearby(deck, area));
        if (!still.onDeck() || !still.feet().equals(feet)) throw new AssertionError("idle at edge " + still);
        var off = DeckStep.move(platePose(0), feet, half, new ModelVector(0.125, -0.08, 0),
                area -> nearby(deck, area));
        if (off.onDeck() || off.slide().embedded() || off.slide().contacts().isEmpty()) {
            throw new AssertionError("walk past edge " + off);
        }
        var fall = DeckStep.move(platePose(0), off.feet(), half, new ModelVector(0, -0.08, 0),
                area -> nearby(deck, area));
        if (fall.onDeck() || Math.abs(fall.feet().y() - feet.y() + 0.08) > 1e-8) {
            throw new AssertionError("fall past edge " + fall);
        }
        System.out.println("LEVEL_TRIAL EDGE idle=held off=released fall=0.08");
    }

    private static void movingDuct(ShipLevel deck) {
        var feet = ShipBand.PIVOT.plus(new ModelVector(-9.5, 0, 7.5));
        var crawl = new ModelVector(0.3, 0.3, 0.3);
        var down = new ModelVector(0, -0.08, 0);
        var upright = new ModelVector(0.3, 0.9, 0.3);
        for (int tick = 0; tick <= 1200; tick++) {
            var frame = platePose(tick);
            var result = DeckStep.moveHeld(frame, feet, crawl, down, area -> nearby(deck, area));
            if (result.slide().embedded() || !result.onDeck() || !feet.equals(result.feet())) {
                throw new AssertionError("turning duct tick " + tick + " " + result);
            }
            if (!DeckStep.moveHeld(frame, feet, upright, down, area -> nearby(deck, area)).slide().embedded()) {
                throw new AssertionError("stood up in duct at tick " + tick);
            }
        }
        var slide = DeckStep.moveHeld(platePose(40), feet, crawl, new ModelVector(0.125, -0.08, 1),
                area -> nearby(deck, area));
        if (slide.slide().embedded() || !slide.onDeck()
                || slide.feet().minus(feet).minus(new ModelVector(0.125, 0, 0.2)).length() > 1e-8) {
            throw new AssertionError("side of duct " + slide);
        }
        System.out.println("LEVEL_TRIAL TURNING DUCT samples=1201 held=1201 standing=blocked side=0.2");
    }

    private static void duct(ShipLevel deck) {
        for (int x = -11; x <= -7; x++) put(deck, BASE.offset(x, 1, 7), Blocks.IRON_BLOCK.defaultBlockState());
        var start = ShipBand.PIVOT.plus(new ModelVector(-10.5, 0, 7.5));
        var stride = new ModelVector(0.125, -0.08, 0);
        var tall = DeckStep.move(platePose(0), start, new WorldVector(0.3, 0.9, 0.3), stride,
                area -> nearby(deck, area));
        if (!tall.slide().embedded()) throw new AssertionError("standing in a one-block duct");
        var feet = start;
        for (int i = 0; i < 32; i++) {
            var result = DeckStep.move(platePose(0), feet, new WorldVector(0.3, 0.3, 0.3), stride,
                    area -> nearby(deck, area));
            if (!result.onDeck() || result.slide().embedded()) throw new AssertionError("duct step " + i);
            feet = result.feet();
        }
        if (feet.minus(start).minus(new ModelVector(4, 0, 0)).length() > 1e-8) {
            throw new AssertionError("blocked crawl " + feet);
        }
        System.out.println("LEVEL_TRIAL DUCT standing=blocked crawl=4");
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
            var frame = platePose(tick);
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
