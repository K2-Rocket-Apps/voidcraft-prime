package dev.voidcraft.client.seat.holo;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.Optional;

/**
 * The cockpit dash's arithmetic (ADR-0131 Amendment 2), apart from any drawing so it can be tested: where a radar
 * globe blip stands on the flat Tactical Map and the Sensor Radar, how many of a shield gauge's segments are lit, and
 * the target's disclosed bands for the target bar.
 *
 * <p>Both flat displays are nose up: the seat's forward is up the screen and its right is right. They read the same
 * {@link RadarGlobe.Picture} the dash globe draws, so they show only what the seat's own report disclosed:
 * <ul>
 *   <li>a contact with a believed position is placed by it, at one scale on both axes;
 *   <li>one further than the globe's range (which it pinned to its shell) is drawn on the rim and marked so, never at a
 *       range it was not told;
 *   <li>one with only a bearing sector is a mark on the rim at that bearing ({@link #bearing}): the globe placed it at
 *       a fraction of its range band, which is not a distance in metres, so the flat displays never draw it at one.
 * </ul>
 * The Sensor Radar's range is the globe's own; the Tactical Map zooms in on the positioned contacts inside it.
 */
public final class DashGeometry {

    /** The Tactical Map's range steps, metres: it zooms to the fight, never past the globe's own range. */
    public static final double[] MAP_RANGES = {150.0, 300.0, 600.0, 1_000.0, 2_000.0, 5_000.0, 10_000.0};

    private DashGeometry() {
    }

    /**
     * A blip on a flat, nose-up display.
     *
     * @param x right of centre, in display radii (-1 to 1)
     * @param y down from centre, in display radii (forward is negative)
     * @param height above the seat's level, in display radii (positive up)
     * @param clipped whether it lay outside the display, or past the globe's range, and was pinned to its edge
     */
    public record Flat(double x, double y, double height, boolean clipped) {
    }

    /**
     * Places a positioned globe blip on a flat display of another range.
     *
     * @param blip the blip, in the globe's radii; it must be {@link RadarGlobe.Kind#POSITIONED}
     * @param globeRange the range the globe's shell stands for, metres
     * @param displayRange the range the display's edge stands for, metres
     * @return where it stands, pinned to the edge when it is further than the display reaches
     */
    public static Flat place(RadarGlobe.Blip blip, double globeRange, double displayRange) {
        if (!(globeRange > 0.0) || !(displayRange > 0.0)) {
            throw new IllegalArgumentException("ranges must be positive");
        }
        if (blip.kind() != RadarGlobe.Kind.POSITIONED) {
            throw new IllegalArgumentException("only a positioned blip has a place; a bearing has a direction");
        }
        double scale = globeRange / displayRange;
        double x = blip.x() * scale;
        double y = -blip.z() * scale;
        double height = blip.y() * scale;
        double flat = Math.hypot(x, y);
        boolean clipped = blip.beyond() || flat > 1.0;
        if (clipped && flat > 1e-9) {
            x /= flat;
            y /= flat;
        }
        return new Flat(x, y, height, clipped);
    }

    /**
     * The direction of a bearing-only blip on a flat, nose-up display: a unit vector, right and down, for a mark on the
     * rim. Its distance is not known, so it has none here.
     *
     * @param blip the blip
     * @return {right, down}, a unit vector; {0, -1} (ahead) for a blip with no horizontal direction
     */
    public static double[] bearing(RadarGlobe.Blip blip) {
        double flat = Math.hypot(blip.x(), blip.z());
        if (flat < 1e-9) {
            return new double[] {0.0, -1.0};
        }
        return new double[] {blip.x() / flat, -blip.z() / flat};
    }

    /**
     * The Tactical Map's range: the smallest of {@link #MAP_RANGES} that holds every positioned contact inside the
     * globe's range, with a little room at the edge, and never more than the globe's own range. Bearing-only contacts
     * have no distance and do not move it; a contact past the globe's range keeps it at the globe's.
     *
     * @param globe the radar globe's picture
     * @return the map's range, metres
     */
    public static double mapRange(RadarGlobe.Picture globe) {
        double farthest = 0.0;
        for (RadarGlobe.Blip blip : globe.blips()) {
            if (blip.kind() != RadarGlobe.Kind.POSITIONED) {
                continue;
            }
            double flat = blip.beyond() ? globe.rangeMetres() : Math.hypot(blip.x(), blip.z()) * globe.rangeMetres();
            farthest = Math.max(farthest, flat);
        }
        for (double step : MAP_RANGES) {
            if (farthest * 1.15 <= step) {
                return Math.min(step, globe.rangeMetres());
            }
        }
        return globe.rangeMetres();
    }

    /**
     * @param globe the radar globe's picture
     * @return the Sensor Radar's range: the globe's own, the furthest the seat's picture places anything
     */
    public static double radarRange(RadarGlobe.Picture globe) {
        return globe.rangeMetres();
    }

    /**
     * @param chargePermille a face's charge, 0 to 1000
     * @param segments how many segments its gauge has
     * @return how many are lit: any charge at all lights one, and only a full face lights them all
     */
    public static int lit(int chargePermille, int segments) {
        if (segments <= 0) {
            throw new IllegalArgumentException("a gauge needs segments");
        }
        int charge = Math.max(0, Math.min(1000, chargePermille));
        if (charge == 0) {
            return 0;
        }
        int ceiling = charge < 1000 ? segments - 1 : segments;
        return Math.max(1, Math.min(ceiling, (int) Math.ceil(charge * segments / 1000.0 - 1e-9)));
    }

    /**
     * The designated target's disclosed shield strength band, for the target bar.
     *
     * @param science the seat's own report
     * @param token the designated contact's token
     * @return the band, empty when the report did not disclose one for that contact
     */
    public static Optional<SeatHudModel.Band> shieldBand(Optional<ScienceProjection> science, long token) {
        return band(science, token, KnowledgeField.SHIELD_STRENGTH_BAND);
    }

    /**
     * The designated target's disclosed hull integrity band. No contributor discloses one yet (there is no per-ship
     * integrity aggregate), so today this is always empty and the bar reads NOT SENSED; it lights the day one does.
     *
     * @param science the seat's own report
     * @param token the designated contact's token
     * @return the band, empty when the report did not disclose one for that contact
     */
    public static Optional<SeatHudModel.Band> hullBand(Optional<ScienceProjection> science, long token) {
        return band(science, token, KnowledgeField.HULL_INTEGRITY_BAND);
    }

    private static Optional<SeatHudModel.Band> band(Optional<ScienceProjection> science, long token,
            KnowledgeField field) {
        if (science.isEmpty()) {
            return Optional.empty();
        }
        for (ContactProjection contact : science.get().knowledge().contacts()) {
            if (contact.token().value() != token) {
                continue;
            }
            for (DisclosedField entry : contact.entriesOf(field)) {
                if (entry.value() instanceof DisclosedValue.Bucket bucket) {
                    return Optional.of(new SeatHudModel.Band(bucket.index(), bucket.bucketCount()));
                }
            }
        }
        return Optional.empty();
    }
}
