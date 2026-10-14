package dev.voidcraft.client.tactical;

import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The Tactical console's radar globe (ADR-0131 Amendment 1, plan §5.4's bottom region): the seat HUD's
 * {@link RadarGlobe}, turned north up like the 2D contact plot beside it, and seen from above and behind at a fixed
 * tilt so a contact above the ship stands above its foot on the equator.
 *
 * <p>It places only what {@link RadarGlobe} places: a believed position, or a strobe at a disclosed bearing sector and
 * range band on the equator, and nothing the report did not disclose. The 2D plot stays the console's default and its
 * accessible view; the globe is a second way of drawing the same report, chosen on the screen and sent nowhere.
 */
public final class PlotGlobe {

    /** How far the view looks down on the globe's equator. */
    public static final double TILT_RADIANS = Math.toRadians(28.0);

    /**
     * World axes to the globe's: east is the globe's right, up its up, and north its front, which is drawn at the top,
     * as north is on the 2D plot. Row-major 3x3, as {@link RadarGlobe#of} takes it.
     */
    private static final double[] NORTH_UP = {1, 0, 0, 0, 1, 0, 0, 0, -1};

    private PlotGlobe() {
    }

    /**
     * Places the report's contacts on a north-up globe about the viewer.
     *
     * @param contacts the seat's own contacts, as {@code OverlayContacts} read them from its report
     * @param eyeX the viewer's world x
     * @param eyeY the viewer's world y
     * @param eyeZ the viewer's world z
     * @return the globe's picture
     */
    public static RadarGlobe.Picture of(List<OverlayContact> contacts, double eyeX, double eyeY, double eyeZ) {
        return RadarGlobe.of(Objects.requireNonNull(contacts, "contacts"), eyeX, eyeY, eyeZ, NORTH_UP.clone());
    }

    /**
     * Where a point of the globe lands on the screen, in globe radii from its centre.
     *
     * @param x the globe's right (east), radii
     * @param y its up, radii
     * @param z its front (north), radii
     * @return the screen point: {@code x} right, {@code y} down, and {@code depth} how far behind the globe's centre
     *     the point stands, negative in front of it
     */
    public static Point project(double x, double y, double z) {
        double cos = Math.cos(TILT_RADIANS);
        double sin = Math.sin(TILT_RADIANS);
        return new Point(x, -(y * cos + z * sin), z * cos - y * sin);
    }

    /**
     * The globe's range as its caption shows it: metres below a kilometre, whole kilometres from one.
     *
     * @param picture the globe's picture
     * @return the range, such as {@code 250 M} or {@code 2 KM}
     */
    public static String rangeLabel(RadarGlobe.Picture picture) {
        double metres = picture.rangeMetres();
        return metres < 1_000.0 ? String.format(Locale.ROOT, "%d M", Math.round(metres))
                : String.format(Locale.ROOT, "%d KM", Math.round(metres / 1000.0));
    }

    /**
     * A projected point.
     *
     * @param x right of the globe's centre, radii
     * @param y below it, radii
     * @param depth behind it, radii; negative in front
     */
    public record Point(double x, double y, double depth) {
    }
}
