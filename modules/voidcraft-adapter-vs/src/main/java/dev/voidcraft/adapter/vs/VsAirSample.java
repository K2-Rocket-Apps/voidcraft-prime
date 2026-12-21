package dev.voidcraft.adapter.vs;

import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.DragController;

/** Last game-thread observation for diagnostics. The engine does not timestamp these forces. */
record VsAirSample(long readAtNanos, Force drag, Force lift) {
    static VsAirSample capture(DragController controller, long readAtNanos) {
        if (controller == null) {
            return new VsAirSample(readAtNanos, Force.MISSING, Force.MISSING);
        }
        return new VsAirSample(readAtNanos, Force.copy(controller.getDragForce()),
                Force.copy(controller.getLiftForce()));
    }

    record Force(double x, double y, double z, boolean available) {
        private static final Force MISSING = new Force(0, 0, 0, false);

        private static Force copy(Vector3dc vector) {
            if (vector == null) {
                return MISSING;
            }
            double x = vector.x();
            double y = vector.y();
            double z = vector.z();
            return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                    ? new Force(x, y, z, true) : MISSING;
        }

        double component(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IllegalArgumentException("Unknown force axis " + axis);
            };
        }
    }
}
