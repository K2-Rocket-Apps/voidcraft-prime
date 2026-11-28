package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;

/** A reversible mechanical stroke. A tick advances only after power, clearance and both hatch banks agree. */
public final class DroneBayTravel {
    private DroneBayTravel() {
    }

    public record Pose(int outer, int inner, int lift, int released, ModelPoint drone) {
    }

    /** The empty, sealed bay is the far end of the same stroke used for arrival. */
    public static int end(DroneBaySite bay) {
        return bay.design() == DroneBayDesign.BASTION ? 208 : 104;
    }

    /** Includes a folded Capital drone whose centre is just beyond the lip. */
    public static boolean inShaft(DroneBaySite bay, ModelPoint position) {
        var dock = bay.dockPosition();
        return Math.abs(position.x() - dock.x()) <= 2.5 && Math.abs(position.z() - dock.z()) <= 2.5
                && position.y() >= dock.y() - 1 && position.y() <= bay.mouth().y() + 1;
    }

    public static Pose at(DroneBaySite bay, int tick) {
        boolean shaft = bay.design() == DroneBayDesign.BASTION;
        boolean rail = bay.design() == DroneBayDesign.STRAKE_PORT || bay.design() == DroneBayDesign.STRAKE_STARBOARD;
        int outer = shaft ? ramp(tick, 114, 136) - ramp(tick, 186, 208)
                : ramp(tick, 0, 20) - ramp(tick, 84, 104);
        int inner = shaft ? ramp(tick, 0, 18) - ramp(tick, 96, 114) : 0;
        int lift = shaft ? ramp(tick, 18, 96) : ramp(tick, 20, 44);
        int released = shaft ? ramp(tick, 136, 150) : ramp(tick, 44, 54);
        double flight = (shaft ? ramp(tick, 150, 186) : ramp(tick, 54, 84)) / 100.0;
        double height = shaft ? 106 / 16.0 * lift / 100.0 : rail ? sin(12 + .48 * lift) - sin(12)
                : 2.5 * (sin(4.3 + .193 * lift) - sin(4.3));
        double railOffset = rail ? sin(78) - sin(78 - .48 * lift) : 0;
        if (bay.design() == DroneBayDesign.STRAKE_STARBOARD) {
            railOffset = -railOffset;
        }
        ModelPoint dock = bay.dockPosition();
        ModelPoint mouth = bay.mouthPosition();
        ModelPoint drone = new ModelPoint(mix(dock.x(), mouth.x(), flight),
                mix(dock.y() + height, mouth.y(), flight), mix(dock.z() + railOffset, mouth.z(), flight));
        return new Pose(outer, inner, lift, released, drone);
    }

    /** Swept plan of the raised roof leaves, one block above the roof. Strake stores both leaves outboard. */
    public static BlockRegion roofPockets(DroneBayDesign design, BlockCell dock, int y) {
        int hi = design == DroneBayDesign.BASTION ? 2 : 1;
        int left = -1;
        int right = hi;
        int aft = -1;
        int fore = hi;
        switch (design) {
            case STRAKE_PORT -> right += 2;
            case STRAKE_STARBOARD -> left -= 2;
            case BASTION -> {
                left -= 2;
                right += 2;
            }
            default -> {
                aft -= 2;
                fore += 2;
            }
        }
        return BlockRegion.between(new BlockCell(dock.x() + left, y, dock.z() + aft),
                new BlockCell(dock.x() + right, y, dock.z() + fore));
    }

    /** The complete physical shaft and roof-leaf clearance, shared by mechanisms and fleet traffic. */
    public static List<BlockRegion> clearanceRegions(DroneBaySite bay) {
        if (bay.design() == DroneBayDesign.LEGACY) {
            return List.of();
        }
        boolean shaft = bay.design() == DroneBayDesign.BASTION;
        int width = shaft ? 4 : 3;
        int upper = bay.mouth().y() - 2;
        BlockCell dock = bay.dock();
        BlockRegion corridor = BlockRegion.between(dock.offset(-1, 0, -1),
                new BlockCell(dock.x() + width - 2, upper + (shaft ? 12 : 10), dock.z() + width - 2));
        return List.of(corridor, roofPockets(bay.design(), dock, upper + 1));
    }

    private static double sin(double degrees) {
        return Math.sin(Math.toRadians(degrees));
    }

    private static double mix(double start, double end, double f) {
        return start + (end - start) * f;
    }

    private static int ramp(int tick, int from, int to) {
        double f = Math.max(0, Math.min(1, (tick - from) / (double) (to - from)));
        return (int) Math.round(100 * f * f * (3 - 2 * f));
    }
}
