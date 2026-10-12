package dev.voidcraft.domain.content;

import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;

/**
 * Where no block is placed (ADR-0109 D7): a cube round each player and a larger one round each hull's anchor.
 *
 * <p>The placer asks about the cells of one job's box, so {@link #within} first reduces the cubes to those that
 * overlap the box, once per job per tick, and the cells of the job are tested against only those. With a hundred
 * players on a server and one job near three of them, a cell costs three comparisons, not a hundred, and a job that
 * none is near costs none ({@link BudgetedPlacer.Occupancy#NONE}).
 */
final class KeepOut {

    private final List<int[]> boxes;

    private KeepOut(List<int[]> boxes) {
        this.boxes = boxes;
    }

    /**
     * @param players where the players are
     * @param hulls where the hulls' anchors are
     * @return the cubes round them
     */
    static KeepOut of(List<WorldPoint> players, List<WorldPoint> hulls) {
        List<int[]> boxes = new ArrayList<>(players.size() + hulls.size());
        for (WorldPoint player : players) {
            boxes.add(box(player, ActivationPolicy.PLAYER_KEEP_OUT_METRES));
        }
        for (WorldPoint hull : hulls) {
            boxes.add(box(hull, ActivationPolicy.HULL_KEEP_OUT_METRES));
        }
        return new KeepOut(List.copyOf(boxes));
    }

    private static int[] box(WorldPoint centre, int half) {
        int x = (int) Math.floor(centre.x());
        int y = (int) Math.floor(centre.y());
        int z = (int) Math.floor(centre.z());
        return new int[] {x - half, y - half, z - half, x + half, y + half, z + half};
    }

    /**
     * @param minX the lowest {@code x} of a job's box
     * @param minY the lowest {@code y}
     * @param minZ the lowest {@code z}
     * @param maxX the highest {@code x}
     * @param maxY the highest {@code y}
     * @param maxZ the highest {@code z}
     * @return who is in the way inside the box, or {@link BudgetedPlacer.Occupancy#NONE} when nobody is near it
     */
    BudgetedPlacer.Occupancy within(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        List<int[]> near = new ArrayList<>();
        for (int[] box : boxes) {
            if (minX <= box[3] && maxX >= box[0] && minY <= box[4] && maxY >= box[1] && minZ <= box[5]
                    && maxZ >= box[2]) {
                near.add(box);
            }
        }
        if (near.isEmpty()) {
            return BudgetedPlacer.Occupancy.NONE;
        }
        List<int[]> overlapping = List.copyOf(near);
        return new BudgetedPlacer.Occupancy() {
            @Override
            public boolean occupied(int x, int y, int z) {
                for (int[] box : overlapping) {
                    if (x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4] && z >= box[2] && z <= box[5]) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public boolean anyWithin(int bMinX, int bMinY, int bMinZ, int bMaxX, int bMaxY, int bMaxZ) {
                for (int[] box : overlapping) {
                    if (bMinX <= box[3] && bMaxX >= box[0] && bMinY <= box[4] && bMaxY >= box[1]
                            && bMinZ <= box[5] && bMaxZ >= box[2]) {
                        return true;
                    }
                }
                return false;
            }
        };
    }
}
