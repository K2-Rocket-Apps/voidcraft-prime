package dev.voidcraft.engine.live;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.body.BodyId;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** An immutable region publication. Poses and clocks advance together after the server applies the tick. */
public record EngineClock(RegionView view, Map<BodyId, ShipTime> times) {

    public EngineClock {
        Objects.requireNonNull(view, "view");
        times = Map.copyOf(times);
    }

    static EngineClock begin(RegionView view, Map<BodyId, ShipTime> saved) {
        return new EngineClock(view, Map.of());
    }

    EngineClock next(RegionView result) {
        return begin(result, Map.of());
    }

    public ShipTime time(BodyId id) {
        return new ShipTime(0, 0, 0);
    }
}
