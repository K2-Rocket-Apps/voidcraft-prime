package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Server-thread movement budget for interaction authorization, independent of ship speed and poseAgrees' lag.
 * Anchors come only from server membership acquisition or a server placement, never from a client's report.
 */
final class CrewInteractionPoses {

    /** Above normal sprint/jump movement, without allowing the gravity membership's 16-metre slack. */
    static final double METRES_PER_TICK = 0.8;
    static final double BURST_METRES = 2.0;

    private record Pose(ShipHandle ship, ModelPoint feet, long tick, double budget, boolean reported) {
    }

    private final Map<UUID, Pose> poses = new HashMap<>();

    void seed(UUID player, ShipHandle ship, ModelPoint feet, long tick) {
        poses.put(player, new Pose(ship, feet, tick, BURST_METRES, false));
    }

    boolean accept(UUID player, ShipHandle ship, ModelPoint feet, long tick) {
        Pose before = poses.get(player);
        if (before == null || !before.ship().equals(ship) || tick < before.tick()) {
            return false;
        }
        double available = Math.min(BURST_METRES,
                before.budget() + (tick - before.tick()) * METRES_PER_TICK);
        double travelled = feet.minus(before.feet()).length();
        if (travelled > available) {
            // A refused client point never becomes the next baseline or renews a formerly valid pose.
            poses.put(player, new Pose(ship, before.feet(), before.tick(), before.budget(), false));
            return false;
        }
        poses.put(player, new Pose(ship, feet, tick, available - travelled, true));
        return true;
    }

    Optional<ModelPoint> fresh(UUID player, ShipHandle ship, long tick, int maxAge) {
        Pose pose = poses.get(player);
        return pose != null && pose.reported() && pose.ship().equals(ship)
                && tick >= pose.tick() && tick - pose.tick() <= maxAge ? Optional.of(pose.feet()) : Optional.empty();
    }

    Optional<ModelPoint> anchor(UUID player, ShipHandle ship) {
        Pose pose = poses.get(player);
        return pose != null && pose.ship().equals(ship) ? Optional.of(pose.feet()) : Optional.empty();
    }

    void forget(UUID player) {
        poses.remove(player);
    }

    void forgetShip(dev.voidcraft.model.ship.ShipKey ship) {
        poses.values().removeIf(pose -> pose.ship().ship().equals(ship));
    }

    void retain(Set<UUID> online) {
        poses.keySet().retainAll(online);
    }
}
