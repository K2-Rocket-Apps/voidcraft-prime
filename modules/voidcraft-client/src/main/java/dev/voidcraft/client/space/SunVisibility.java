package dev.voidcraft.client.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * How much of the star a ship can see, and so how much sunlight falls on it (ADR-0126 D6).
 *
 * <p>An eclipse needs no new data. The sky already says where the star is and how big it looks, and
 * where each planet is and how big it looks; where two discs overlap, the nearer one hides the part
 * of the farther one it covers. The depth ranks the server sends say which is nearer. So a ship that
 * flies into a planet's shadow goes dark because the client sees the planet cover the star, exactly as
 * a crew member at a window would.
 *
 * <p>The test uses the sky as sent, not the glided picture ({@code SkySmoother}): for up to the glide's two seconds
 * after a new sky the light can lead the drawn discs by the distance a body moved, which at orbital speed is a few
 * hundredths of a degree from the Cradle.
 *
 * <p>Discs are compared in the small-angle plane, which is exact enough well past the sizes a star
 * shows. A cube is treated as the disc of its inscribed radius, the size the server reports.
 */
public final class SunVisibility {

    /**
     * The star that lights a sky, and how much of it is uncovered.
     *
     * @param direction the unit direction to the star
     * @param angularRadius its apparent radius
     * @param rgb its colour, {@code 0xRRGGBB}, for tinting its light
     * @param visible the uncovered fraction of its disc, 0 to 1
     */
    public record Sunlight(WorldVector direction, double angularRadius, int rgb, double visible) {
    }

    private SunVisibility() {
    }

    /**
     * @param sky the projection the server last sent
     * @param colorSafe whether colours come from the colour-safe palette
     * @return the first star in the sky and how much of it is visible, or empty for a starless sky
     */
    public static Optional<Sunlight> of(SkyProjection sky, boolean colorSafe) {
        Objects.requireNonNull(sky, "sky");
        if (!sky.available()) {
            return Optional.empty();
        }
        CelestialProjection star = null;
        for (CelestialProjection body : sky.bodies()) {
            if (body.kind() == CelestialKind.STAR) {
                star = body;
                break;
            }
        }
        if (star == null) {
            return Optional.empty();
        }
        double visible = 1.0;
        if (star.presentation().isEmpty()) {
            // Without the star's depth rank nothing can be said to stand in front of it: no eclipse rather than a
            // false one.
            return Optional.of(new Sunlight(star.direction(), star.angularRadiusRadians(),
                    SkyPalette.rgbOf(star.appearance(), colorSafe), visible));
        }
        int starRank = star.presentation().get().depthRank();
        for (CelestialProjection body : sky.bodies()) {
            if (body == star || body.presentation().isEmpty() || body.kind() == CelestialKind.STAR) {
                continue;
            }
            if (body.presentation().get().depthRank() <= starRank) {
                continue;
            }
            visible *= 1.0 - covered(star.direction(), star.angularRadiusRadians(), body.direction(),
                    body.angularRadiusRadians());
        }
        return Optional.of(new Sunlight(star.direction(), star.angularRadiusRadians(),
                SkyPalette.rgbOf(star.appearance(), colorSafe), Math.max(0.0, Math.min(1.0, visible))));
    }

    /**
     * The fraction of disc A's area that disc B covers.
     *
     * @param a A's centre
     * @param ra A's angular radius
     * @param b B's centre
     * @param rb B's angular radius
     * @return 0 (apart) to 1 (A wholly hidden)
     */
    public static double covered(WorldVector a, double ra, WorldVector b, double rb) {
        if (!(ra > 0.0) || !(rb > 0.0)) {
            return 0.0;
        }
        double separation = Math.acos(Math.max(-1.0, Math.min(1.0, a.dot(b))));
        if (separation >= ra + rb) {
            return 0.0;
        }
        if (separation <= Math.abs(rb - ra)) {
            return rb >= ra ? 1.0 : (rb * rb) / (ra * ra);
        }
        // The lens where two circles overlap.
        double d = separation;
        double alpha = Math.acos(Math.max(-1.0, Math.min(1.0, (d * d + ra * ra - rb * rb) / (2.0 * d * ra))));
        double beta = Math.acos(Math.max(-1.0, Math.min(1.0, (d * d + rb * rb - ra * ra) / (2.0 * d * rb))));
        double lens = ra * ra * (alpha - Math.sin(2.0 * alpha) / 2.0) + rb * rb * (beta - Math.sin(2.0 * beta) / 2.0);
        return Math.max(0.0, Math.min(1.0, lens / (Math.PI * ra * ra)));
    }
}
