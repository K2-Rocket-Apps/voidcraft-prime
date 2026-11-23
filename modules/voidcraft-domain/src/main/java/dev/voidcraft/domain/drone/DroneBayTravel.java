package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.space.ModelPoint;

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
