package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.HullOutline;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * Where a Helm seat's outline of a hull comes from (ADR-0095 Amendment 1): the silhouette its own scan earned
 * (ADR-0134), laid about the hull's box.
 */
@FunctionalInterface
public interface HullOutlines {

    /** No outlines: every circle is drawn round a box, as before ADR-0095 Amendment 1. */
    HullOutlines NONE = (observer, target, box, tier, observedTick, now) -> Optional.empty();

    /**
     * The outline a seat holds of a hull.
     *
     * @param observer the seat
     * @param target the hull
     * @param box its hull box where it is, not where the seat believes it is (the outline is about the box, and goes
     *     wherever the box is carried)
     * @param tier the seat's contact's depth
     * @param observedTick the tick of the seat's last return from it: no shell finished after it is the seat's
     * @param now this tick
     * @return the outline, empty when the seat was not shown one
     */
    Optional<HullOutline> outlineOf(ObserverId observer, ShipKey target, HullBox box, ScanTier tier,
            long observedTick, TickStamp now);
}
