package dev.voidcraft.model.environment;

import java.util.Objects;

/**
 * A screened volume in {@code voidcraft:space}: full inside {@code innerMetres}, gone outside
 * {@code outerMetres}, easing smoothly between, so no one crosses an invisible wall.
 *
 * <p>Inside, stellar flux is held down to {@code capSolar} solar constants. A star is never made
 * weaker; the volume screens what reaches it.
 *
 * @param id stable {@code namespace:path}
 * @param label what the crew reads
 * @param kind what does the screening
 * @param x world metres of the centre
 * @param y world metres of the centre
 * @param z world metres of the centre
 * @param innerMetres full coverage radius, world metres
 * @param outerMetres no coverage past this radius, world metres
 * @param capSolar the flux let through at full coverage, solar constants, above zero
 */
public record Shelter(
        String id,
        String label,
        ShelterKind kind,
        double x,
        double y,
        double z,
        double innerMetres,
        double outerMetres,
        double capSolar) {

    /** Largest radius a shelter may claim, world metres. */
    public static final double MAX_RADIUS_METRES = 100_000.0;

    public Shelter {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(kind, "kind");
        if (id.isBlank() || id.length() > 128) {
            throw new IllegalArgumentException("shelter id must be 1 to 128 characters");
        }
        if (label.length() > 128) {
            throw new IllegalArgumentException("shelter label is over 128 characters");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("shelter " + id + " centre must be finite");
        }
        if (!(innerMetres >= 0.0 && innerMetres < outerMetres && outerMetres <= MAX_RADIUS_METRES)) {
            throw new IllegalArgumentException("shelter " + id + " needs 0 <= inner < outer <= "
                    + MAX_RADIUS_METRES + ", got " + innerMetres + " and " + outerMetres);
        }
        if (!(capSolar > 0.0 && capSolar <= 1_000_000.0)) {
            throw new IllegalArgumentException("shelter " + id + " cap must be in (0, 1000000], got " + capSolar);
        }
    }

    /**
     * How much of the shelter applies at a point.
     *
     * @param atX world metres
     * @param atY world metres
     * @param atZ world metres
     * @return 1 inside the inner radius, 0 outside the outer, smoothstep between
     */
    public double weight(double atX, double atY, double atZ) {
        double dx = atX - x;
        double dy = atY - y;
        double dz = atZ - z;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance <= innerMetres) {
            return 1.0;
        }
        if (distance >= outerMetres) {
            return 0.0;
        }
        double t = (outerMetres - distance) / (outerMetres - innerMetres);
        return t * t * (3.0 - 2.0 * t);
    }
}
