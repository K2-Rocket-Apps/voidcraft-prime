package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * One ship a sweep may consider this tick, with the facts the sweep needs about it.
 *
 * <p>Position, velocity, size, and emission arrive together because the candidate source has just
 * read all four from authoritative state, and making the sweep ask again per array would turn a
 * bounded query into one lookup per array per candidate.
 *
 * <p>Nothing here is a secret. These are the facts that decide whether a return exists at all —
 * where the hull is, how big it is, how loudly it is running — and the sweep reduces them through
 * {@code TruthReduction} before anything reaches an observer. The target's subsystem state is not
 * here and is read separately, only when a scan has earned the depth to need it.
 *
 * @param ship the candidate
 * @param position its world anchor
 * @param velocity its world velocity, metres per second
 * @param sizeMetres its largest hull dimension, positive
 * @param emission what it is doing that a sensor can hear
 */
public record SensorCandidate(
        ShipKey ship,
        WorldPoint position,
        WorldVector velocity,
        double sizeMetres,
        EmissionProfile emission) {

    public SensorCandidate {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(emission, "emission");
        if (!Double.isFinite(sizeMetres) || sizeMetres <= 0.0) {
            throw new IllegalArgumentException("size must be finite and positive, got " + sizeMetres);
        }
    }

    /**
     * The bounding radius used for occlusion.
     *
     * @return half the largest hull dimension
     */
    public double radiusMetres() {
        return sizeMetres / 2.0;
    }
}
