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
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The Tactical console's radar (ADR-0135 Amendment 2): a flat disc, heading up, from this seat's own report and
 * nothing else, in the look of the cockpit's Sensor Radar (ADR-0131 Amendment 2).
 *
 * <p><b>Its frame: her heading, on the world's level.</b> Up the disc is her heading, the Helm's own
 * ({@code ShipAttitude}, ADR-0062): her bow ({@code +Z}, ADR-0015) laid onto the world's horizontal plane, read off the
 * transform the client already renders her with. Right is her heading plus 90 degrees, and height is the world's up.
 * Her pitch and roll are not used, on purpose: a {@code BEARING} is a compass bearing on the world's level with no
 * elevation, and turning it by her pitch or roll would draw it where it was never told (on the opposite rim with her
 * nose straight up, astern with her rolled on her side, mirrored with her inverted). So every contact stands exactly
 * where the Helm's heading-up plot ({@code NavPlot.place}) puts the same point. With her bow within
 * {@link #VERTICAL_LIMIT_DEGREES} of straight up or down her heading is not defined; {@link Keeper} then holds her last
 * good heading, or the disc is north up. With no transform at all it is north up, and its caption says so.
 *
 * <p><b>What it places,</b> only what was disclosed:
 * <ul>
 *   <li>a contact with a believed position at its horizontal place, at one scale on both axes ({@link RadarGlobe#of}
 *       and {@link DashGeometry#place}, the cockpit's own arithmetic), its height above or below her kept apart;
 *   <li>one further than the radar's range on the rim, marked {@link Kind#CLIPPED}, never at a range it was not told;
 *   <li>one with a bearing sector but no position as a {@link Kind#STROBE} on the rim at the sector's middle, with the
 *       sector's span, whether or not a range band was told: a band is not a distance, so it is never drawn at one.
 *       (The cockpit's radar draws only sectors with a band, because its globe places them at the band's share.);
 *   <li>nothing for a contact with no bearing and no position (a band alone), or with no plotted estimate (LOST).
 * </ul>
 * A contact's relation, designation, lock state, fade and dash are its report's. The range is the globe's own step,
 * the smallest of {@link RadarGlobe#RANGES} that holds every positioned contact. At most {@link RadarGlobe#MAX_BLIPS}
 * contacts are drawn, the designated first, then the locked; the rest are counted ({@link Picture#notOnDisc}).
 */
public final class PlotRadar {

    /** How long the sweep takes to go round once, milliseconds. */
    public static final long SWEEP_PERIOD_MS = 4_000L;

    /** Within this many degrees of straight up or down, her bow has no heading. */
    public static final double VERTICAL_LIMIT_DEGREES = 3.0;

    /** The heading a north-up disc has in the Helm's convention: north ({@code -Z}) is 180. */
    private static final double NORTH_HEADING = 180.0;

    /** A clipped contact whose level offset is under this share of its distance is drawn as above or below her. */
    private static final double OVERHEAD = 0.05;

    private static final Map<Double, String> RANGE_LABELS = new ConcurrentHashMap<>();

    private PlotRadar() {
    }

    /** What is up the screen. */
    public enum Up {
        /** Her heading: the disc turns as she turns. */
        HEADING,
        /** North: she has no transform this client can read, or her bow has no heading. */
        NORTH
    }

    /** How a contact stands on the disc. */
    public enum Kind {
        /** At its believed horizontal place, inside the range. */
        PLACED,
        /** Further than the range: on the rim at its bearing, with an outward chevron. */
        CLIPPED,
        /** A bearing with no distance: a strobe on the rim, over its sector's span. */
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
     * What is up the disc.
     *
     * @param up whether it is her heading or north
     * @param headingDegrees the Helm heading that is up the disc: degrees from {@code +Z}, clockwise seen from above,
     *     {@code [0, 360)}; 180 when north is up
     */
    public record Frame(Up up, double headingDegrees) {

        public Frame {
            Objects.requireNonNull(up, "up");
            if (!Double.isFinite(headingDegrees)) {
                throw new IllegalArgumentException("heading must be finite, got " + headingDegrees);
            }
        }

        /**
         * @return the rotation from world axes to the disc's: right (her heading plus 90), the world's up, and ahead
         *     (her heading), row-major 3x3, as {@link RadarGlobe#of} takes it
         */
        public double[] worldToRadar() {
            double h = Math.toRadians(headingDegrees);
            // Her heading's direction on the level is (-sin h, 0, cos h); starboard, 90 degrees clockwise of it seen
            // from above, is (-cos h, 0, -sin h). Facing +Z (heading 0), starboard is -X: Minecraft is right-handed.
            double ax = -Math.sin(h);
            double az = Math.cos(h);
            return new double[] {-az, 0, ax, 0, 1, 0, ax, 0, az};
        }
    }

    /**
     * One contact on the disc.
     *
     * @param kind how it stands
     * @param x right of centre, in disc radii; for a strobe, the unit direction's right
     * @param y down from centre, in disc radii (ahead is negative); for a strobe, the unit direction's down
     * @param height above her, along the world's up, in disc radii; zero for a strobe, whose height was not told
     * @param sectorStart for a strobe, where its bearing sector starts on the rim, as a screen angle (radians clockwise
     *     from screen right); zero otherwise
     * @param sectorSweep for a strobe, how wide the sector is, radians, drawn clockwise from its start; zero otherwise
     * @param blip the relation, designation, lock, fade and dash it was drawn with, as the globe's blip carries them
     */
    public record Mark(Kind kind, double x, double y, double height, double sectorStart, double sectorSweep,
            RadarGlobe.Blip blip) {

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
     * @param north where world north stands on the rim, {right, down} as a unit vector
     * @param notOnDisc how many of the report's contacts are not drawn: past the cap, with a range band alone, or
     *     with no plotted estimate
     * @param targetOffDisc whether the designated contact is one of them
     */
    public record Picture(double rangeMetres, Up up, List<Mark> marks, double[] north, int notOnDisc,
            boolean targetOffDisc) {

        public Picture {
            marks = List.copyOf(marks);
            north = north.clone();
        }

        @Override
        public double[] north() {
            return north.clone();
        }

        /** @return whether any contact is drawn as a bearing strobe, which the corner then names */
        public boolean strobes() {
            return marks.stream().anyMatch(mark -> mark.kind() == Kind.STROBE);
        }
    }

    /** @return the north-up frame */
    public static Frame northUp() {
        return new Frame(Up.NORTH, NORTH_HEADING);
    }

    /**
     * @param headingDegrees her heading, the Helm's convention
     * @return the heading-up frame
     */
    public static Frame headingUp(double headingDegrees) {
        double h = headingDegrees % 360.0;
        return new Frame(Up.HEADING, h < 0.0 ? h + 360.0 : h);
    }

    /**
     * Her heading, read off her render transform as {@code ShipAttitude} reads it: her bow laid on the world's level.
     *
     * @param shipToWorld her render transform; only its rotation is read, so a scale does not matter
     * @return the heading, degrees {@code [0, 360)}; empty when her bow is within {@link #VERTICAL_LIMIT_DEGREES} of
     *     straight up or down and has no heading
     */
    public static Optional<Double> headingOf(Matrix4dc shipToWorld) {
        Vector3d bow = shipToWorld.transformDirection(new Vector3d(0, 0, 1));
        double length = bow.length();
        double level = Math.hypot(bow.x, bow.z);
        if (!(length > 0.0) || level / length < Math.sin(Math.toRadians(VERTICAL_LIMIT_DEGREES))) {
            return Optional.empty();
        }
        double heading = Math.toDegrees(Math.atan2(-bow.x, bow.z));
        return Optional.of(heading < 0.0 ? heading + 360.0 : heading);
    }

    /**
     * Places the report's contacts on the disc about the viewer.
     *
     * @param contacts the seat's own contacts, as {@code OverlayContacts} read them from its report
     * @param eyeX the viewer's world x
     * @param eyeY the viewer's world y
     * @param eyeZ the viewer's world z
     * @param frame what is up the disc
     * @return the picture
     */
    public static Picture of(List<OverlayContact> contacts, double eyeX, double eyeY, double eyeZ, Frame frame) {
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(frame, "frame");
        double[] m = frame.worldToRadar();
        List<OverlayContact> positioned = new ArrayList<>();
        for (OverlayContact contact : contacts) {
            if (contact.positioned()) {
                positioned.add(contact);
            }
        }
        RadarGlobe.Picture globe = RadarGlobe.of(positioned, eyeX, eyeY, eyeZ, m);
        double range = DashGeometry.radarRange(globe);
        List<Mark> marks = new ArrayList<>(globe.blips().size());
        for (RadarGlobe.Blip blip : globe.blips()) {
            DashGeometry.Flat flat = DashGeometry.place(blip, globe.rangeMetres(), range);
            double level = Math.hypot(blip.x(), blip.z());
            double length = Math.hypot(level, blip.y());
            if (flat.clipped() && level < OVERHEAD * length) {
                // Past the range and nearly straight above or below her: its bearing on the level is noise, so it
                // stands at the centre, and its height's sign is what the projector points at.
                marks.add(new Mark(Kind.CLIPPED, 0.0, 0.0, flat.height(), 0.0, 0.0, blip));
                continue;
            }
            marks.add(new Mark(flat.clipped() ? Kind.CLIPPED : Kind.PLACED, flat.x(), flat.y(), flat.height(), 0.0,
                    0.0, blip));
        }
        // Every bearing without a position is a candidate, with or without a band; the rank and the cap decide.
        for (OverlayContact contact : contacts) {
            if (contact.state().plotted() && !contact.positioned() && contact.bearing()) {
                marks.add(strobe(contact, m));
            }
        }
        marks.sort(Comparator.comparingInt(PlotRadar::rank));
        while (marks.size() > RadarGlobe.MAX_BLIPS) {
            marks.remove(marks.size() - 1);
        }
        boolean targetHeld = contacts.stream().anyMatch(OverlayContact::selected);
        boolean targetDrawn = marks.stream().anyMatch(mark -> mark.blip().selected());
        double[] north = rim(m, 0.0, -1.0);
        return new Picture(range, frame.up(), marks, north, contacts.size() - marks.size(),
                targetHeld && !targetDrawn);
    }

    /** A bearing sector's middle on the rim, and its span, on the world's level, as {@link RadarGlobe} reads one. */
    private static Mark strobe(OverlayContact contact, double[] m) {
        double from = contact.bearingFromDegrees();
        double to = contact.bearingToDegrees();
        double[] middle = rim(m, compassX((from + to) / 2.0), compassZ((from + to) / 2.0));
        double[] start = rim(m, compassX(from), compassZ(from));
        RadarGlobe.Blip blip = new RadarGlobe.Blip(middle[0], 0.0, -middle[1], RadarGlobe.Kind.BEARING,
                contact.relation(), contact.selected(), contact.lock(), false,
                ContactPlotPresentation.fadeOf(Math.max(0, contact.ageTicks())), contact.dashed());
        return new Mark(Kind.STROBE, middle[0], middle[1], 0.0, Math.atan2(start[1], start[0]),
                Math.toRadians(to - from), blip);
    }

    /** World x of a compass bearing's direction: clockwise from north ({@code -Z}), seen from above. */
    private static double compassX(double degrees) {
        return Math.sin(Math.toRadians(degrees));
    }

    /** World z of a compass bearing's direction. */
    private static double compassZ(double degrees) {
        return -Math.cos(Math.toRadians(degrees));
    }

    /** A level world direction on the disc's rim: {right, down}, a unit vector. */
    private static double[] rim(double[] m, double wx, double wz) {
        double right = m[0] * wx + m[2] * wz;
        double ahead = m[6] * wx + m[8] * wz;
        double flat = Math.hypot(right, ahead);
        return new double[] {right / flat, -ahead / flat};
    }

    /** The designated first, then the locked, then the rest, as {@link RadarGlobe} orders its blips. */
    private static int rank(Mark mark) {
        return mark.blip().selected() ? 0 : mark.blip().locked() ? 1 : 2;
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
     * A range as the caption and the rings show it: metres below a kilometre, kilometres from one. Kept once made,
     * since the disc asks for the same few every frame.
     *
     * @param metres the range
     * @return such as {@code 250 M}, {@code 125 M}, {@code 2.5 KM} or {@code 10 KM}
     */
    public static String rangeLabel(double metres) {
        return RANGE_LABELS.computeIfAbsent(metres, PlotRadar::format);
    }

    private static String format(double metres) {
        if (metres < 1_000.0) {
            return String.format(Locale.ROOT, "%d M", Math.round(metres));
        }
        double km = metres / 1_000.0;
        return Math.abs(km - Math.rint(km)) < 1e-9 ? String.format(Locale.ROOT, "%d KM", Math.round(km))
                : String.format(Locale.ROOT, "%.1f KM", km);
    }

    /**
     * What is up the disc from frame to frame for one console: her heading while her transform can give one, her last
     * good heading while it cannot (her bow near vertical, or up to {@link #HOLD_FRAMES} frames with no transform) and
     * she is still the same ship, and north otherwise. It never makes a heading up.
     */
    public static final class Keeper {

        /** How many frames in a row with no transform still keep her last heading. */
        public static final int HOLD_FRAMES = 10;

        private Optional<Long> ship = Optional.empty();
        private Frame held;
        private int misses;

        /**
         * @param shipId the console's own ship, empty when it has none
         * @param shipToWorld her render transform this frame, empty when the client has none
         * @return what is up the disc this frame
         */
        public Frame frame(Optional<Long> shipId, Optional<? extends Matrix4dc> shipToWorld) {
            if (!shipId.equals(ship)) {
                ship = shipId;
                held = null;
                misses = 0;
            }
            if (shipId.isEmpty()) {
                return northUp();
            }
            if (shipToWorld.isPresent()) {
                misses = 0;
                Optional<Double> heading = headingOf(shipToWorld.get());
                if (heading.isPresent()) {
                    held = headingUp(heading.get());
                }
                return held != null ? held : northUp();
            }
            if (held != null && misses < HOLD_FRAMES) {
                misses++;
                return held;
            }
            return northUp();
        }
    }

    /**
     * The last picture, made again only when the report (by identity), what is up the disc, or the block the eye is in
     * changes, so a still frame costs no fold.
     */
    public static final class Cache {

        private Object report;
        private Frame frame;
        private long eyeX;
        private long eyeY;
        private long eyeZ;
        private List<OverlayContact> contacts = List.of();
        private Picture picture;

        /**
         * @param report the seat's report, compared by identity: a new report is a new object
         * @param contacts how to read its contacts, asked only when the report changed
         * @param x the eye's world x
         * @param y the eye's world y
         * @param z the eye's world z
         * @param up what is up the disc
         * @return the picture
         */
        public Picture picture(Object report, Supplier<List<OverlayContact>> contacts, double x, double y, double z,
                Frame up) {
            long bx = (long) Math.floor(x);
            long by = (long) Math.floor(y);
            long bz = (long) Math.floor(z);
            boolean fresh = picture == null || report != this.report;
            if (fresh) {
                this.contacts = List.copyOf(contacts.get());
            }
            if (fresh || !up.equals(frame) || bx != eyeX || by != eyeY || bz != eyeZ) {
                this.report = report;
                this.frame = up;
                eyeX = bx;
                eyeY = by;
                eyeZ = bz;
                picture = of(this.contacts, x, y, z, up);
            }
            return picture;
        }

        /** @return the last picture made, the one the last frame drew; empty before the first */
        public Optional<Picture> last() {
            return Optional.ofNullable(picture);
        }

        /** @return the contacts of the last report the picture was made from */
        public List<OverlayContact> contacts() {
            return contacts;
        }
    }
}
