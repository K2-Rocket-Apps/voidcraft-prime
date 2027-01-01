package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCameraKeeper.Pair;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * What the movie's words say of a beam in trouble: whether the link is lost, and since when the title makes way. Pure;
 * one film's.
 */
final class TractorBreak {

    /** The shots the movie's title makes way for. */
    private static final Set<Shot> TROUBLE = EnumSet.of(Shot.SURGE, Shot.SNAP, Shot.ALARM, Shot.TRIP);

    private double broke = Double.NEGATIVE_INFINITY;
    private double troubled = Double.NaN;
    private boolean lost;

    /**
     * @param shot what this frame shows
     * @param lives every beam as this frame has it
     * @param now the film's clock, seconds
     */
    void frame(Shot shot, List<Life> lives, long source, long target, double now) {
        // When a beam began and when one ended are on the beams' own clock, which falls behind the film's in a stutter.
        for (Life life : lives) {
            if (life.ended() >= 0.0 && life.source() == source && life.sample().targetId() == target) {
                broke = Math.max(broke, life.endedAt());
            }
        }
        Pair pair = TractorCameraKeeper.pair(lives, source, target);
        lost = (shot == Shot.SNAP || shot == Shot.ALARM) && (pair == null || pair.lead().since() < broke);
        if (Double.isNaN(troubled) && TROUBLE.contains(shot)) {
            troubled = now;
        }
    }

    /**
     * @return whether the break is the picture and no beam has caught her since: none holds her, or one that did
     *     before it broke still does
     */
    boolean lost() {
        return lost;
    }

    /** @return how long ago a beam first strained, tripped or broke since the movie opened, under 0 when none has */
    double trouble(double now) {
        return Double.isNaN(troubled) ? -1.0 : now - troubled;
    }

    /** The movie opens anew. */
    void rewind() {
        troubled = Double.NaN;
    }
}
