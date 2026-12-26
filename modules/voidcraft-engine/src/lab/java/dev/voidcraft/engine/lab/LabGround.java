package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.ground.GroundWater;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.stream.IntStream;

/**
 * Ground that follows a rule instead of a map. Below the height a rule gives for each column it lies in layers, and the
 * last one has no end. It may be ground that cannot break, and water may stand over it.
 */
public final class LabGround implements GroundSource {

    private static final BlockTypeId WATER = LabTables.block("minecraft:water");

    /** The height of the ground in one column: the first empty cell. */
    @FunctionalInterface
    public interface Height {

        int at(int x, int z);
    }

    private final String name;
    private final Height height;
    private final int top;
    /** The row of each block from the top of a column down. Whatever is deeper has the last one. */
    private final int[] rows;
    private final GroundState solid;
    /** How high water stands, or empty. */
    private final OptionalDouble water;

    private LabGround(String name, Height height, int top, int[] rows, GroundState solid, OptionalDouble water) {
        this.name = name;
        this.height = height;
        this.top = top;
        this.rows = rows;
        this.solid = solid;
        this.water = water;
    }

    /** So many blocks of soil, then so many of stone, then soil again and so on. The last one has no end. */
    private static LabGround layers(String name, Height height, int top, MaterialTable table, int... blocks) {
        int soil = table.number(LabTables.block("minecraft:dirt"), Place.GROUND);
        int stone = table.number(LabTables.block("minecraft:stone"), Place.GROUND);
        int[] rows = new int[IntStream.of(blocks).sum() + 1];
        int at = 0;
        for (int layer = 0; layer < blocks.length; layer++) {
            for (int block = 0; block < blocks[layer]; block++) {
                rows[at++] = layer % 2 == 0 ? soil : stone;
            }
        }
        rows[at] = blocks.length % 2 == 0 ? soil : stone;
        return new LabGround(name, height, top, rows, GroundState.BREAKABLE, OptionalDouble.empty());
    }

    /** Flat hard rock with its surface at y = 0. */
    public static LabGround rock(MaterialTable table) {
        return layers("rock", (x, z) -> 0, 0, table, 0);
    }

    /** Flat soil, 64 blocks deep over rock, with its surface at y = 0. */
    public static LabGround soil(MaterialTable table) {
        return layers("soil", (x, z) -> 0, 0, table, 64);
    }

    /** Flat ground in layers: three blocks of soil, two of rock, four of soil, and rock from there on. */
    public static LabGround mixed(MaterialTable table) {
        return layers("layers of soil and rock", (x, z) -> 0, 0, table, 3, 2, 4);
    }

    /** A roof of soil this thick over a cave without a floor. */
    public static LabGround cave(MaterialTable table, int thick) {
        LabGround soil = layers("a cave under soil", (x, z) -> 0, 0, table, thick);
        soil.rows[thick] = 0;
        return soil;
    }

    /** A mountain of rock: flat land at y = 0 that climbs two blocks a block from z = 0 on, up to 200. */
    public static LabGround mountain(MaterialTable table) {
        return layers("mountain", (x, z) -> Math.max(0, Math.min(200, 2 * z)), 200, table, 0);
    }

    /** A straight wall of soil or of rock from z = 0 on, 64 blocks high and deep, with nothing in front of it. */
    public static LabGround wall(MaterialTable table, boolean soil) {
        return layers(soil ? "a wall of soil" : "a wall of rock", (x, z) -> z < 0 ? -1000 : 64, 64, table,
                soil ? 128 : 0);
    }

    /**
     * A ridge of rock three blocks wide with its top at y = 0. On both sides of it the ground is 200 blocks lower.
     *
     * @param alongX whether it runs along x and not along z
     * @param middle where its middle is, on the other of the two
     */
    public static LabGround ridge(MaterialTable table, boolean alongX, int middle) {
        return layers("a ridge of rock", (x, z) -> Math.abs((alongX ? z : x) - middle) <= 1 ? 0 : -200, 0, table, 0);
    }

    /** The same ground, but nothing can break it. */
    public LabGround rigid() {
        return new LabGround(name + " that cannot break", height, top, rows, GroundState.RIGID, water);
    }

    /** The same ground with water over it that stands this high. */
    public LabGround under(double surface) {
        return new LabGround(name + " under water", height, top, rows, solid, OptionalDouble.of(surface));
    }

    /** The highest place there is ground. */
    public int top() {
        return top;
    }

    @Override
    public GroundState state(int x, int y, int z) {
        return material(x, y, z) == 0 ? GroundState.EMPTY : solid;
    }

    @Override
    public int material(int x, int y, int z) {
        int top = height.at(x, z);
        return y >= top ? 0 : rows[Math.min(rows.length - 1, top - 1 - y)];
    }

    @Override
    public Optional<BlockTypeId> fluid(int x, int y, int z) {
        return fluidHeight(x, y, z) > 0.0 ? Optional.of(WATER) : Optional.empty();
    }

    @Override
    public double fluidHeight(int x, int y, int z) {
        return water.isEmpty() || material(x, y, z) != 0 ? 0.0 : Math.min(1.0, Math.max(0.0, water.getAsDouble() - y));
    }

    @Override
    public GroundWater water(int sectionX, int sectionY, int sectionZ) {
        int low = sectionY << 4;
        // Where the ground climbs, the cells have to be asked.
        return water.isEmpty() || low >= water.getAsDouble() ? GroundWater.NONE
                : low >= top && low + 16 <= water.getAsDouble() ? GroundWater.ALL : GroundWater.SOME;
    }

    @Override
    public boolean maybeSolid(int sectionX, int sectionY, int sectionZ) {
        return sectionY << 4 < top;
    }

    @Override
    public String toString() {
        return name;
    }
}
