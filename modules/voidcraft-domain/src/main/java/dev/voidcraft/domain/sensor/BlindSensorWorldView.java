package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * A sensor world with a blind region (plan 8.4, ADR-0184 D7): the warp corridor. An observer whose sweep starts in
 * it is offered no candidates, and a ship in it is never offered to anyone, so no sensor of any class reads into
 * or out of the corridor. Frames are not hidden: the corridor blinds sensing, not the ship's own frame.
 */
public final class BlindSensorWorldView implements SensorWorldView {

    private final SensorWorldView delegate;
    private final Predicate<WorldPoint> blind;

    /**
     * @param delegate the world
     * @param blind where nothing is sensed
     */
    public BlindSensorWorldView(SensorWorldView delegate, Predicate<WorldPoint> blind) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.blind = Objects.requireNonNull(blind, "blind");
    }

    @Override
    public Optional<ShipFrame> frameOf(ShipKey ship) {
        return delegate.frameOf(ship);
    }

    @Override
    public List<SensorCandidate> candidatesNear(ShipKey observer, WorldPoint origin, double radiusMetres, int limit) {
        if (blind.test(origin)) {
            return List.of();
        }
        List<SensorCandidate> near = delegate.candidatesNear(observer, origin, radiusMetres, limit);
        List<SensorCandidate> seen = new ArrayList<>(near.size());
        for (SensorCandidate candidate : near) {
            if (!blind.test(candidate.position())) {
                seen.add(candidate);
            }
        }
        return seen.size() == near.size() ? near : List.copyOf(seen);
    }
}
