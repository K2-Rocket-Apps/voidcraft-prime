package dev.voidcraft.model.navigation;

import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import java.util.Objects;

/**
 * Where on a body's surface chart a surface target is (ADR-0163 D1, D4): a face and chart coordinates in surface
 * metres from the face's centre. It is not yet an address: an address also names the binding's mapping revision,
 * which {@link #addressOn} takes from the binding the planet transfer runs against.
 *
 * @param face the cube face
 * @param u the chart u coordinate, in surface metres
 * @param v the chart v coordinate, in surface metres
 */
public record SurfaceSite(CubeFace face, double u, double v) {

    /** The widest chart a site may name: no binding is wider than the world. */
    public static final double MAX_CHART_METRES = 15_000_000.0;

    public SurfaceSite {
        Objects.requireNonNull(face, "face");
        if (!Double.isFinite(u) || !Double.isFinite(v) || Math.abs(u) > MAX_CHART_METRES
                || Math.abs(v) > MAX_CHART_METRES) {
            throw new IllegalArgumentException("surface site coordinates must be finite and within "
                    + MAX_CHART_METRES + " m, got " + u + ", " + v);
        }
    }

    /**
     * The ADR-0163 address of this site on one binding, checked against it.
     *
     * @param binding the body's frozen binding
     * @return the address
     * @throws IllegalArgumentException when the site lies outside the binding's chart
     */
    public PlanetAddress addressOn(PlanetBinding binding) {
        Objects.requireNonNull(binding, "binding");
        PlanetAddress address = new PlanetAddress(binding.body(), binding.revision(), face, u, v);
        binding.requireAddress(address);
        return address;
    }
}
