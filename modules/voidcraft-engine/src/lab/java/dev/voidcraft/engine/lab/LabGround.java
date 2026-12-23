package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;

/**
 * Ground that follows a rule instead of a map. Below the height a rule gives for each column it is soil down to some
 * depth and stone under that, without end.
 */
public final class LabGround implements GroundSource {

    /** The height of the ground in one column: the first empty cell. */
    @FunctionalInterface
    public interface Height {

        int at(int x, int z);
    }

    private final String name;
    private final Height height;
    private final int top;
    private final int soilDepth;
    private final int soil;
    private final int stone;

    private LabGround(String name, Height height, int top, int soilDepth, MaterialTable table) {
        this.name = name;
        this.height = height;
        this.top = top;
        this.soilDepth = soilDepth;
        this.soil = table.number(LabTables.block("minecraft:dirt"), Place.GROUND);
        this.stone = table.number(LabTables.block("minecraft:stone"), Place.GROUND);
    }

    /** Flat hard rock with its surface at y = 0. */
    public static LabGround rock(MaterialTable table) {
        return new LabGround("rock", (x, z) -> 0, 0, 0, table);
    }

    /** Flat soil, 64 blocks deep over rock, with its surface at y = 0. */
    public static LabGround soil(MaterialTable table) {
        return new LabGround("soil", (x, z) -> 0, 0, 64, table);
    }

    /** A mountain of rock: flat land at y = 0 that climbs two blocks a block from z = 0 on, up to 200. */
    public static LabGround mountain(MaterialTable table) {
        return new LabGround("mountain", (x, z) -> Math.max(0, Math.min(200, 2 * z)), 200, 0,
                table);
    }

    /** The highest place there is ground. */
    public int top() {
        return top;
    }

    @Override
    public GroundState state(int x, int y, int z) {
        return y < height.at(x, z) ? GroundState.BREAKABLE : GroundState.EMPTY;
    }

    @Override
    public int material(int x, int y, int z) {
        int top = height.at(x, z);
        return y >= top ? 0 : y >= top - soilDepth ? soil : stone;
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
