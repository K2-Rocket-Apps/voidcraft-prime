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
        if (!view.bodies().keySet().equals(times.keySet())) {
            throw new IllegalArgumentException("each body must have one clock");
        }
        for (var entry : times.entrySet()) {
            if (view.body(entry.getKey()).finishedSteps() != entry.getValue().finished()) {
                throw new IllegalArgumentException("clock and body disagree for " + entry.getKey());
            }
        }
    }

    static EngineClock begin(RegionView view, Map<BodyId, ShipTime> saved) {
        Map<BodyId, ShipTime> initial = new TreeMap<>(saved);
        view.bodies().forEach((id, body) -> initial.putIfAbsent(id, new ShipTime(0, 0, body.finishedSteps())));
        return new EngineClock(view, initial);
    }

    EngineClock next(RegionView result) {
        Map<BodyId, ShipTime> advanced = new TreeMap<>();
        // Body IDs are never reused in a region. Only a newly added body can lack a previous clock.
        result.bodies().forEach((id, body) -> {
            ShipTime previous = times.get(id);
            advanced.put(id, (previous == null ? new ShipTime(0, 0, 0) : previous).next(body));
        });
        return new EngineClock(result, advanced);
    }

    public ShipTime time(BodyId id) {
        ShipTime time = times.get(id);
        if (time == null) {
            throw new IllegalArgumentException("no clock for " + id);
        }
        return time;
    }
}
