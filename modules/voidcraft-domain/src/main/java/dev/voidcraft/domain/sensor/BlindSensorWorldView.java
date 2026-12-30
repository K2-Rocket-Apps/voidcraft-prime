package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * A sensor world with a blind region (plan 8.4, ADR-0184 D7): the warp corridor. An observer whose sweep starts in
 * it is offered no candidates, and a ship in it is never offered to anyone, so no sensor of any class reads into
 * or out of the corridor. Frames are not hidden: the corridor blinds sensing, not the ship's own frame. The pair form
 * leaves openings: in the server's corridor, ships in one bubble sense each other (ADR-0187; the master plan's rule).
 */
public final class BlindSensorWorldView implements SensorWorldView {

    private final SensorWorldView delegate;
    private final BiPredicate<WorldPoint, WorldPoint> apart;

    /**
     * @param delegate the world
     * @param blind where nothing is sensed, from or into
     */
    public BlindSensorWorldView(SensorWorldView delegate, Predicate<WorldPoint> blind) {
        this(delegate, apartBy(blind));
    }

    /**
     * A blind region with openings in it: what decides is the pair, where the sensor looks from and where what it
     * might see is (the corridor is blind except between ships in one bubble).
     *
     * @param delegate the world
     * @param apart whether a sensor at the first point cannot sense something at the second
     */
    public BlindSensorWorldView(SensorWorldView delegate, BiPredicate<WorldPoint, WorldPoint> apart) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.apart = Objects.requireNonNull(apart, "apart");
    }

    private static BiPredicate<WorldPoint, WorldPoint> apartBy(Predicate<WorldPoint> blind) {
        Objects.requireNonNull(blind, "blind");
        return (from, to) -> blind.test(from) || blind.test(to);
    }

    @Override
    public Optional<ShipFrame> frameOf(ShipKey ship) {
        return delegate.frameOf(ship);
    }

    @Override
    public List<SensorCandidate> candidatesNear(ShipKey observer, WorldPoint origin, double radiusMetres, int limit) {
        List<SensorCandidate> near = delegate.candidatesNear(observer, origin, radiusMetres, limit);
        List<SensorCandidate> seen = new ArrayList<>(near.size());
        for (SensorCandidate candidate : near) {
            if (!apart.test(origin, candidate.position())) {
                seen.add(candidate);
            }
        }
        return seen.size() == near.size() ? near : List.copyOf(seen);
    }
}
