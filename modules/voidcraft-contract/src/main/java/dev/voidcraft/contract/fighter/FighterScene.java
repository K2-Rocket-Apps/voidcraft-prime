package dev.voidcraft.contract.fighter;

import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;

/**
 * One server tick of the fighter arena, as its pilot is told it.
 *
 * @param tick the server tick
 * @param middle the arena's middle, which the ring course is laid round
 * @param at where her hull was measured this tick
 * @param velocity how she moves
 * @param attitude how she points
 * @param style the style she flies in
 * @param activity what is being played
 * @param energy boost left, 0 to 100
 * @param locked boost ran dry and is still coming back
 * @param heat the guns' heat, 0 to 100
 * @param jammed the guns overheated
 * @param shield 0 to 100
 * @param hull 0 to 100
 * @param safe she cannot be hit just now
 * @param outside she has left the arena and is being turned back
 * @param score the numbers on the board
 * @param drones every drone in the sky
 * @param events what happened this tick
 */
public record FighterScene(long tick, WorldPoint middle, WorldPoint at, WorldVector velocity,
        Rotation attitude, FighterStyle style, FighterActivity activity, double energy, boolean locked, double heat,
        boolean jammed, double shield, double hull, boolean safe, boolean outside, Score score, List<Drone> drones,
        List<FighterEvent> events) {

    /** The most drones one scene carries. */
    public static final int MAX_DRONES = 16;
    /** The most events one scene carries. */
    public static final int MAX_EVENTS = 64;

    /**
     * @param kills drones destroyed
     * @param deaths times she was shot down
     * @param fired shots she fired
     * @param hits ... that hit
     * @param wave the wave being fought
     * @param nextRing the ring to fly through next
     * @param lapTicks ticks into this lap; -1 when none runs
     * @param bestLap ticks of the best one; 0 when there is none
     */
    public record Score(int kills, int deaths, int fired, int hits, int wave, int nextRing, int lapTicks,
            int bestLap) {
    }

    /**
     * @param id its number, never used twice
     * @param kind how good it is; RINGS for a harmless target
     * @param at where
     * @param velocity how it moves
     * @param attitude how it points
     * @param health 0 to 1
     * @param boosting its engine is at full burn
     */
    public record Drone(int id, FighterActivity kind, WorldPoint at, WorldVector velocity, Rotation attitude,
            double health, boolean boosting) {
    }

    public FighterScene {
        Objects.requireNonNull(middle, "middle");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(attitude, "attitude");
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(activity, "activity");
        Objects.requireNonNull(score, "score");
        drones = List.copyOf(drones.size() > MAX_DRONES ? drones.subList(0, MAX_DRONES) : drones);
        events = List.copyOf(events.size() > MAX_EVENTS ? events.subList(0, MAX_EVENTS) : events);
    }
}
