package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyView;
import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Every body of a region as the last finished step left it. It never changes, so any thread may read it while the next
 * step runs.
 *
 * @param step the number of the last finished step, 0 before the first
 */
public record RegionView(long step, SortedMap<BodyId, BodyView> bodies) {

    public RegionView {
        bodies = Collections.unmodifiableSortedMap(new TreeMap<>(bodies));
    }

    public BodyView body(BodyId id) {
        BodyView body = bodies.get(id);
        if (body == null) {
            throw new IllegalArgumentException("there is no " + id + " in step " + step);
        }
        return body;
    }
}
