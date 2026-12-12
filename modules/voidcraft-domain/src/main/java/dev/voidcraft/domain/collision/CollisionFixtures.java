package dev.voidcraft.domain.collision;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Fixed layouts relative to a supplied world block. No search for convenient existing terrain. */
public final class CollisionFixtures {
    public record Cell(BlockCell cell, String block) { }
    private CollisionFixtures() { }

    public static String material(String name) {
        if (!Set.of("hull_plate", "belt_armor", "capital_hull_plate", "capital_armor", "slag", "canopy_glass",
                "structural_rib").contains(name)) {
            throw new IllegalArgumentException("unknown collision hull material: " + name);
        }
        return "voidcraft:" + name;
    }

    public static List<Cell> terrain(String kind) {
        if (!Set.of("stone", "bedrock", "dirt", "slab", "step", "ramp", "wall", "overhang", "thin", "water").contains(kind)) {
            throw new IllegalArgumentException("unknown collision terrain: " + kind);
        }
        List<Cell> cells = new ArrayList<>();
        for (int x = -16; x <= 16; x++) {
            for (int z = -16; z <= 16; z++) {
                if (kind.equals("thin") || kind.equals("wall")) {
                    if (z < 0 || z >= (kind.equals("thin") ? 1 : 3)) { continue; }
                    for (int y = 0; y <= 16; y++) { add(cells, x, y, z, "stone"); }
                } else if (kind.equals("ramp")) {
                    for (int y = 0; y <= Math.max(0, z); y++) { add(cells, x, y, z, "stone"); }
                } else if (kind.equals("water")) {
                    add(cells, x, -4, z, "stone");
                    for (int y = -3; y <= 0; y++) {
                        add(cells, x, y, z, Math.abs(x) == 16 || Math.abs(z) == 16 ? "stone" : "water");
                    }
                } else {
                    // Issue #650 (B3): soft ground and a partial-shape pad besides stone and bedrock.
                    add(cells, x, 0, z, switch (kind) {
                        case "bedrock" -> "bedrock";
                        case "dirt" -> "dirt";
                        case "slab" -> "smooth_stone_slab";
                        default -> "stone";
                    });
                    if (kind.equals("step") && z >= 0) { add(cells, x, 1, z, "stone"); }
                    if (kind.equals("overhang")) {
                        add(cells, x, 12, z, "stone");
                        if (z == 16) {
                            for (int y = 1; y < 12; y++) { add(cells, x, y, z, "stone"); }
                        }
                    }
                }
            }
        }
        return List.copyOf(cells);
    }

    private static void add(List<Cell> cells, int x, int y, int z, String block) {
        cells.add(new Cell(new BlockCell(x, y, z), "minecraft:" + block));
    }
}
