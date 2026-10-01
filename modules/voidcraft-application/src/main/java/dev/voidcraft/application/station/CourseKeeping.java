package dev.voidcraft.application.station;

import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.time.TickStamp;

/**
 * What a Helm console asks when its pilot stands up: keep the course they set flying (ADR-0091).
 */
@FunctionalInterface
public interface CourseKeeping {

    /** Nothing keeps a course: the ship holds station when her pilot leaves, as before. */
    CourseKeeping NONE = (pilot, tick) -> false;

    /**
     * Takes a pilot's Helm lease over, with the autopilot course it flies, before their seat closes.
     *
     * @param pilot the seat standing up
     * @param tick the tick
     * @return true when the course is now kept; false when there was none to keep, or it could not be
     */
    boolean keep(SessionKey pilot, TickStamp tick);
}
