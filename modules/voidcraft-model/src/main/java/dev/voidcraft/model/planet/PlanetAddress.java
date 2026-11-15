package dev.voidcraft.model.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/** A stable location on a particular revision of a body's atlas. The binding validates its extent. */
public record PlanetAddress(CelestialKey body, int revision, CubeFace face, double u, double v) {
    public PlanetAddress {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(face, "face");
        if (revision < 1 || !Double.isFinite(u) || !Double.isFinite(v)) {
            throw new IllegalArgumentException("address needs a positive revision and finite coordinates");
        }
    }
}
