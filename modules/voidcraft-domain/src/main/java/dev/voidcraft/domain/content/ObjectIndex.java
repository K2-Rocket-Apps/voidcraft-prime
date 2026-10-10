package dev.voidcraft.domain.content;

import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;

/**
 * Where the objects near a point are (ADR-0109 D4): the one question activation asks of the content, so
 * that it never scans content that is not near anyone.
 */
public interface ObjectIndex {

    /**
     * @param at a world position
     * @param radiusMetres how far to look
     * @return the objects whose centre is within {@code radiusMetres} plus their own radius of the point, with
     *     the geometry the planner or the author gave them; each at most once
     */
    List<SpaceObject> near(WorldPoint at, long radiusMetres);
}
