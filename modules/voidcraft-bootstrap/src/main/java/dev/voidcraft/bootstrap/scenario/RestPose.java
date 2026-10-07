package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import java.util.Locale;
import java.util.Objects;

/**
 * How far a hull stands from level, in the two angles a person reads off a ship: how far her bow is raised (pitch) and
 * how far her port side is (roll).
 *
 * <p>These are the same two angles {@code /voidcraftdev inspect flight} prints on line 9, from the same two ship
 * axes, so a number in a scenario's beat and a number on that line are one number. They are taken from the ship's
 * frame (the engine's pose as the Ship API reports it), never from a block or a render, so they do not depend on which
 * coordinate space a caller works in: the bow is ship-local {@code +z} and port is ship-local {@code +x}, rotated to
 * the world by the frame, and the angle is the height each axis has gained.
 *
 * <p>{@link #LEVEL_TOLERANCE_DEGREES} is Issue #340's stated tolerance (ADR-0109 D9, amended): the largest pitch or
 * roll at which a capital hull is called level on her drydock. A 259 m hull at one degree is 4.5 m higher at one end
 * than the other, which is the most a briefing's coordinates and a person walking her decks should be asked to put
 * up with.
 *
 * @param pitchDegrees how far the bow is raised, in degrees; negative is nose down
 * @param rollDegrees how far the port side is raised, in degrees; negative is port down
 */
public record RestPose(double pitchDegrees, double rollDegrees) {

    /** The largest pitch or roll, in degrees, at which a capital hull counts as level on her drydock. */
    public static final double LEVEL_TOLERANCE_DEGREES = 1.0;

    public RestPose {
        if (!Double.isFinite(pitchDegrees) || !Double.isFinite(rollDegrees)) {
            throw new IllegalArgumentException("a pose is finite, got pitch " + pitchDegrees + ", roll " + rollDegrees);
        }
    }

    /**
     * A ship's pitch and roll from her frame.
     *
     * @param frame the frame the Ship API reports for her
     * @return her pose
     */
    public static RestPose of(ShipFrame frame) {
        Objects.requireNonNull(frame, "frame");
        WorldVector bow = frame.toWorld(new ModelVector(0, 0, 1));
        WorldVector port = frame.toWorld(new ModelVector(1, 0, 0));
        return new RestPose(Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, bow.y())))),
                Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, port.y())))));
    }

    /** @return the larger of the pitch's and the roll's size, in degrees */
    public double tiltDegrees() {
        return Math.max(Math.abs(pitchDegrees), Math.abs(rollDegrees));
    }

    /** @return whether neither angle is over {@link #LEVEL_TOLERANCE_DEGREES} */
    public boolean isLevel() {
        return tiltDegrees() <= LEVEL_TOLERANCE_DEGREES;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "pitch %+.2f, roll %+.2f deg", pitchDegrees, rollDegrees);
    }
}
