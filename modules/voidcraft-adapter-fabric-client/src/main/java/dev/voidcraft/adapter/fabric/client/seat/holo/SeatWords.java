package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import java.util.OptionalInt;
import java.util.function.IntFunction;

/**
 * The seat's Helm status words the rig paints (ADR-0126 D5), read by the Helm console's own indices and its own
 * two-word integer packing, so the seat shows what a Helm console's screen shows.
 */
final class SeatWords {

    static final int THROTTLE = BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE;
    static final int AUTOPILOT_MODE = BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_MODE;

    private SeatWords() {
    }

    /** @return the hull's speed in metres a second, 0 before the Helm page arrives */
    static double speed(IntFunction<OptionalInt> helm) {
        double x = pair(helm, BridgeStationBlockEntity.HELM_IDX_VEL_X).orElse(0) / 100.0;
        double y = pair(helm, BridgeStationBlockEntity.HELM_IDX_VEL_Y).orElse(0) / 100.0;
        double z = pair(helm, BridgeStationBlockEntity.HELM_IDX_VEL_Z).orElse(0) / 100.0;
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** @return her altitude in whole metres, empty before the Helm page arrives */
    static OptionalInt altitudeMetres(IntFunction<OptionalInt> helm) {
        OptionalInt centimetres = pair(helm, BridgeStationBlockEntity.HELM_IDX_ALTITUDE_CM);
        return centimetres.isPresent() ? OptionalInt.of(Math.round(centimetres.getAsInt() / 100.0f))
                : OptionalInt.empty();
    }

    /** @return the autopilot's distance to go in whole metres, empty before the Helm page arrives */
    static OptionalInt autopilotDistanceMetres(IntFunction<OptionalInt> helm) {
        OptionalInt decimetres = pair(helm, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DISTANCE_DM);
        return decimetres.isPresent() ? OptionalInt.of(Math.round(decimetres.getAsInt() / 10.0f))
                : OptionalInt.empty();
    }

    /** A value the Helm writes across two sixteen-bit words, low half first. */
    private static OptionalInt pair(IntFunction<OptionalInt> helm, int first) {
        OptionalInt low = helm.apply(first);
        OptionalInt high = helm.apply(first + 1);
        if (low.isEmpty() || high.isEmpty()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of((low.getAsInt() & 0xFFFF) | (high.getAsInt() & 0xFFFF) << Short.SIZE);
    }
}
