package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The production {@link SensorWorldView}, built out of ports rather than out of an engine.
 *
 * <p>Worth stating plainly because it looks like it should be adapter code: there is no Valkyrien
 * Skies type in this class and no platform type either. Everything a sweep needs about the world —
 * which ships are addressable, where they are, how fast they are moving — is already behind
 * {@link ShipDirectory} and {@link ShipStatePort}, so the sweep's view of the world is a domain
 * composition and gets domain tests. That is the whole return on ADR-0002's port boundary, and it
 * is why this issue adds no adapter code at all.
 *
 * <p>The candidate query is bounded twice and ordered once. It reads only
 * {@link ShipDirectory#activeShips()} — bounded by active ships rather than by every ship the
 * server has ever seen — filters by the caller's radius, sorts by distance, and truncates to the
 * caller's limit. The sort is what makes the truncation mean something: a sweep that is only
 * allowed eight candidates should get the eight nearest, not eight arbitrary ones, and
 * {@code activeShips()} is explicitly "ordered by nothing".
 */
public final class ShipDirectorySensorWorldView implements SensorWorldView {

    private final ShipDirectory directory;
    private final ShipStatePort state;
    private final ShipEmissionSource emissions;
    private final HullExtentSource hulls;

    /**
     * @param directory which ships are currently addressable
     * @param state where they are and how fast they are moving
     * @param emissions how loudly each is running
     * @param hulls how large each is
     */
    public ShipDirectorySensorWorldView(
            ShipDirectory directory,
            ShipStatePort state,
            ShipEmissionSource emissions,
            HullExtentSource hulls) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.state = Objects.requireNonNull(state, "state");
        this.emissions = Objects.requireNonNull(emissions, "emissions");
        this.hulls = Objects.requireNonNull(hulls, "hulls");
    }

    @Override
    public Optional<ShipFrame> frameOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        return state.frameOf(handle.orElseThrow()).value();
    }

    @Override
    public List<SensorCandidate> candidatesNear(
            ShipKey observer, WorldPoint origin, double radiusMetres, int limit) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(origin, "origin");
        if (!Double.isFinite(radiusMetres) || radiusMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "search radius must be finite and positive, got " + radiusMetres);
        }
        if (limit < 1) {
            throw new IllegalArgumentException("candidate limit must be positive, got " + limit);
        }
        List<SensorCandidate> candidates = new ArrayList<>();
        for (ShipHandle handle : directory.activeShips()) {
            if (handle.ship().equals(observer)) {
                continue;
            }
            candidateOf(handle, origin, radiusMetres).ifPresent(candidates::add);
        }
        candidates.sort(Comparator.comparingDouble(
                candidate -> origin.distanceTo(candidate.position())));
        return candidates.size() <= limit
                ? List.copyOf(candidates)
                : List.copyOf(candidates.subList(0, limit));
    }

    private Optional<SensorCandidate> candidateOf(
            ShipHandle handle, WorldPoint origin, double radiusMetres) {
        ShipResult<ShipKinematics> kinematics = state.kinematicsOf(handle);
        if (!kinematics.isAvailable()) {
            return Optional.empty();
        }
        ShipKinematics view = kinematics.orElseThrow();
        WorldPoint position = view.frame().worldAnchor();
        if (origin.distanceTo(position) > radiusMetres) {
            return Optional.empty();
        }
        OptionalDouble size = hulls.sizeMetres(handle.ship());
        if (size.isEmpty() || !Double.isFinite(size.getAsDouble()) || size.getAsDouble() <= 0.0) {
            // A hull nothing can measure is not a candidate. Substituting a guess here would put a
            // fabricated size band on the wire under a field an observer had genuinely earned.
            return Optional.empty();
        }
        return Optional.of(new SensorCandidate(
                handle.ship(),
                position,
                view.linearVelocityMetresPerSecond(),
                size.getAsDouble(),
                emissions.profileOf(handle.ship(), view.linearVelocityMetresPerSecond())));
    }
}
