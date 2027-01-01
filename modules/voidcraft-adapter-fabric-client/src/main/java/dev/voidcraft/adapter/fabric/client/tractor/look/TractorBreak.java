package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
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

    private double troubled = Double.NaN;
    private boolean lost;

    /**
     * @param shot what this frame shows
     * @param lives every beam as this frame has it
     * @param now the film's clock, seconds
     */
    void frame(Shot shot, List<Life> lives, long source, long target, double now) {
        lost = (shot == Shot.SNAP || shot == Shot.ALARM) && TractorCameraKeeper.pair(lives, source, target) == null;
        if (Double.isNaN(troubled) && TROUBLE.contains(shot)) {
            troubled = now;
        }
    }

    /** @return whether the break is the picture and no beam holds her: a group sheds one, and the rest hold on */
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
