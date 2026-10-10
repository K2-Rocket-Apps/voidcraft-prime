package dev.voidcraft.application.lifesupport;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One player's share of the ion current's push, applied from inside the life-support hook <b>after</b> the drift check
 * each tick (ADR-0109 D10, ADR-0107 D6).
 *
 * <p>The push is a server velocity: the hook sets the player's delta movement and marks them hurt, which is how
 * vanilla sends a velocity to a client, and the client keeps it, because a weightless player's velocity does not change
 * (ADR-0107 D1). Two things make that safe and are what this class is for.
 *
 * <p><b>The velocity told is the drift line's, never one tick's observed displacement.</b> Movement is the client's and
 * its packets arrive late and bunched, so a displacement read from one tick is zero when a packet stalls and three
 * times the speed when three arrive together, and a velocity built on it would stop or triple the player. The line is
 * the velocity the server entitles the player to; {@link WeightlessDriftCheck#accelerate} advances it by exactly one
 * acceleration a tick, and that is what is sent.
 *
 * <p><b>The check is told, and told once.</b> A velocity the server sends marked hurt comes back to the hook, a tick
 * later, as an impulse the drift check would take as a new line, restarting its window; sent every tick, that would
 * leave no window long enough to judge. So the push remembers the velocity it expects back ({@link #ownEcho}) and the
 * hook does not give the check its own echo. An impulse already pending when the push is applied, a knockback or an
 * explosion that tick, is <b>added to</b> and not overwritten, and comes back as the real impulse it is, with the push
 * inside it.
 *
 * <p>Thread ownership: the server game thread, one instance per player.
 */
public final class WeightlessPush {

    /** How near, per component, a noted velocity must be to the one this push sent to be its echo. */
    private static final double ECHO_TOLERANCE = 1.0e-12;

    private WorldVector expectedEcho;

    /**
     * Whether an impulse the server noted this tick is this push's own velocity coming back. It always spends the
     * expectation, so a stale one never swallows a later real impulse.
     *
     * @param notedImpulse the velocity the server last sent this player marked hurt, if any
     * @return true only when one is noted and it is the velocity the last push expected back
     */
    public boolean ownEcho(Optional<WorldVector> notedImpulse) {
        Objects.requireNonNull(notedImpulse, "notedImpulse");
        WorldVector expected = expectedEcho;
        expectedEcho = null;
        if (expected == null || notedImpulse.isEmpty()) {
            return false;
        }
        WorldVector noted = notedImpulse.get();
        return Math.abs(noted.x() - expected.x()) <= ECHO_TOLERANCE
                && Math.abs(noted.y() - expected.y()) <= ECHO_TOLERANCE
                && Math.abs(noted.z() - expected.z()) <= ECHO_TOLERANCE;
    }

    /**
     * One tick's push for one player, after the drift check has judged them.
     *
     * @param weightless whether the life-support hook's one rule says this player is weightless this tick
     * @param drift the player's drift check, which holds their line
     * @param perTickSquared the acceleration of every field that holds them, in metres per tick per tick; zero
     *     outside every field
     * @param currentVelocity the server's copy of their velocity, which a pending impulse has set
     * @param impulsePending whether another impulse is already waiting to be sent this tick
     * @param tick the tick counter
     * @return the velocity to set and mark hurt, or empty when nothing is pushed: they are not weightless, there is
     *     no field, or they are touching something or their line is not known yet
     */
    public Optional<WorldVector> apply(boolean weightless, WeightlessDriftCheck drift, WorldVector perTickSquared,
            WorldVector currentVelocity, boolean impulsePending, long tick) {
        Objects.requireNonNull(drift, "drift");
        Objects.requireNonNull(perTickSquared, "perTickSquared");
        Objects.requireNonNull(currentVelocity, "currentVelocity");
        if (!weightless || !drift.tracking()
                || (perTickSquared.x() == 0.0 && perTickSquared.y() == 0.0 && perTickSquared.z() == 0.0)) {
            return Optional.empty();
        }
        if (impulsePending) {
            return Optional.of(currentVelocity.plus(perTickSquared));
        }
        Optional<WorldVector> line = drift.accelerate(perTickSquared, tick);
        line.ifPresent(velocity -> expectedEcho = velocity);
        return line;
    }
}
