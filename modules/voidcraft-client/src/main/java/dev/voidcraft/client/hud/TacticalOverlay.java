package dev.voidcraft.client.hud;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * Issue #216: the conformal tactical overlay, decided. Given a view and the seat's own Science
 * report, every disclosed contact is placed where the crew <em>believes</em> it is in that view, with
 * a mark whose precision is exactly the precision the seat earned.
 *
 * <p>This is a pure function of {@code (ViewPose, ScienceProjection, AccessibilityConfig)}, plus the
 * selected mount's round speed for the lead pip and the client tick for the jamming wash. It names no
 * engine type, so it is proved here without a game running, and every surface that shows the overlay
 * — the seated Tactical view today, the viewscreen, the glass and the gunner's sight later — calls
 * the same decision and draws its result.
 *
 * <p><b>What each disclosure buys</b>:
 * <ul>
 *   <li>{@code ESTIMATED_POSITION} — a {@link OverlayMark.Kind#BRACKET} at the believed position,
 *       sized by the seat's own uncertainty band ({@link #errorRadiusMetres}).</li>
 *   <li>{@code BEARING} without a position — a {@link OverlayMark.Kind#STROBE}: the bearing sector's
 *       two edges drawn through the view, and no box.</li>
 *   <li>{@code IFF_RELATION} — the bracket's colour. Without it the contact is UNKNOWN, never
 *       neutral.</li>
 *   <li>{@code ESTIMATED_VELOCITY}, a known round speed and a known observer velocity — a lead pip at
 *       the intercept point ({@link LeadSolution}), solved from the believed position carried forward
 *       by the velocity over the contact's age. Missing any one, or on a degraded or stale track, there is
 *       no pip. An energy weapon's
 *       round speed is {@link LeadSolution#HITSCAN}, whose intercept is immediate, so for it the pip is
 *       the carried-forward position and the observer's own velocity is not needed.</li>
 *   <li>A lock in the report — a lock ring, drawn by the one lock component.</li>
 *   <li>A position (the distance to it) or a range band (the bucket) — the range tag; and a closing
 *       rate when the position, the velocity and the observer's own velocity are all known.</li>
 * </ul>
 * A contact outside the view gets a {@link OverlayMark.Kind#CHEVRON} on the view's edge instead.
 *
 * <p><b>Nothing here can tell a decoy from a ship.</b> The decision reads {@link OverlayContact}, which
 * carries only disclosed values, the contact's own state and age, and this seat's lock and
 * designation; {@code TacticalOverlayDecoyTest} proves equal inputs decide equal marks.
 *
 * <p><b>Jamming</b> washes the whole view with noise whose amount is a function of the seat's own
 * {@code InterferenceBand} alone. The band names no direction, so there is no sector to wash; and
 * because the wash reads nothing but the band, it cannot hint at a contact the jamming withheld.
 *
 * <p><b>Cost.</b> {@link #compute} is O(contacts), bounded by {@code ContactPayloadCodec.MAXIMUM_CONTACTS},
 * writes at most {@link OverlayFrame#DRAW_CAP} pooled marks and allocates nothing.
 */
public final class TacticalOverlay {

    /** The smallest a bracket's half-side ever is, in pixels, so a distant contact stays visible. */
    public static final double MINIMUM_HALF_SIZE = 6.0;

    /** The largest a bracket's half-side is, as a fraction of the view's height. */
    public static final double MAXIMUM_HALF_SIZE_FRACTION = 0.3;

    /**
     * The believed error radius at the tightest uncertainty band, in metres: half the 16 m banded grid.
     * Each band beyond it doubles, so the loosest of the five default bands is 128 m. A banded position's
     * own grid (13.9 m, half its diagonal) is the floor under it, so band 0 reaches 8 m only for an exact
     * (analysed) position.
     */
    public static final double TIGHTEST_ERROR_METRES = 8.0;

    /** How many times wider the loosest band's error is than the tightest's. */
    public static final double LOOSEST_TO_TIGHTEST = 16.0;

    /** How far inside the view's edge a chevron sits, in pixels. */
    public static final int EDGE_INSET = 14;

    /** How much fainter every other mark is drawn while one contact is designated. */
    public static final double MUTED_OPACITY = 0.55;

    /** How far the tag sits from its mark, in pixels. */
    public static final double TAG_GAP = 3.0;

    /** How far a chevron's tag sits inwards from the chevron, in pixels. */
    public static final double CHEVRON_TAG_OFFSET = 14.0;

    /** Ticks per re-scatter of the jamming noise: two and a half times a second at 20 ticks per second. */
    public static final int NOISE_PERIOD_TICKS = 8;

    /**
     * Elevations sampled along a bearing's vertical half-plane when drawing its strobe edge: every 7.5°
     * from the nadir to the zenith, both included, so a steeply pitched view sees the edges meet at the
     * pole rather than stop short of it.
     */
    private static final double STROBE_ELEVATION_LIMIT = 90.0;
    private static final int STROBE_SAMPLES = 25;

    /**
     * The opacity each lifecycle state draws at for a viewer who reduced motion: a fixed step per state
     * rather than a fade that keeps falling as the track ages.
     */
    private static final double DEGRADED_STEP = 0.7;
    private static final double STALE_STEP = 0.45;

    /**
     * The most client ticks a held report's age is carried forward by: twice the server's 20-tick refresh of
     * a report that changed only by age, so an ordinary wait is covered and a stalled stream is not.
     */
    public static final int MAXIMUM_REPORT_HOLD_TICKS = 40;

    /**
     * How strongly a mark is drawn when the view cannot see the believed position directly: through the
     * viewer's own hull, most often. It is still drawn, because it still says where the contact is, but
     * faintly enough that it is never mistaken for a bracket on a ship in plain sight.
     */
    public static final double OCCLUDED_OPACITY = 0.35;

    /** At or inside this range a mark's depth cue is full: heaviest and brightest (ADR-0078 D5). */
    public static final double DEPTH_NEAR_METRES = 150.0;

    /** At or beyond this range a mark's depth cue is empty: lightest and faintest. */
    public static final double DEPTH_FAR_METRES = 4_000.0;

    /** How much of its opacity the farthest undesignated mark keeps. */
    public static final double DEPTH_OPACITY_FLOOR = 0.6;

    /** How much of its opacity the farthest designated mark keeps: the target never fades far. */
    public static final double DEPTH_OPACITY_FLOOR_SELECTED = 0.85;

    /**
     * The depth cue of a believed range: one near, zero far, falling with the logarithm of the range in
     * between, so the cue changes as much from 200 m to 400 m as from 1 km to 2 km.
     *
     * @param metres the range to the believed position
     * @return 0 to 1
     */
    public static double depthCueOf(double metres) {
        if (!(metres > DEPTH_NEAR_METRES)) {
            return Double.isNaN(metres) ? 0.0 : 1.0;
        }
        if (metres >= DEPTH_FAR_METRES) {
            return 0.0;
        }
        return 1.0 - Math.log(metres / DEPTH_NEAR_METRES) / Math.log(DEPTH_FAR_METRES / DEPTH_NEAR_METRES);
    }

    /**
     * The radius, in metres, a positioned contact's bracket is drawn at (ADR-0078 D5): the disclosed
     * hull's half-size, so the corners sit on the ship's bounds and scale with its range, or the seat's
     * believed error radius when that is larger — a loose fix is never drawn as a crisp box around a hull
     * in the wrong place. When the hull box is projected the bracket is instead the box's farthest
     * projected corner plus the error radius, since a cube seen corner-on reaches past its half-size and
     * the hull could be anywhere within the error of where it is drawn.
     *
     * @param contact the contact
     * @return metres
     */
    public static double bracketRadiusMetres(OverlayContact contact) {
        double error = errorRadiusMetres(contact);
        double hull = contact.hullRadiusMetres();
        return Double.isNaN(hull) ? error : Math.max(error, hull);
    }

    private TacticalOverlay() {
    }

    /**
     * Whether the view's line of sight to a world position is blocked, asked once per positioned mark.
     * Engine-free, so the decision stays testable; the seated view answers it with a short ray through
     * the client's own level ({@code OverlayLineOfSight}), and a surface with nothing to ask — a
     * viewscreen, whose camera sits outside the hull — uses {@link #CLEAR}.
     */
    @FunctionalInterface
    public interface LineOfSight {

        /** Nothing is ever in the way. */
        LineOfSight CLEAR = (worldX, worldY, worldZ) -> false;

        /**
         * @param worldX metres east
         * @param worldY metres up
         * @param worldZ metres south
         * @return true when something solid lies between the eye and that position
         */
        boolean blocked(double worldX, double worldY, double worldZ);
    }

    /**
     * How many ticks a contact's believed position is carried forward along its believed velocity to say
     * where it is <em>now</em>: its age when the report was built plus the client ticks the report has
     * been held (capped at {@link #MAXIMUM_REPORT_HOLD_TICKS}), for a live track with a disclosed
     * velocity; zero otherwise.
     *
     * <p>The bracket, the range tag and the closing rate are all measured from the carried-forward
     * position, so a fast contact's box stays on the contact between reports instead of trailing it by
     * its age. A degraded or stale track is not carried: the server has said the estimate is going bad,
     * and moving a dashed box on at its last velocity would be a guess.
     *
     * @param contact the contact
     * @param reportHeldTicks client ticks since the report arrived, not negative
     * @return ticks
     */
    public static int carryTicks(OverlayContact contact, int reportHeldTicks) {
        Objects.requireNonNull(contact, "contact");
        if (!contact.velocityKnown() || contact.dashed()) {
            return 0;
        }
        return contact.ageTicks() + Math.min(Math.max(0, reportHeldTicks), MAXIMUM_REPORT_HOLD_TICKS);
    }

    /**
     * The overlay for one view and one report: the whole decision, allocating, for a caller that wants a
     * list and a test that wants a pure function.
     *
     * @param pose the view
     * @param report the seat's own Science report
     * @param config the viewer's accessibility settings
     * @param roundSpeed the fire-control mount's round speed in metres per second, or
     *     {@link LeadSolution#HITSCAN}; empty while there is no mount — in which case no lead pip is drawn
     * @return the marks, most important first
     */
    public static List<OverlayMark> marksOf(
            ViewPose pose, ScienceProjection report, AccessibilityConfig config, OptionalDouble roundSpeed) {
        Objects.requireNonNull(roundSpeed, "roundSpeed");
        OverlayFrame frame = new OverlayFrame();
        compute(pose, OverlayContacts.of(report), config, roundSpeed.orElse(Double.NaN), 0L, frame);
        return frame.snapshot();
    }

    /**
     * Decides one frame into a pooled {@link OverlayFrame}, allocating nothing.
     *
     * @param pose the view
     * @param contacts the report, decoded once by {@link OverlayContacts#of}
     * @param config the viewer's accessibility settings
     * @param roundSpeed the fire-control mount's round speed in metres per second,
     *     {@link LeadSolution#HITSCAN} for an energy weapon, or NaN when there is no mount
     * @param tick the client tick, which moves the jamming noise
     * @param out receives the frame
     */
    public static void compute(
            ViewPose pose, OverlayContacts contacts, AccessibilityConfig config, double roundSpeed, long tick,
            OverlayFrame out) {
        compute(pose, contacts, config, roundSpeed, tick, 0, out);
    }

    /**
     * Decides one frame into a pooled {@link OverlayFrame}, allocating nothing, for a report the client
     * has already held for a while.
     *
     * <p>A contact's {@code ageTicks} is its age when the server built the report. The server holds back
     * a report that would differ only by age, and the report then waits on the client until the next
     * one, so by the time a frame is drawn the believed position is older than the report says. The pip
     * is carried forward over both, the client's share capped at {@link #MAXIMUM_REPORT_HOLD_TICKS}: a
     * seat whose reports have stopped arriving is not led further and further into the dark.
     *
     * @param pose the view
     * @param contacts the report, decoded once by {@link OverlayContacts#of}
     * @param config the viewer's accessibility settings
     * @param roundSpeed the fire-control mount's round speed in metres per second,
     *     {@link LeadSolution#HITSCAN} for an energy weapon, or NaN when there is no mount
     * @param tick the client tick, which moves the jamming noise
     * @param reportHeldTicks client ticks since the report arrived, not negative
     * @param out receives the frame
     */
    public static void compute(
            ViewPose pose, OverlayContacts contacts, AccessibilityConfig config, double roundSpeed, long tick,
            int reportHeldTicks, OverlayFrame out) {
        compute(pose, contacts, config, roundSpeed, tick, reportHeldTicks, LineOfSight.CLEAR, out);
    }

    /**
     * Decides one frame, as {@link #compute(ViewPose, OverlayContacts, AccessibilityConfig, double, long, int,
     * OverlayFrame)} does, for a view that may not see every believed position directly: a positioned
     * mark whose line of sight is blocked is drawn {@link OverlayMark#occluded() occluded}.
     *
     * @param pose the view
     * @param contacts the report, decoded once by {@link OverlayContacts#of}
     * @param config the viewer's accessibility settings
     * @param roundSpeed the fire-control mount's round speed, {@link LeadSolution#HITSCAN}, or NaN
     * @param tick the client tick, which moves the jamming noise
     * @param reportHeldTicks client ticks since the report arrived, not negative
     * @param sight what the view's line of sight is blocked by
     * @param out receives the frame
     */
    public static void compute(
            ViewPose pose, OverlayContacts contacts, AccessibilityConfig config, double roundSpeed, long tick,
            int reportHeldTicks, LineOfSight sight, OverlayFrame out) {
        Objects.requireNonNull(sight, "sight");
        if (reportHeldTicks < 0) {
            throw new IllegalArgumentException("a report cannot be held for negative time, got " + reportHeldTicks);
        }
        int heldTicks = Math.min(reportHeldTicks, MAXIMUM_REPORT_HOLD_TICKS);
        Objects.requireNonNull(pose, "pose");
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(out, "out");
        out.reset();
        out.interference = contacts.jamming().band();
        out.speckles = contacts.jamming().speckles();
        out.noiseSeed = config.motionReduced() || config.flashReduced() ? 0L : tick / NOISE_PERIOD_TICKS;
        List<OverlayContact> all = contacts.contacts();
        // Sorted by priority, so a designation, if there is one, is first. Only a designation the view
        // can draw steps the others back: a designated contact that went LOST has no mark to emphasise.
        boolean anySelected = !all.isEmpty() && all.get(0).selected() && all.get(0).drawable();
        for (int index = 0; index < all.size(); index++) {
            OverlayContact contact = all.get(index);
            if (!contact.drawable()) {
                continue;
            }
            if (out.full()) {
                out.hidden++;
                continue;
            }
            OverlayMark mark = out.next();
            decideCommon(mark, contact, config, anySelected);
            if (contact.positioned()) {
                placePositioned(mark, contact, pose, roundSpeed, heldTicks, sight, out);
            } else {
                placeBearingOnly(mark, contact, pose, out);
            }
        }
    }

    private static void decideCommon(
            OverlayMark mark, OverlayContact contact, AccessibilityConfig config, boolean anySelected) {
        mark.token = contact.token();
        mark.relation = contact.relation().orElse(null);
        mark.colourState = colourStateOf(mark.relation);
        mark.argb = ConsolePalette.stateArgb(mark.colourState, config);
        mark.emphasis = contact.selected()
                ? OverlayMark.Emphasis.SELECTED
                : anySelected ? OverlayMark.Emphasis.MUTED : OverlayMark.Emphasis.NORMAL;
        double fade = fadeOf(contact, config);
        mark.opacity = mark.emphasis == OverlayMark.Emphasis.MUTED ? fade * MUTED_OPACITY : fade;
        mark.dashed = contact.dashed();
        mark.lock = contact.lock().orElse(null);
        mark.lockProgressPermille = contact.lockProgressPermille();
        if (contact.ranged()) {
            mark.range = OverlayMark.Range.BAND;
            mark.rangeBucket = contact.rangeBucket();
            mark.rangeBucketCount = contact.rangeBucketCount();
        }
    }

    /**
     * The console state a relation is coloured as. An undisclosed relation is UNKNOWN — never neutral,
     * which would be a claim nobody sent.
     *
     * @param relation the disclosed relation, or null
     * @return the state whose colour the mark is drawn in
     */
    public static ConsoleState colourStateOf(IffRelation relation) {
        if (relation == null) {
            return ConsoleState.UNKNOWN_AFFILIATION;
        }
        return switch (relation) {
            case HOSTILE -> ConsoleState.HOSTILE;
            case SUSPECT -> ConsoleState.WARNING;
            case NEUTRAL -> ConsoleState.NEUTRAL;
            case FRIENDLY -> ConsoleState.FRIENDLY;
        };
    }

    /**
     * How strongly a contact is drawn for its age. The age fade is {@code ContactPlotPresentation}'s
     * own, so the plot and the overlay fade a track alike. A viewer who reduced motion gets a fixed step
     * per lifecycle state instead, so nothing on the overlay keeps dimming while they watch.
     */
    static double fadeOf(OverlayContact contact, AccessibilityConfig config) {
        if (!config.motionReduced()) {
            return ContactPlotPresentation.fadeOf(contact.ageTicks());
        }
        return switch (contact.state()) {
            case DEGRADED -> DEGRADED_STEP;
            case STALE, LOST -> STALE_STEP;
            default -> 1.0;
        };
    }

    /**
     * The radius, in metres, inside which the seat believes the contact is: the larger of the
     * disclosed position's own grid (half its diagonal) and the seat's uncertainty band. Band {@code b}
     * of {@code n} is {@link #TIGHTEST_ERROR_METRES} × {@link #LOOSEST_TO_TIGHTEST}^(b / (n − 1)).
     *
     * <p>The band is the one the server derives from the disclosed tier and confidence alone
     * ({@code ScanProgressProjection.uncertaintyBandOf}), deliberately not from range, so sizing a
     * bracket by it cannot leak the range the band was designed to withhold.
     *
     * @param contact the contact
     * @return the error radius, metres
     */
    public static double errorRadiusMetres(OverlayContact contact) {
        int count = contact.uncertaintyBandCount();
        double through = count <= 1 ? 0.0 : contact.uncertaintyBand() / (double) (count - 1);
        double band = TIGHTEST_ERROR_METRES * Math.pow(LOOSEST_TO_TIGHTEST, through);
        double grid = contact.positionQuantumMetres() * Math.sqrt(3.0) / 2.0;
        return Math.max(band, grid);
    }

    /**
     * Whether a fix is loose enough to be drawn broken: the looser half of the band scale, the middle band
     * excluded when there is one.
     *
     * @param contact the contact
     * @return true for bands {@code b} with {@code 2b >= n}: of the five default bands, loose, wide and
     *     vague
     */
    public static boolean fuzzy(OverlayContact contact) {
        return contact.uncertaintyBand() * 2 >= contact.uncertaintyBandCount();
    }

    private static void placePositioned(
            OverlayMark mark, OverlayContact contact, ViewPose pose, double roundSpeed, int heldTicks,
            LineOfSight sight, OverlayFrame out) {
        ViewProjection.ViewPoint point = out.scratchA;
        // Where the contact is believed to be now: the disclosed position carried forward along its
        // disclosed velocity over its age (carryTicks). The bracket, the range and the closing rate are all
        // measured from here, so a fast contact's box does not trail it by the age of the fix.
        int carry = carryTicks(contact, heldTicks);
        double nowX = LeadSolution.extrapolated(contact.positionX(), contact.velocityX(), carry);
        double nowY = LeadSolution.extrapolated(contact.positionY(), contact.velocityY(), carry);
        double nowZ = LeadSolution.extrapolated(contact.positionZ(), contact.velocityZ(), carry);
        double offsetX = nowX - pose.eyeX();
        double offsetY = nowY - pose.eyeY();
        double offsetZ = nowZ - pose.eyeZ();
        double distance = ViewPose.length(offsetX, offsetY, offsetZ);
        // A believed position says more than a band: the tag gives the distance, and the band is not repeated.
        mark.range = OverlayMark.Range.METRES;
        mark.rangeMetres = distance;
        mark.rangeBucket = 0;
        mark.rangeBucketCount = 0;
        boolean relativeKnown = contact.velocityKnown() && pose.observerVelocityKnown();
        double relativeX = contact.velocityX() - pose.observerVelocityX();
        double relativeY = contact.velocityY() - pose.observerVelocityY();
        double relativeZ = contact.velocityZ() - pose.observerVelocityZ();
        if (relativeKnown && distance > 0.0) {
            mark.closing = true;
            mark.closingMetresPerSecond =
                    -ViewPose.dot(relativeX, relativeY, relativeZ, offsetX, offsetY, offsetZ) / distance;
        }
        // A round fired now is aimed from where the target is now: for an energy weapon that is the whole
        // lead (Issue #224). A hitscan intercept is immediate, so it needs no relative velocity and therefore
        // not the shooter's own either. A degraded or stale track is not led at all: the server has said the
        // estimate is going bad, and carrying it forward seconds at its last velocity would put a confident
        // diamond far from a dashed bracket.
        boolean hitscan = roundSpeed == LeadSolution.HITSCAN;
        if (contact.velocityKnown() && !contact.dashed() && (relativeKnown || hitscan)) {
            double seconds = LeadSolution.interceptSeconds(offsetX, offsetY, offsetZ, relativeX, relativeY, relativeZ,
                    roundSpeed);
            if (!Double.isNaN(seconds)
                    && ViewProjection.directionToView(pose,
                            offsetX + relativeX * seconds,
                            offsetY + relativeY * seconds,
                            offsetZ + relativeZ * seconds, point)) {
                mark.pip = true;
                mark.pipX = point.screenX;
                mark.pipY = point.screenY;
            }
        }
        if (ViewProjection.directionToView(pose, offsetX, offsetY, offsetZ, point)) {
            mark.kind = OverlayMark.Kind.BRACKET;
            mark.x = point.screenX;
            mark.y = point.screenY;
            double half = ViewProjection.pixelsAt(pose, bracketRadiusMetres(contact), point.depth);
            projectHullBox(mark, contact, pose, offsetX, offsetY, offsetZ, out);
            if (mark.hullBox) {
                // The corners are anchored to the hull's projected bounds, widened by how far the seat believes
                // the hull could be from where it is drawn: the bracket encloses every place the box could be,
                // so a shakier fix is still a bigger box around the same hull.
                half = hullExtent(mark) + ViewProjection.pixelsAt(pose, errorRadiusMetres(contact), point.depth);
            }
            mark.halfSize = Math.max(MINIMUM_HALF_SIZE, Math.min(half, pose.height() * MAXIMUM_HALF_SIZE_FRACTION));
            mark.fuzzy = fuzzy(contact);
            mark.depthCue = depthCueOf(distance);
            mark.depthOpacity = depthOpacity(mark);
            mark.tagX = mark.x + mark.halfSize + TAG_GAP;
            mark.tagY = mark.y - mark.halfSize;
            if (sight.blocked(nowX, nowY, nowZ)) {
                mark.occluded = true;
                mark.opacity *= OCCLUDED_OPACITY;
                mark.pip = false;
            }
            return;
        }
        mark.kind = OverlayMark.Kind.CHEVRON;
        mark.chevronPositional = true;
        mark.depthCue = depthCueOf(distance);
        placeChevron(pose, point.right, point.up, point.depth, mark);
    }

    /**
     * How far the projected hull box's farthest corner lies from the mark's centre. A distance, not an
     * across-or-down reach, so a bracket this big encloses the box and does not change size as the view
     * rolls: a roll turns the picture about its centre, which moves the corners but keeps their distances.
     */
    private static double hullExtent(OverlayMark mark) {
        double extent = 0.0;
        for (int corner = 0; corner < 8; corner++) {
            extent = Math.max(extent, Math.hypot(mark.hullX[corner] - mark.x, mark.hullY[corner] - mark.y));
        }
        return extent;
    }

    /**
     * How much of its opacity a bracket keeps at its depth cue: the floor far, all of it near.
     *
     * @param mark the mark, its emphasis and depth cue decided
     * @return 0 to 1
     */
    public static double depthOpacity(OverlayMark mark) {
        double floor = mark.emphasis == OverlayMark.Emphasis.SELECTED
                ? DEPTH_OPACITY_FLOOR_SELECTED
                : DEPTH_OPACITY_FLOOR;
        return floor + (1.0 - floor) * mark.depthCue;
    }

    /**
     * Projects the hull box: a world-aligned cube as big as the disclosed hull, centred on the believed
     * position. Its perspective is what makes the mark read as a thing in the world rather than a square
     * stuck on the glass — the near face larger than the far one, and the box turning as the view does.
     * Drawn only when every corner is in front of the eye.
     */
    private static void projectHullBox(OverlayMark mark, OverlayContact contact, ViewPose pose, double offsetX,
            double offsetY, double offsetZ, OverlayFrame out) {
        double radius = contact.hullRadiusMetres();
        if (Double.isNaN(radius)) {
            return;
        }
        ViewProjection.ViewPoint corner = out.scratchB;
        for (int index = 0; index < 8; index++) {
            double x = offsetX + ((index & 1) == 0 ? -radius : radius);
            double y = offsetY + ((index & 2) == 0 ? -radius : radius);
            double z = offsetZ + ((index & 4) == 0 ? -radius : radius);
            ViewProjection.directionToView(pose, x, y, z, corner);
            if (!corner.inFront) {
                mark.hullBox = false;
                return;
            }
            mark.hullX[index] = corner.screenX;
            mark.hullY[index] = corner.screenY;
        }
        mark.hullBox = true;
    }

    private static void placeBearingOnly(OverlayMark mark, OverlayContact contact, ViewPose pose, OverlayFrame out) {
        ViewProjection.ViewPoint point = out.scratchA;
        mark.fromEdgeVisible = strobeEdge(pose, contact.bearingFromDegrees(), out, point);
        if (mark.fromEdgeVisible) {
            mark.fromX1 = out.clipped[0];
            mark.fromY1 = out.clipped[1];
            mark.fromX2 = out.clipped[2];
            mark.fromY2 = out.clipped[3];
        }
        mark.toEdgeVisible = strobeEdge(pose, contact.bearingToDegrees(), out, point);
        if (mark.toEdgeVisible) {
            mark.toX1 = out.clipped[0];
            mark.toY1 = out.clipped[1];
            mark.toX2 = out.clipped[2];
            mark.toY2 = out.clipped[3];
        }
        double middle = (contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0;
        boolean middleOnScreen = horizon(pose, middle, point);
        boolean inSector = viewInSector(pose, contact.bearingFromDegrees(), contact.bearingToDegrees());
        if (!mark.fromEdgeVisible && !mark.toEdgeVisible && !middleOnScreen && !inSector) {
            mark.kind = OverlayMark.Kind.CHEVRON;
            mark.chevronPositional = false;
            placeChevron(pose, point.right, point.up, point.depth, mark);
            return;
        }
        mark.kind = OverlayMark.Kind.STROBE;
        if (middleOnScreen) {
            mark.x = point.screenX;
            mark.y = point.screenY;
        } else if (mark.fromEdgeVisible || mark.toEdgeVisible) {
            // The label rides the visible edge nearest the view's middle row.
            boolean from = mark.fromEdgeVisible;
            double x1 = from ? mark.fromX1 : mark.toX1;
            double y1 = from ? mark.fromY1 : mark.toY1;
            double x2 = from ? mark.fromX2 : mark.toX2;
            double y2 = from ? mark.fromY2 : mark.toY2;
            double midRow = pose.height() / 2.0;
            double along = Math.abs(y2 - y1) < 1e-9 ? 0.5 : Math.max(0.0, Math.min(1.0, (midRow - y1) / (y2 - y1)));
            mark.x = x1 + (x2 - x1) * along;
            mark.y = y1 + (y2 - y1) * along;
        } else {
            // The sector is wider than the view and the view looks into it: the contact could be
            // anywhere in front, so the label sits at the middle rather than at a guessed point.
            mark.x = pose.width() / 2.0;
            mark.y = pose.height() / 2.0;
        }
        mark.tagX = mark.x + TAG_GAP;
        mark.tagY = mark.y + TAG_GAP;
    }

    /**
     * Places a chevron on the view's edge, pointing the way to turn. The direction is the offset's own
     * right and up components, which say "turn right" or "look up" whether the contact is in front of
     * the eye or behind it; a contact dead astern points down, as a reminder to turn around.
     */
    static void placeChevron(ViewPose pose, double right, double up, double depth, OverlayMark mark) {
        double dx = right;
        double dy = -up;
        double length = Math.hypot(dx, dy);
        if (length < 1e-9) {
            dx = 0.0;
            dy = 1.0;
            length = 1.0;
        }
        dx /= length;
        dy /= length;
        double centreX = pose.width() / 2.0;
        double centreY = pose.height() / 2.0;
        double halfX = Math.max(1.0, centreX - EDGE_INSET);
        double halfY = Math.max(1.0, centreY - EDGE_INSET);
        double reachX = Math.abs(dx) < 1e-12 ? Double.POSITIVE_INFINITY : halfX / Math.abs(dx);
        double reachY = Math.abs(dy) < 1e-12 ? Double.POSITIVE_INFINITY : halfY / Math.abs(dy);
        double reach = Math.min(reachX, reachY);
        mark.x = centreX + dx * reach;
        mark.y = centreY + dy * reach;
        mark.chevronAngle = Math.atan2(dy, dx);
        mark.chevronBehind = depth <= ViewProjection.NEAR_METRES;
        // The tag sits inwards of the chevron; on the right-hand side it ends there rather than starting
        // there, so it lies inside the view instead of across the chevron.
        mark.tagRightAligned = dx > 0.0;
        mark.tagX = mark.x - dx * CHEVRON_TAG_OFFSET - (mark.tagRightAligned ? CHEVRON_TAG_OFFSET : 0.0);
        mark.tagY = mark.y - dy * CHEVRON_TAG_OFFSET - OverlayMark.CHEVRON_FOOTPRINT / 2.0;
    }

    /**
     * Projects one bearing's vertical half-plane — every elevation along that compass bearing — onto
     * the view, and clips it to the viewport. A plane through the eye projects to a straight line, so
     * the first and last sampled points in front of the eye bound the whole visible part of it.
     *
     * @return whether any of it crosses the view; the clipped segment is left in {@code out.clipped}
     */
    private static boolean strobeEdge(ViewPose pose, double bearingDegrees, OverlayFrame out,
            ViewProjection.ViewPoint point) {
        double radians = Math.toRadians(bearingDegrees);
        double east = Math.sin(radians);
        double south = -Math.cos(radians);
        boolean found = false;
        double firstX = 0.0;
        double firstY = 0.0;
        double lastX = 0.0;
        double lastY = 0.0;
        for (int sample = 0; sample < STROBE_SAMPLES; sample++) {
            double elevation = Math.toRadians(
                    -STROBE_ELEVATION_LIMIT + 2.0 * STROBE_ELEVATION_LIMIT * sample / (STROBE_SAMPLES - 1));
            double horizontal = Math.cos(elevation);
            ViewProjection.directionToView(
                    pose, east * horizontal, Math.sin(elevation), south * horizontal, point);
            if (!point.inFront) {
                continue;
            }
            if (!found) {
                firstX = point.screenX;
                firstY = point.screenY;
                found = true;
            }
            lastX = point.screenX;
            lastY = point.screenY;
        }
        if (!found) {
            return false;
        }
        return clip(firstX, firstY, lastX, lastY, pose.width(), pose.height(), out.clipped);
    }

    /** Where a bearing meets the horizon on the view; the offsets are left in {@code point} either way. */
    private static boolean horizon(ViewPose pose, double bearingDegrees, ViewProjection.ViewPoint point) {
        double radians = Math.toRadians(bearingDegrees);
        return ViewProjection.directionToView(pose, Math.sin(radians), 0.0, -Math.cos(radians), point);
    }

    /** Whether the view's own compass heading lies inside a bearing sector. */
    private static boolean viewInSector(ViewPose pose, double fromDegrees, double toDegrees) {
        double east = pose.forwardX();
        double south = pose.forwardZ();
        if (Math.hypot(east, south) < 1e-9) {
            // Looking straight up or down: every bearing's half-plane passes through the view.
            return true;
        }
        double heading = Math.toDegrees(Math.atan2(east, -south));
        if (heading < 0.0) {
            heading += 360.0;
        }
        return heading >= fromDegrees && heading <= toDegrees;
    }

    /**
     * Liang–Barsky: clips a segment to {@code [0, width] × [0, height]}.
     *
     * @return whether any of the segment is inside; the clipped ends are written to {@code clipped}
     */
    static boolean clip(double x1, double y1, double x2, double y2, int width, int height, double[] clipped) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double[] range = clipped;
        range[0] = 0.0;
        range[1] = 1.0;
        if (!clipEdge(-dx, x1, range) || !clipEdge(dx, width - x1, range)
                || !clipEdge(-dy, y1, range) || !clipEdge(dy, height - y1, range)) {
            return false;
        }
        double enter = range[0];
        double leave = range[1];
        clipped[0] = x1 + dx * enter;
        clipped[1] = y1 + dy * enter;
        clipped[2] = x1 + dx * leave;
        clipped[3] = y1 + dy * leave;
        return true;
    }

    /** One Liang–Barsky edge test, narrowing the parameter range held in {@code range[0..1]}. */
    private static boolean clipEdge(double p, double q, double[] range) {
        if (p == 0.0) {
            return q >= 0.0;
        }
        double t = q / p;
        if (p < 0.0) {
            range[0] = Math.max(range[0], t);
        } else {
            range[1] = Math.min(range[1], t);
        }
        return range[0] <= range[1];
    }

    /**
     * One jamming speckle's position along one axis: a hash of the frame's seed and the speckle's index,
     * so the wash is spread evenly over the whole view and depends on nothing but the seed and the
     * band's speckle count.
     *
     * @param seed the frame's {@link OverlayFrame#noiseSeed}
     * @param index the speckle, 0 to {@link OverlayFrame#speckles} − 1
     * @param axis 0 for x, 1 for y
     * @param extent the viewport's size along that axis, positive
     * @return the pixel coordinate, 0 to {@code extent} − 1
     */
    public static int speckle(long seed, int index, int axis, int extent) {
        long mixed = seed * 0x9E3779B97F4A7C15L + index * 0xBF58476D1CE4E5B9L + axis * 0x94D049BB133111EBL;
        mixed = (mixed ^ (mixed >>> 30)) * 0xBF58476D1CE4E5B9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94D049BB133111EBL;
        mixed ^= mixed >>> 31;
        return (int) Math.floorMod(mixed, (long) Math.max(1, extent));
    }
}
