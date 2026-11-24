package dev.voidcraft.model.drone;

import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Bounded, ship-local route evidence delivered only to an attended drone console. */
public record DroneNavigationView(DroneNavigationStatus status, int waitingTicks, int replans,
        long returnTicks, int expandedNodes, Optional<ModelPoint> obstruction, List<ModelPoint> route) {
    public static final int MAX_POINTS = 32;
    public static final DroneNavigationView IDLE = new DroneNavigationView(DroneNavigationStatus.IDLE,
            0, 0, 0, 0, Optional.empty(), List.of());

    public DroneNavigationView {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(obstruction, "obstruction");
        route = List.copyOf(route);
        if (waitingTicks < 0 || replans < 0 || returnTicks < 0 || expandedNodes < 0
                || route.size() > MAX_POINTS) {
            throw new IllegalArgumentException("drone navigation report exceeds bounds");
        }
    }
}
