package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.seat.holo.DashGeometry;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.model.lock.LockState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The Tactical console's radar (ADR-0134 Amendment 2): a flat disc, nose up, drawn after the cockpit's Sensor Radar
 * (ADR-0130 Amendment 2) from this seat's own report, and nothing else.
 *
 * <p><b>Its frame.</b> The disc is the ship's own deck seen from above: her bow is up the screen, her starboard right
 * and her up out of it. Its axes are ship-local {@code -X} (starboard), {@code +Y} and {@code +Z} (the bow, ADR-0015),
 * read off the transform the client already renders her with, the one the Helm reads her heading from
 * ({@code ShipAttitude}). It is the frame a chair facing the bow has ({@code SeatHoloRenderer.worldToSeat}), so
 * the cockpit's arithmetic ({@link RadarGlobe}, {@link DashGeometry}) places contacts here unchanged. Off a ship, or
 * with no transform for her yet, the disc is north up instead and says so: it never claims a bow it does not have.
 *
 * <p><b>What it places,</b> by {@link RadarGlobe}'s and {@link DashGeometry}'s rules:
 * <ul>
 *   <li>a contact with a believed position at its horizontal place, at one scale on both axes, with its height above
 *       or below her deck kept apart for a tick;
 *   <li>one further than the radar's range on the rim, marked {@link Kind#CLIPPED}, never at a range it was not told;
 *   <li>one with a bearing sector but no position as a {@link Kind#STROBE} on the rim at that bearing, with or
 *       without a range band: a band is not a distance, so it is never drawn at one;
 *   <li>nothing for a contact with no bearing and no position (a band alone), or with no plotted estimate (LOST).
 * </ul>
 * A contact's relation, designation, lock state, fade and dash are its report's. The range is the globe's own step,
 * the smallest of {@link RadarGlobe#RANGES} that holds every positioned contact.
 */
public final class PlotRadar {

    /** How long the sweep takes to go round once, milliseconds. */
    public static final long SWEEP_PERIOD_MS = 4_000L;

    /** World axes to a north-up disc's: east right, up up, north ahead. Row-major 3x3, as {@link RadarGlobe#of}. */
    private static final double[] NORTH_UP = {1, 0, 0, 0, 1, 0, 0, 0, -1};

    private PlotRadar() {
    }

    /** What is up the screen. */
    public enum Up {
        /** Her bow: the disc turns with her. */
        BOW,
        /** North: she has no transform this client can read. */
        NORTH
    }

    /** How a contact stands on the disc. */
    public enum Kind {
        /** At its believed horizontal place, inside the range. */
        PLACED,
        /** Further than the range: on the rim at its bearing, with an outward chevron. */
        CLIPPED,
        /** A bearing with no distance: a strobe on the rim. */
        STROBE
    }

    /** What the disc draws round a contact for the lock the seat holds on it. */
    public enum LockMark {
        /** No lock, or one released or never begun. */
        NONE,
        /** Acquiring: a single arc. */
        ACQUIRING,
        /** Locked: the full lock ring. */
        LOCKED,
        /** Locked but degraded: the lock ring in the warning colour. */
        DEGRADED,
        /** Broken: nothing on the disc; the row says so. */
        BROKEN;

        /**
         * @param lock the lock state the seat holds, if any
         * @return its mark
         */
        public static LockMark of(Optional<LockState> lock) {
            return switch (lock.orElse(LockState.RELEASED)) {
                case ACQUIRING -> ACQUIRING;
                case LOCKED -> LOCKED;
                case DEGRADED -> DEGRADED;
                case BROKEN -> BROKEN;
                case UNLOCKED, RELEASED -> NONE;
            };
        }
    }

    /**
     * The rotation from world axes to the disc's: right, up out of the disc, and up the screen (ahead).
     *
     * @param up what is up the screen
     * @param worldToRadar the rotation, row-major 3x3
     */
    public record Frame(Up up, double[] worldToRadar) {

        public Frame {
            Objects.requireNonNull(up, "up");
            if (worldToRadar.length != 9) {
                throw new IllegalArgumentException("a 3x3 rotation");
            }
            worldToRadar = worldToRadar.clone();
        }

        @Override
        public double[] worldToRadar() {
            return worldToRadar.clone();
        }
    }

    /**
     * One contact on the disc.
     *
     * @param kind how it stands
     * @param x right of centre, in disc radii; for a strobe, the unit direction's right
     * @param y down from centre, in disc radii (ahead is negative); for a strobe, the unit direction's down
     * @param height above her deck, in disc radii (positive up); zero for a strobe, whose height was not told
     * @param blip the globe's blip it was placed from: relation, designation, lock, fade and dash
     */
    public record Mark(Kind kind, double x, double y, double height, RadarGlobe.Blip blip) {

        /** @return the mark the lock the seat holds on it draws */
        public LockMark lock() {
            return LockMark.of(blip.lock());
        }
    }

    /**
     * The disc's picture.
     *
     * @param rangeMetres the range its rim stands for
     * @param up what is up the screen
     * @param marks what it shows, the designated first, then the locked, then the rest, at most
     *     {@link RadarGlobe#MAX_BLIPS}
     * @param north where world north stands on the rim, {right, down} as a unit vector; empty when her deck is so
     *     steep that north has no steady bearing on it
     */
    public record Picture(double rangeMetres, Up up, List<Mark> marks, Optional<double[]> north) {

        public Picture {
            marks = List.copyOf(marks);
            north = north.map(double[]::clone);
        }

        @Override
        public Optional<double[]> north() {
            return north.map(double[]::clone);
        }

        /** @return whether any contact is drawn as a bearing strobe, which the caption then names */
        public boolean strobes() {
            return marks.stream().anyMatch(mark -> mark.kind() == Kind.STROBE);
        }
    }

    /** @return the north-up frame, for a console with no transform for its ship */
    public static Frame northUp() {
        return new Frame(Up.NORTH, NORTH_UP);
    }

    /**
     * The bow-up frame of a ship: her starboard right, her bow ahead.
     *
     * @param shipToWorld her render transform; only its rotation is read, normalised, so a scale does not matter
     * @return the frame
     */
    public static Frame bowUp(Matrix4dc shipToWorld) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Vector3d port = shipToWorld.transformDirection(new Vector3d(1, 0, 0)).normalize();
        Vector3d up = shipToWorld.transformDirection(new Vector3d(0, 1, 0)).normalize();
        Vector3d bow = shipToWorld.transformDirection(new Vector3d(0, 0, 1)).normalize();
        // The rotation is orthonormal, so world-to-ship is its transpose: each row is a ship axis in world terms.
        // Starboard is ship-local -X: Minecraft is right-handed, so facing +Z, the right hand is -X.
        return new Frame(Up.BOW, new double[] {-port.x, -port.y, -port.z, up.x, up.y, up.z, bow.x, bow.y, bow.z});
    }

    /**
     * @param shipToWorld her render transform, empty when this client has none for her
     * @return her bow-up frame, or the north-up one without it
     */
    public static Frame frameOf(Optional<? extends Matrix4dc> shipToWorld) {
        return shipToWorld.<Frame>map(PlotRadar::bowUp).orElseGet(PlotRadar::northUp);
    }

    /**
     * Places the report's contacts on the disc about the viewer.
     *
     * @param contacts the seat's own contacts, as {@code OverlayContacts} read them from its report
     * @param eyeX the viewer's world x
     * @param eyeY the viewer's world y
     * @param eyeZ the viewer's world z
     * @param frame the disc's frame
     * @return the picture
     */
    public static Picture of(List<OverlayContact> contacts, double eyeX, double eyeY, double eyeZ, Frame frame) {
        Objects.requireNonNull(frame, "frame");
        double[] rotation = frame.worldToRadar();
        RadarGlobe.Picture globe = RadarGlobe.of(Objects.requireNonNull(contacts, "contacts"), eyeX, eyeY, eyeZ,
                rotation);
        double range = DashGeometry.radarRange(globe);
        List<Mark> marks = new ArrayList<>(globe.blips().size());
        for (RadarGlobe.Blip blip : globe.blips()) {
            if (blip.kind() == RadarGlobe.Kind.BEARING) {
                double[] direction = DashGeometry.bearing(blip);
                marks.add(new Mark(Kind.STROBE, direction[0], direction[1], 0.0, blip));
                continue;
            }
            DashGeometry.Flat flat = DashGeometry.place(blip, globe.rangeMetres(), range);
            marks.add(new Mark(flat.clipped() ? Kind.CLIPPED : Kind.PLACED, flat.x(), flat.y(), flat.height(), blip));
        }
        // The globe needs a range band to place a bearing at a share of the bands; the rim needs only the bearing, so
        // a bearing told with no band is a strobe here too.
        for (OverlayContact contact : contacts) {
            // A full disc still takes the designated contact; the cap is restored after the sort below.
            if (marks.size() >= RadarGlobe.MAX_BLIPS && !contact.selected()) {
                continue;
            }
            if (contact.state().plotted() && !contact.positioned() && contact.bearing() && !contact.ranged()) {
                strobe(contact, rotation).ifPresent(marks::add);
            }
        }
        marks.sort(Comparator.comparingInt(PlotRadar::rank));
        while (marks.size() > RadarGlobe.MAX_BLIPS) {
            marks.remove(marks.size() - 1);
        }
        return new Picture(range, frame.up(), marks, northOf(rotation));
    }

    /** A bearing sector's middle on the rim, on a level plane, as {@link RadarGlobe} puts a sector. */
    private static Optional<Mark> strobe(OverlayContact contact, double[] m) {
        double bearing = Math.toRadians((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0);
        // Clockwise from north (-z).
        double wx = Math.sin(bearing);
        double wz = -Math.cos(bearing);
        double right = m[0] * wx + m[2] * wz;
        double ahead = m[6] * wx + m[8] * wz;
        double flat = Math.hypot(right, ahead);
        if (flat < 1e-6) {
            return Optional.empty();
        }
        RadarGlobe.Blip blip = new RadarGlobe.Blip(right / flat, 0.0, ahead / flat, RadarGlobe.Kind.BEARING,
                contact.relation(), contact.selected(), contact.lock(), false,
                ContactPlotPresentation.fadeOf(Math.max(0, contact.ageTicks())), contact.dashed());
        double[] direction = DashGeometry.bearing(blip);
        return Optional.of(new Mark(Kind.STROBE, direction[0], direction[1], 0.0, blip));
    }

    /** The designated first, then the locked, then the rest, as {@link RadarGlobe} orders its blips. */
    private static int rank(Mark mark) {
        return mark.blip().selected() ? 0 : mark.blip().locked() ? 1 : 2;
    }

    /** Where world north (-Z) stands on the disc's rim. */
    private static Optional<double[]> northOf(double[] m) {
        double right = -m[2];
        double ahead = -m[8];
        double flat = Math.hypot(right, ahead);
        if (flat < 0.05) {
            return Optional.empty();
        }
        return Optional.of(new double[] {right / flat, -ahead / flat});
    }

    /**
     * The sweep's arm, as a screen angle: radians clockwise from screen right, so {@code -PI/2} is ahead.
     *
     * @param nowMs the client's clock
     * @param accessibility the client's settings: with reduced motion the arm stands still, ahead
     * @return the angle
     */
    public static double sweepAngle(long nowMs, AccessibilityConfig accessibility) {
        if (accessibility.motionReduced()) {
            return -Math.PI / 2.0;
        }
        return Math.floorMod(nowMs, SWEEP_PERIOD_MS) / (double) SWEEP_PERIOD_MS * Math.PI * 2.0 - Math.PI / 2.0;
    }

    /**
     * A range as the caption and the rings show it: metres below a kilometre, kilometres from one.
     *
     * @param metres the range
     * @return such as {@code 250 M}, {@code 125 M}, {@code 2.5 KM} or {@code 10 KM}
     */
    public static String rangeLabel(double metres) {
        if (metres < 1_000.0) {
            return String.format(Locale.ROOT, "%d M", Math.round(metres));
        }
        double km = metres / 1_000.0;
        return Math.abs(km - Math.rint(km)) < 1e-9 ? String.format(Locale.ROOT, "%d KM", Math.round(km))
                : String.format(Locale.ROOT, "%.1f KM", km);
    }
}
