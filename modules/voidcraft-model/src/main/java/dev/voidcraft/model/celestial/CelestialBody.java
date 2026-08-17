package dev.voidcraft.model.celestial;

import java.util.Objects;
import java.util.Optional;

/**
 * One registered celestial object: what it is, which system it belongs to, and where it is.
 *
 * <p>A body is either <b>anchored</b> — it has a fixed registry position, which is how a system's
 * root star and any surveyed waypoint are described — or <b>orbiting</b>, in which case its
 * position is {@link CelestialEphemeris#positionAt} evaluated against its parent. Exactly one of
 * the two is present, because a body with both would have two positions and a body with neither
 * would have none.
 *
 * <p>The record carries no state that changes with the tick, no health, and no loaded-chunk
 * status. ADR-0025 D5 keeps celestial data and simulated block worlds separate on purpose: this
 * is what the server knows about where things are, and it stays true whether or not anybody is
 * looking.
 *
 * @param key the stable identity
 * @param kind what the object is
 * @param system the key of the system's root body; a root body names itself
 * @param orbit the elements, present exactly when {@code fixedPosition} is absent
 * @param fixedPosition the anchored position, present exactly when {@code orbit} is absent
 * @param radiusMetres the object's own radius, for angular size; zero for a waypoint
 */
public record CelestialBody(
        CelestialKey key,
        CelestialKind kind,
        CelestialKey system,
        Optional<OrbitElements> orbit,
        Optional<CelestialPoint> fixedPosition,
        long radiusMetres) {

    /** The largest body radius, in metres. A generous supergiant is about 1e12. */
    public static final long MAX_RADIUS_METRES = 2_000_000_000_000L;

    public CelestialBody {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(orbit, "orbit");
        Objects.requireNonNull(fixedPosition, "fixedPosition");
        if (orbit.isPresent() == fixedPosition.isPresent()) {
            throw new IllegalArgumentException(
                    "a body has exactly one of an orbit and a fixed position, got orbit="
                            + orbit.isPresent() + " fixedPosition=" + fixedPosition.isPresent());
        }
        if (radiusMetres < 0 || radiusMetres > MAX_RADIUS_METRES) {
            throw new IllegalArgumentException(
                    "radiusMetres must be in [0, " + MAX_RADIUS_METRES + "], got " + radiusMetres);
        }
        if (orbit.isPresent() && orbit.get().parent().equals(key)) {
            throw new IllegalArgumentException("a body cannot orbit itself: " + key);
        }
    }

    /**
     * An anchored body at a fixed registry position.
     *
     * @param key the identity
     * @param kind what it is
     * @param system the system's root key
     * @param position the fixed position
     * @param radiusMetres the body radius
     * @return the body
     */
    public static CelestialBody anchored(
            CelestialKey key,
            CelestialKind kind,
            CelestialKey system,
            CelestialPoint position,
            long radiusMetres) {
        return new CelestialBody(
                key, kind, system, Optional.empty(), Optional.of(position), radiusMetres);
    }

    /**
     * An orbiting body.
     *
     * @param key the identity
     * @param kind what it is
     * @param system the system's root key
     * @param orbit the elements
     * @param radiusMetres the body radius
     * @return the body
     */
    public static CelestialBody orbiting(
            CelestialKey key,
            CelestialKind kind,
            CelestialKey system,
            OrbitElements orbit,
            long radiusMetres) {
        return new CelestialBody(
                key, kind, system, Optional.of(orbit), Optional.empty(), radiusMetres);
    }

    /** @return true when this body's position is fixed rather than derived from a parent */
    public boolean isAnchored() {
        return fixedPosition.isPresent();
    }
}
