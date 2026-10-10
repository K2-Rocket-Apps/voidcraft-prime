package dev.voidcraft.domain.content;

import dev.voidcraft.model.content.TrackedVessel;
import java.util.List;

/**
 * What the interest layer asks of vessel tracking (ADR-0109 D11): the vessels that are declared, bound and whose
 * ship resolves right now, and a number that says when that set changed.
 */
public interface VesselView {

    /** A view of nothing tracked. */
    VesselView NONE = new VesselView() {
        @Override
        public List<TrackedVessel> tracked() {
            return List.of();
        }

        @Override
        public long trackingVersion() {
            return 0L;
        }
    };

    /** @return the tracked vessels, sorted by key; a ship that does not resolve is absent */
    List<TrackedVessel> tracked();

    /**
     * @return a number that moves when the <i>set</i> of tracked vessels changes (one appears, goes away, is bound or
     *     unbound), and not when one of them moves
     */
    long trackingVersion();
}
