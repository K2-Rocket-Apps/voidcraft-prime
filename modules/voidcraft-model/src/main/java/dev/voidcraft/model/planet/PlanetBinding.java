package dev.voidcraft.model.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable, persisted atlas geometry in world metres. +Y is the chunk-snapped home chart; changing spawn or
 * presentation data cannot move it. Layout alone never loads, generates or alters terrain.
 */
public record PlanetBinding(CelestialKey body, int revision, DimensionKey surface,
        double radiusMetres, double atmosphereMetres, long homeX, long homeZ) {
    public static final int GUTTER_METRES = 64;
    public static final int SURFACE_DATUM_Y = 64;
    private static final double WORLD_LIMIT = 30_000_000;

    public PlanetBinding {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(surface, "surface");
        if (revision < 1 || !Double.isFinite(radiusMetres) || radiusMetres <= 0 || radiusMetres > WORLD_LIMIT
                || !Double.isFinite(atmosphereMetres) || atmosphereMetres < 0 || atmosphereMetres > WORLD_LIMIT) {
            throw new IllegalArgumentException("invalid planet revision, radius or atmosphere");
        }
        if (Math.floorMod(homeX, 16) != 0 || Math.floorMod(homeZ, 16) != 0
                || Math.abs((double) homeX) > WORLD_LIMIT || Math.abs((double) homeZ) > WORLD_LIMIT) {
            throw new IllegalArgumentException("home chart must be chunk snapped within the world envelope");
        }
    }

    /** @return this geometry with another atmosphere thickness; the charts are unchanged */
    public PlanetBinding withAtmosphere(double atmosphere) {
        return new PlanetBinding(body, revision, surface, radiusMetres, atmosphere, homeX, homeZ);
    }

    /**
     * Whether a height in this body's surface dimension is inside its air. Heights count from
     * {@link #SURFACE_DATUM_Y}, as the flight bands do.
     *
     * @param worldY the surface dimension's y
     * @return false above the top of the atmosphere, and always for an airless body
     */
    public boolean inAir(double worldY) {
        return atmosphereMetres > 0 && worldY - SURFACE_DATUM_Y <= atmosphereMetres;
    }

    /** Freeze this once at creation, then persist it. Negative coordinates snap toward negative infinity. */
    public static PlanetBinding atSpawn(CelestialKey body, int revision, DimensionKey surface,
            double radius, double atmosphere, long spawnX, long spawnZ) {
        return new PlanetBinding(body, revision, surface, radius, atmosphere,
                Math.multiplyExact(Math.floorDiv(spawnX, 16), 16), Math.multiplyExact(Math.floorDiv(spawnZ, 16), 16));
    }

    /** +X,-X,+Y / -Y,+Z,-Z; both endpoints belong to their chart, with 64 metres between neighbours. */
    public WorldPoint chartCentre(CubeFace face) {
        Objects.requireNonNull(face, "face");
        double stride = 2 * radiusMetres + GUTTER_METRES;
        return new WorldPoint(homeX + (face.ordinal() % 3 - 2) * stride, SURFACE_DATUM_Y,
                homeZ + face.ordinal() / 3 * stride);
    }

    /** No ground travel policy is implied by this read-only lookup. Gutters and other dimensions have no address. */
    public Optional<PlanetAddress> addressAt(DimensionKey dimension, WorldPoint position) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        if (!surface.equals(dimension)) {
            return Optional.empty();
        }
        for (CubeFace face : CubeFace.values()) {
            WorldPoint centre = chartCentre(face);
            double u = position.x() - centre.x();
            double v = position.z() - centre.z();
            if (Math.abs(u) <= radiusMetres && Math.abs(v) <= radiusMetres) {
                return Optional.of(new PlanetAddress(body, revision, face, u, v));
            }
        }
        return Optional.empty();
    }

    /** Reject an atlas that cannot fit the configured border, including every closed chart endpoint. */
    public void requireWithinBorder(double minX, double minZ, double maxX, double maxZ) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || minX >= maxX || minZ >= maxZ) {
            throw new IllegalArgumentException("invalid configured world border");
        }
        for (CubeFace face : CubeFace.values()) {
            WorldPoint c = chartCentre(face);
            if (c.x() - radiusMetres < Math.max(minX, -WORLD_LIMIT)
                    || c.z() - radiusMetres < Math.max(minZ, -WORLD_LIMIT)
                    || c.x() + radiusMetres > Math.min(maxX, WORLD_LIMIT)
                    || c.z() + radiusMetres > Math.min(maxZ, WORLD_LIMIT)) {
                throw new IllegalArgumentException("planet atlas exceeds configured border at " + face);
            }
        }
    }

    /** Validates the durable identity and the closed geometric extent, without clamping a bad address. */
    public void requireAddress(PlanetAddress address) {
        Objects.requireNonNull(address, "address");
        if (!body.equals(address.body()) || revision != address.revision()
                || Math.abs(address.u()) > radiusMetres || Math.abs(address.v()) > radiusMetres) {
            throw new IllegalArgumentException("address does not belong to this planet binding");
        }
    }
}
