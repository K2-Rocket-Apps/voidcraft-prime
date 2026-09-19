package dev.voidcraft.domain.pointdefense;

import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;

/**
 * Every point-defense mount of one ship that fired in one tick, for presentation hooks.
 *
 * <p>One event per ship per tick rather than one per mount: a mount fires once per cooldown, but an
 * array's mounts run in step, and a per-mount announcement would spend a packet header on each. The
 * transport that carries this is the reason it is aggregated here, at the source, rather than
 * buffered downstream.
 *
 * <p>Only what was committed is carried: where each mount is, where its target was when it fired,
 * and whether the shot stopped it. It does not carry which component fired, what it fired at, or
 * how hot it is left — none of that is presentation's to know — and it says nothing about a
 * mount that found no target, was starved of power, or was on cooldown, because none of those fired.
 *
 * @param ship the ship whose mounts fired
 * @param shots one entry per mount that fired, in {@code PointDefenseSystem#engage}'s mount order;
 *     never empty, at most {@link #MAX_SHOTS}
 * @param tick the committing tick
 */
public record PointDefenseVolleyEvent(ShipKey ship, List<Shot> shots, TickStamp tick) {

    /**
     * The most shots one event carries. A ship with more mounts than this fires them all; the ones
     * past the cap are simply not drawn, which is a presentation loss and never a simulation one.
     */
    public static final int MAX_SHOTS = PointDefenseTracerStyle.MAX_SHOTS_PER_VOLLEY;

    public PointDefenseVolleyEvent {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(shots, "shots");
        Objects.requireNonNull(tick, "tick");
        shots = List.copyOf(shots);
        if (shots.isEmpty()) {
            throw new IllegalArgumentException("a volley must carry at least one shot");
        }
        if (shots.size() > MAX_SHOTS) {
            throw new IllegalArgumentException(
                    "a volley carries at most " + MAX_SHOTS + " shots, got " + shots.size());
        }
    }

    /**
     * One mount's committed shot.
     *
     * @param originModel the mount's ship-local firing point: the centre of its cell
     * @param targetModel where the engaged round was when the mount fired, in ship-local space so a
     *     client can weld the tracer to the hull the way a beam's is
     * @param outcome whether the shot stopped the round
     */
    public record Shot(ModelPoint originModel, ModelPoint targetModel, InterceptOutcome outcome) {

        public Shot {
            Objects.requireNonNull(originModel, "originModel");
            Objects.requireNonNull(targetModel, "targetModel");
            Objects.requireNonNull(outcome, "outcome");
        }
    }
}
