package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.SpaceMaterial;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/** Whole-blueprint scans the structure tests share. */
final class Cells {

    private Cells() {
    }

    /** How many cells of each material the blueprint places. */
    static Map<SpaceMaterial, Long> census(StructureBlueprint blueprint) {
        Map<SpaceMaterial, Long> counts = new EnumMap<>(SpaceMaterial.class);
        BlockBox box = blueprint.bounds();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    Optional<SpaceMaterial> material = blueprint.materialAt(x, y, z);
                    if (material.isPresent()) {
                        counts.merge(material.get(), 1L, Long::sum);
                    }
                }
            }
        }
        return counts;
    }

    static long total(Map<SpaceMaterial, Long> census) {
        return census.values().stream().mapToLong(Long::longValue).sum();
    }

    /**
     * What a flood fill of the empty cells from the origin found.
     *
     * @param escaped whether it reached the outside of the bounding box
     * @param visited how many empty cells it reached before it stopped
     */
    record Flood(boolean escaped, long visited) {
    }

    /**
     * Fill the empty cells reachable from the origin through faces, over the bounding box grown by one cell,
     * which is air by construction. The origin must be empty.
     */
    static Flood floodFromOrigin(StructureBlueprint blueprint) {
        BlockBox box = blueprint.bounds();
        int minX = box.minX() - 1;
        int minY = box.minY() - 1;
        int minZ = box.minZ() - 1;
        int sizeX = box.maxX() - box.minX() + 3;
        int sizeY = box.maxY() - box.minY() + 3;
        int sizeZ = box.maxZ() - box.minZ() + 3;
        boolean[] seen = new boolean[sizeX * sizeY * sizeZ];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        if (blueprint.materialAt(0, 0, 0).isPresent()) {
            throw new AssertionError("the origin is not empty");
        }
        queue.add(new int[] {0, 0, 0});
        seen[((0 - minX) * sizeY + (0 - minY)) * sizeZ + (0 - minZ)] = true;
        long visited = 1;
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            int[] at = queue.poll();
            for (int[] step : steps) {
                int x = at[0] + step[0];
                int y = at[1] + step[1];
                int z = at[2] + step[2];
                if (x < minX || y < minY || z < minZ || x >= minX + sizeX || y >= minY + sizeY
                        || z >= minZ + sizeZ) {
                    return new Flood(true, visited);
                }
                int index = ((x - minX) * sizeY + (y - minY)) * sizeZ + (z - minZ);
                if (seen[index]) {
                    continue;
                }
                if (x == minX || y == minY || z == minZ || x == minX + sizeX - 1 || y == minY + sizeY - 1
                        || z == minZ + sizeZ - 1) {
                    return new Flood(true, visited);
                }
                if (blueprint.materialAt(x, y, z).isPresent()) {
                    continue;
                }
                seen[index] = true;
                visited++;
                queue.add(new int[] {x, y, z});
            }
        }
        return new Flood(false, visited);
    }

    /** How many empty cells the flood fill from the origin visits, sealed or not (it stops at the outside). */
    static boolean allWithin(StructureBlueprint blueprint, long radius) {
        BlockBox box = blueprint.bounds();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    if (blueprint.materialAt(x, y, z).isPresent()
                            && (long) x * x + (long) y * y + (long) z * z > radius * radius) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
