package dev.voidcraft.trial;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Identical addresses, states and world transforms in the two independently packaged trials. */
public final class ScriptedPlate {
    public static final RegionId REGION = RegionId.local(new DimensionKey("minecraft", "overworld"));
    public static final BlockPos BASE = new BlockPos(ShipBand.ORIGIN_XZ, ShipBand.MIN_Y + 256, ShipBand.ORIGIN_XZ);
    private static final BlockPos LOW = BASE.offset(-2048, -256, -2048);

    private ScriptedPlate() {
    }

    public static HullPose pose(int tick) {
        var turn = Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(tick));
        var roll = Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(Math.min(tick, 60)));
        var q = Rotation.normalized(turn.y() * roll.z(), turn.y() * roll.w(),
                turn.w() * roll.z(), turn.w() * roll.w());
        double rate = Math.toRadians(20);
        double rolling = tick < 60 ? rate : 0;
        double yaw = Math.toRadians(tick);
        return new HullPose(REGION, tick - 30, 150, 0, q.x(), q.y(), q.z(), q.w(),
                20, 0, 0, rolling * Math.sin(yaw), rate, rolling * Math.cos(yaw));
    }

    public static ShipFrame frame(int tick) {
        var pose = pose(tick);
        return new ShipFrame(REGION.world(), ShipBand.PIVOT, pose.pivot(), pose.rotation(), 1);
    }

    public static int section(BlockPos cell) {
        int x = (cell.getX() - LOW.getX()) >> 4;
        int z = (cell.getZ() - LOW.getZ()) >> 4;
        int y = (cell.getY() - LOW.getY()) >> 4;
        int key = (y << 16) | (z << 8) | x;
        if (!box(key).contains(cell.getX(), cell.getY(), cell.getZ())) throw new AssertionError(cell);
        return key;
    }

    public static CellBox box(int key) {
        int x = LOW.getX() + 16 * (key & 255);
        int y = LOW.getY() + 16 * (key >>> 16);
        int z = LOW.getZ() + 16 * ((key >>> 8) & 255);
        return new CellBox(x, y, z, x + 15, y + 15, z + 15);
    }

    /** Same stock design as the level trial, using registered default states for the lab's block IDs. */
    public static Map<BlockPos, BlockState> endeavour() {
        var resource = ScriptedPlate.class.getResourceAsStream("/endeavour.txt");
        if (resource == null) throw new IllegalStateException("missing lab design");
        Map<BlockPos, BlockState> cells = new LinkedHashMap<>();
        try (var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                String[] entry = line.split(" ");
                var cell = BASE.offset(Integer.parseInt(entry[0]), Integer.parseInt(entry[1]), Integer.parseInt(entry[2]));
                var key = new ResourceLocation(entry[3]);
                var block = BuiltInRegistries.BLOCK.getOptional(key).orElseThrow(() -> new AssertionError(key));
                if (block == Blocks.AIR || cells.put(cell, block.defaultBlockState()) != null) {
                    throw new AssertionError("invalid hull cell " + cell);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("reading the lab ship", e);
        }
        if (cells.size() != 2388) throw new AssertionError("incomplete Endeavour " + cells.size());
        return cells;
    }

    public static Map<BlockPos, BlockState> build() {
        Map<BlockPos, BlockState> cells = new LinkedHashMap<>();
        var iron = Blocks.IRON_BLOCK.defaultBlockState();
        var rail = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
        for (int z = -16; z < 16; z++) {
            for (int x = -16; x < 16; x++) {
                cells.put(BASE.offset(x, -1, z), x == -1 || x == 0 ? Blocks.YELLOW_CONCRETE.defaultBlockState() : iron);
                if (z == 15 || x == -16 || x == 15) {
                    for (int y = 0; y < 3; y++) {
                        cells.put(BASE.offset(x, y, z), rail);
                    }
                }
            }
        }
        for (int x = -11; x <= -7; x++) {
            cells.put(BASE.offset(x, 1, 7), iron);
            cells.put(BASE.offset(x, 0, 6), rail);
            cells.put(BASE.offset(x, 0, 8), rail);
        }
        for (int y = 0; y < 3; y++) {
            cells.put(BASE.offset(-7, y, 14), Blocks.LADDER.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        }
        var generator = BuiltInRegistries.BLOCK.get(new ResourceLocation("voidcraft", "gravity_generator_capital"));
        if (generator == Blocks.AIR) throw new AssertionError("missing gravity generator");
        cells.put(BASE.offset(-7, 0, 2), generator.defaultBlockState());
        cells.put(BASE.offset(-4, 0, 2), Blocks.CHEST.defaultBlockState());
        cells.put(BASE.offset(0, 0, -3), Blocks.STONE_SLAB.defaultBlockState());
        return cells;
    }

    public static void report(Map<BlockPos, BlockState> cells) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            cells.forEach((pos, state) -> {
                String value = pos.asLong() + " " + section(pos) + " " + state + "\n";
                hash.update(value.getBytes(StandardCharsets.UTF_8));
            });
            System.out.println("PLATE cells=" + cells.size() + " sha256=" + HexFormat.of().formatHex(hash.digest()));
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    public static String marker(int tick) {
        return "step=" + tick + " corner=" + pose(tick).toWorld(ShipBand.PIVOT.plus(new ModelVector(16, 0, 16)));
    }
}
