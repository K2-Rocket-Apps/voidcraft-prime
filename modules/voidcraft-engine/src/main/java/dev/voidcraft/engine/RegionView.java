package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.contact.ContactId;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Every body of a region as the last finished step left it. It never changes, so any thread may read it while the next
 * step runs.
 *
 * @param step the number of the last finished step, 0 before the first
 * @param hooked pairs still held together at the end of the step, including hooks a split just handed on
 */
public record RegionView(long step, SortedMap<BodyId, BodyView> bodies, List<ContactId> hooked) {

    public RegionView(long step, SortedMap<BodyId, BodyView> bodies) {
        this(step, bodies, List.of());
    }

    public RegionView {
        bodies = Collections.unmodifiableSortedMap(new TreeMap<>(bodies));
        hooked = List.copyOf(hooked);
    }

    public BodyView body(BodyId id) {
        BodyView body = bodies.get(id);
        if (body == null) {
            throw new IllegalArgumentException("there is no " + id + " in step " + step);
        }
        return body;
    }
}
