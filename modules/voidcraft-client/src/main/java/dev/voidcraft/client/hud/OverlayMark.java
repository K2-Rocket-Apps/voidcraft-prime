package dev.voidcraft.client.hud;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.Objects;
import java.util.Optional;

/**
 * One contact's mark on the conformal overlay, decided: what shape it is, where it goes on the view,
 * what colour and weight, and what is attached to it.
 *
 * <p><b>Every shape states how much the crew knows.</b>
 * <ul>
 *   <li>A {@link Kind#BRACKET} is a believed position: the report disclosed
 *       {@code ESTIMATED_POSITION}, and the box is as large as the seat's own uncertainty
 *       ({@link #halfSize}) — a loose fix is a big, {@link #fuzzy} box, never a crisp one in the wrong
 *       place.</li>
 *   <li>A {@link Kind#STROBE} is a bearing without a position: two lines through the view along the
 *       edges of the disclosed bearing sector, and no box, because nothing says where along them the
 *       contact is.</li>
 *   <li>A {@link Kind#CHEVRON} is a contact outside the view, clamped to its edge and pointing the way
 *       to turn ({@link #chevronAngle}). A filled chevron has a position ({@link #chevronPositional});
 *       a hollow one only a bearing.</li>
 * </ul>
 * Attachments follow the same rule: a lead pip exists only with a disclosed velocity, a known round
 * speed and a known observer velocity; a closing rate only with a disclosed position and velocity
 * and a known observer velocity; a colour other than UNKNOWN only with a disclosed relation.
 *
 * <p><b>Pooled.</b> The overlay is recomputed every frame, and a frame must not allocate, so marks
 * live in an {@link OverlayFrame} and are overwritten in place. That is why this is a class with
 * package-private setters rather than a record. {@link #equals} compares every field, and
 * {@link #sameAppearance} every field but the token — the comparison the decoy tests make, since a
 * decoy and a ship necessarily carry different tokens.
 */
public final class OverlayMark {

    /** What shape a mark is, which is what it says about the crew's knowledge. */
    public enum Kind {

        /** A believed position, boxed as wide as the fix is loose. */
        BRACKET,

        /** A bearing with no position: lines along the sector's edges, and no box. */
        STROBE,

        /** A contact outside the view: a chevron on its edge, pointing towards it. */
        CHEVRON
    }

    /** How strongly a mark is drawn relative to the others. */
    public enum Emphasis {

        /** The seat's own designated target. */
        SELECTED,

        /** Nothing is designated, so every mark is drawn alike. */
        NORMAL,

        /** Something else is designated; this mark steps back. */
        MUTED
    }

    /** What the range tag can say. */
    public enum Range {

        /** Neither a position nor a range band was disclosed. */
        NONE,

        /** A believed position: the distance to it in metres. */
        METRES,

        /** Only a range band: the bucket, never a number inside it. */
        BAND
    }

    Kind kind = Kind.BRACKET;
    ContactToken token;
    IffRelation relation;
    ConsoleState colourState = ConsoleState.UNKNOWN_AFFILIATION;
    int argb;
    Emphasis emphasis = Emphasis.NORMAL;
    double opacity;
    boolean dashed;
    boolean fuzzy;
    boolean occluded;
    double x;
    double y;
    double halfSize;
    boolean fromEdgeVisible;
    double fromX1;
    double fromY1;
    double fromX2;
    double fromY2;
    boolean toEdgeVisible;
    double toX1;
    double toY1;
    double toX2;
    double toY2;
    double chevronAngle;
    boolean chevronPositional;
    boolean chevronBehind;
    boolean pip;
    double pipX;
    double pipY;
    LockState lock;
    int lockProgressPermille;
    Range range = Range.NONE;
    double rangeMetres;
    int rangeBucket;
    int rangeBucketCount;
    boolean closing;
    double closingMetresPerSecond;
    double tagX;
    double tagY;
    boolean tagRightAligned;
    double depthCue;
    double depthOpacity = 1.0;
    boolean hullBox;
    final double[] hullX = new double[8];
    final double[] hullY = new double[8];

    /** Half the side of the square a chevron occupies, which a tag must not cover. */
    public static final double CHEVRON_FOOTPRINT = 10.0;

    /** Half the side of the square a strobe's label point occupies. */
    public static final double STROBE_FOOTPRINT = 3.0;

    OverlayMark() {
    }

    /** Resets every field, so a pooled mark carries nothing over from the frame before. */
    void clear() {
        kind = Kind.BRACKET;
        token = null;
        relation = null;
        colourState = ConsoleState.UNKNOWN_AFFILIATION;
        argb = 0;
        emphasis = Emphasis.NORMAL;
        opacity = 0.0;
        dashed = false;
        fuzzy = false;
        occluded = false;
        x = 0.0;
        y = 0.0;
        halfSize = 0.0;
        fromEdgeVisible = false;
        fromX1 = 0.0;
        fromY1 = 0.0;
        fromX2 = 0.0;
        fromY2 = 0.0;
        toEdgeVisible = false;
        toX1 = 0.0;
        toY1 = 0.0;
        toX2 = 0.0;
        toY2 = 0.0;
        chevronAngle = 0.0;
        chevronPositional = false;
        chevronBehind = false;
        pip = false;
        pipX = 0.0;
        pipY = 0.0;
        lock = null;
        lockProgressPermille = 0;
        range = Range.NONE;
        rangeMetres = 0.0;
        rangeBucket = 0;
        rangeBucketCount = 0;
        closing = false;
        closingMetresPerSecond = 0.0;
        tagX = 0.0;
        tagY = 0.0;
        tagRightAligned = false;
        depthCue = 0.0;
        depthOpacity = 1.0;
        hullBox = false;
        java.util.Arrays.fill(hullX, 0.0);
        java.util.Arrays.fill(hullY, 0.0);
    }

    /** @return the mark's shape */
    public Kind kind() {
        return kind;
    }

    /** @return the observer's opaque handle on the contact, drawn as its number */
    public ContactToken token() {
        return token;
    }

    /** @return the disclosed relation; empty is UNKNOWN */
    public Optional<IffRelation> relation() {
        return Optional.ofNullable(relation);
    }

    /** @return whether a relation was disclosed at all; the allocation-free form of {@link #relation} */
    public boolean identified() {
        return relation != null;
    }

    /** @return the disclosed relation, or null for UNKNOWN; for a render loop that must not allocate */
    public IffRelation relationOrNull() {
        return relation;
    }

    /** @return the console state the mark's colour is drawn from */
    public ConsoleState colourState() {
        return colourState;
    }

    /** @return the mark's colour in the viewer's palette, opaque, before {@link #opacity} */
    public int argb() {
        return argb;
    }

    /** @return how strongly the mark is drawn relative to the others */
    public Emphasis emphasis() {
        return emphasis;
    }

    /** @return how opaque to draw the mark, 0 to 1: age fade and emphasis combined */
    public double opacity() {
        return opacity;
    }

    /** @return whether to draw the mark's lines dashed: a degraded or stale track */
    public boolean dashed() {
        return dashed;
    }

    /** @return whether the bracket is loose enough to be drawn broken rather than crisp */
    public boolean fuzzy() {
        return fuzzy;
    }

    /**
     * Whether the view cannot see the believed position directly: something solid — most often the
     * viewer's own hull — lies between the eye and it. The mark is still where the contact is believed
     * to be, but it is drawn ghosted, so a bracket seen through a bulkhead is not mistaken for one on
     * a ship the viewer can actually see (ADR-0066 D5).
     *
     * @return true when the line of sight to the believed position is blocked
     */
    public boolean occluded() {
        return occluded;
    }

    /**
     * Whether the mark carries words: a tag (or the designated target's card) beside it, and a tick on
     * the range ladder. Every mark does but one seen through the viewer's own hull (ADR-0078 D5): behind
     * a bulkhead the words would float over whatever the eye does see — on a bridge, the main viewscreen,
     * whose picture already carries the same contact's tag on target — so there it keeps its faint
     * bracket and lock ring and nothing else. The seat's own read-out still names the designated target.
     *
     * @return true unless the line of sight to the believed position is blocked
     */
    public boolean worded() {
        return !occluded;
    }

    /** @return the mark's centre (bracket), label anchor (strobe) or tip (chevron), pixels from the left */
    public double x() {
        return x;
    }

    /** @return the same point, pixels from the top */
    public double y() {
        return y;
    }

    /** @return half the bracket's side in pixels; zero for the other kinds */
    public double halfSize() {
        return halfSize;
    }

    /** @return whether the strobe's first sector edge crosses the view */
    public boolean fromEdgeVisible() {
        return fromEdgeVisible;
    }

    /** @return the first sector edge's start, pixels from the left */
    public double fromX1() {
        return fromX1;
    }

    /** @return the first sector edge's start, pixels from the top */
    public double fromY1() {
        return fromY1;
    }

    /** @return the first sector edge's end, pixels from the left */
    public double fromX2() {
        return fromX2;
    }

    /** @return the first sector edge's end, pixels from the top */
    public double fromY2() {
        return fromY2;
    }

    /** @return whether the strobe's second sector edge crosses the view */
    public boolean toEdgeVisible() {
        return toEdgeVisible;
    }

    /** @return the second sector edge's start, pixels from the left */
    public double toX1() {
        return toX1;
    }

    /** @return the second sector edge's start, pixels from the top */
    public double toY1() {
        return toY1;
    }

    /** @return the second sector edge's end, pixels from the left */
    public double toX2() {
        return toX2;
    }

    /** @return the second sector edge's end, pixels from the top */
    public double toY2() {
        return toY2;
    }

    /** @return the way the chevron points, radians clockwise from screen right (y runs down) */
    public double chevronAngle() {
        return chevronAngle;
    }

    /** @return whether the off-screen contact has a believed position, or only a bearing */
    public boolean chevronPositional() {
        return chevronPositional;
    }

    /** @return whether the off-screen contact is behind the eye */
    public boolean chevronBehind() {
        return chevronBehind;
    }

    /** @return whether a lead pip is drawn */
    public boolean pip() {
        return pip;
    }

    /** @return the pip, pixels from the left */
    public double pipX() {
        return pipX;
    }

    /** @return the pip, pixels from the top */
    public double pipY() {
        return pipY;
    }

    /** @return this seat's lock on the contact, empty when it holds none */
    public Optional<LockState> lock() {
        return Optional.ofNullable(lock);
    }

    /** @return this seat's lock state, or null; for a render loop that must not allocate */
    public LockState lockOrNull() {
        return lock;
    }

    /** @return how far the seat's acquisition has got, 0 to 1000 */
    public int lockProgressPermille() {
        return lockProgressPermille;
    }

    /** @return what the range tag can say */
    public Range range() {
        return range;
    }

    /** @return the distance to the believed position, metres; meaningful only for {@link Range#METRES} */
    public double rangeMetres() {
        return rangeMetres;
    }

    /** @return the disclosed range bucket; meaningful only for {@link Range#BAND} */
    public int rangeBucket() {
        return rangeBucket;
    }

    /** @return that bucket's scale; meaningful only for {@link Range#BAND} */
    public int rangeBucketCount() {
        return rangeBucketCount;
    }

    /** @return whether a closing rate is shown */
    public boolean closing() {
        return closing;
    }

    /** @return how fast the gap is closing, metres per second, positive when closing */
    public double closingMetresPerSecond() {
        return closingMetresPerSecond;
    }

    /**
     * @return where the tag goes, pixels from the left. Before {@link OverlayTagStacker#stack} it is the
     *     anchor, which is the tag's right edge when {@link #tagRightAligned}; after stacking it is always
     *     the tag's left edge
     */
    public double tagX() {
        return tagX;
    }

    /**
     * @return whether the tag's anchor is its right edge: a chevron on the right of the view puts its tag
     *     to the chevron's left, inside the view, rather than over the chevron
     */
    public boolean tagRightAligned() {
        return tagRightAligned;
    }

    /**
     * Half the side of the square this mark occupies on the view, centred on {@link #x}, {@link #y}: what
     * no tag may cover.
     *
     * @return the half-side in pixels
     */
    public double footprint() {
        return switch (kind) {
            case BRACKET -> halfSize;
            case CHEVRON -> CHEVRON_FOOTPRINT;
            case STROBE -> STROBE_FOOTPRINT;
        };
    }

    /** @return the tag's top-left corner, pixels from the top, after stacking */
    public double tagY() {
        return tagY;
    }

    /**
     * How near the believed position is, as the depth cue the lock-on marks are drawn with (ADR-0078 D5):
     * one at {@link TacticalOverlay#DEPTH_NEAR_METRES} or nearer, zero at
     * {@link TacticalOverlay#DEPTH_FAR_METRES} or beyond. A near bracket is drawn heavier and brighter
     * than a far one, so two brackets of the same size on the glass still read as near and far.
     *
     * @return 0 to 1; zero for a mark with no believed position
     */
    public double depthCue() {
        return depthCue;
    }

    /**
     * How much of its {@link #opacity()} a bracket's lines keep at its depth: all of it near, a floor far
     * ({@link TacticalOverlay#DEPTH_OPACITY_FLOOR}, higher for the designated target). Kept apart from the
     * opacity, which says how far the overlay trusts or mutes a mark; depth says only how far away it is.
     *
     * @return 0 to 1; one for a mark that is not a bracket
     */
    public double depthOpacity() {
        return depthOpacity;
    }

    /**
     * The opacity a bracket's lines are drawn with: {@link #opacity()} times {@link #depthOpacity()}.
     *
     * @return 0 to 1
     */
    public double drawnOpacity() {
        return opacity * depthOpacity;
    }

    /**
     * Whether the hull box — the disclosed hull size drawn as a box in the world around the believed
     * position — is projected: a size was disclosed and all eight corners are in front of the eye.
     *
     * @return true when {@link #hullCornerX} and {@link #hullCornerY} are meaningful
     */
    public boolean hullBox() {
        return hullBox;
    }

    /**
     * One projected hull-box corner. Corners are numbered by their offset signs: bit 0 east, bit 1 up,
     * bit 2 south, so corners {@code i} and {@code i ^ 1}, {@code i ^ 2} and {@code i ^ 4} share an edge.
     *
     * @param corner 0 to 7
     * @return pixels from the left
     */
    public double hullCornerX(int corner) {
        return hullX[corner];
    }

    /**
     * @param corner 0 to 7
     * @return the corner, pixels from the top
     */
    public double hullCornerY(int corner) {
        return hullY[corner];
    }

    /**
     * Whether another mark looks exactly like this one, token aside: the comparison a decoy test
     * makes, since a decoy necessarily arrives under its own token.
     *
     * @param other the other mark
     * @return true when every drawn field is equal
     */
    public boolean sameAppearance(OverlayMark other) {
        Objects.requireNonNull(other, "other");
        return kind == other.kind
                && relation == other.relation
                && colourState == other.colourState
                && argb == other.argb
                && emphasis == other.emphasis
                && same(opacity, other.opacity)
                && dashed == other.dashed
                && fuzzy == other.fuzzy
                && occluded == other.occluded
                && same(x, other.x)
                && same(y, other.y)
                && same(halfSize, other.halfSize)
                && fromEdgeVisible == other.fromEdgeVisible
                && same(fromX1, other.fromX1)
                && same(fromY1, other.fromY1)
                && same(fromX2, other.fromX2)
                && same(fromY2, other.fromY2)
                && toEdgeVisible == other.toEdgeVisible
                && same(toX1, other.toX1)
                && same(toY1, other.toY1)
                && same(toX2, other.toX2)
                && same(toY2, other.toY2)
                && same(chevronAngle, other.chevronAngle)
                && chevronPositional == other.chevronPositional
                && chevronBehind == other.chevronBehind
                && pip == other.pip
                && same(pipX, other.pipX)
                && same(pipY, other.pipY)
                && lock == other.lock
                && lockProgressPermille == other.lockProgressPermille
                && range == other.range
                && same(rangeMetres, other.rangeMetres)
                && rangeBucket == other.rangeBucket
                && rangeBucketCount == other.rangeBucketCount
                && closing == other.closing
                && same(closingMetresPerSecond, other.closingMetresPerSecond)
                && same(tagX, other.tagX)
                && same(tagY, other.tagY)
                && tagRightAligned == other.tagRightAligned
                && same(depthCue, other.depthCue)
                && same(depthOpacity, other.depthOpacity)
                && hullBox == other.hullBox
                && java.util.Arrays.equals(hullX, other.hullX)
                && java.util.Arrays.equals(hullY, other.hullY);
    }

    /**
     * An independent copy, for a caller that keeps a mark past the frame it was drawn in.
     *
     * @return a new mark equal to this one
     */
    public OverlayMark copy() {
        OverlayMark copy = new OverlayMark();
        copy.copyFrom(this);
        return copy;
    }

    void copyFrom(OverlayMark other) {
        kind = other.kind;
        token = other.token;
        relation = other.relation;
        colourState = other.colourState;
        argb = other.argb;
        emphasis = other.emphasis;
        opacity = other.opacity;
        dashed = other.dashed;
        fuzzy = other.fuzzy;
        occluded = other.occluded;
        x = other.x;
        y = other.y;
        halfSize = other.halfSize;
        fromEdgeVisible = other.fromEdgeVisible;
        fromX1 = other.fromX1;
        fromY1 = other.fromY1;
        fromX2 = other.fromX2;
        fromY2 = other.fromY2;
        toEdgeVisible = other.toEdgeVisible;
        toX1 = other.toX1;
        toY1 = other.toY1;
        toX2 = other.toX2;
        toY2 = other.toY2;
        chevronAngle = other.chevronAngle;
        chevronPositional = other.chevronPositional;
        chevronBehind = other.chevronBehind;
        pip = other.pip;
        pipX = other.pipX;
        pipY = other.pipY;
        lock = other.lock;
        lockProgressPermille = other.lockProgressPermille;
        range = other.range;
        rangeMetres = other.rangeMetres;
        rangeBucket = other.rangeBucket;
        rangeBucketCount = other.rangeBucketCount;
        closing = other.closing;
        closingMetresPerSecond = other.closingMetresPerSecond;
        tagX = other.tagX;
        tagY = other.tagY;
        tagRightAligned = other.tagRightAligned;
        depthCue = other.depthCue;
        depthOpacity = other.depthOpacity;
        hullBox = other.hullBox;
        System.arraycopy(other.hullX, 0, hullX, 0, hullX.length);
        System.arraycopy(other.hullY, 0, hullY, 0, hullY.length);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof OverlayMark mark && Objects.equals(token, mark.token) && sameAppearance(mark);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, token, relation, colourState, argb, emphasis, x, y, halfSize, lock, range);
    }

    @Override
    public String toString() {
        return "OverlayMark[" + kind + " " + token + " relation=" + relation + " colour=" + colourState
                + " emphasis=" + emphasis + " opacity=" + round(opacity) + (dashed ? " dashed" : "")
                + (fuzzy ? " fuzzy" : "") + (occluded ? " occluded" : "")
                + " at=(" + round(x) + "," + round(y) + ") half=" + round(halfSize)
                + (kind == Kind.STROBE ? " edges=" + fromEdgeVisible + "/" + toEdgeVisible : "")
                + (kind == Kind.CHEVRON ? " angle=" + round(Math.toDegrees(chevronAngle))
                        + (chevronPositional ? " positional" : " bearing") + (chevronBehind ? " behind" : "") : "")
                + (pip ? " pip=(" + round(pipX) + "," + round(pipY) + ")" : "")
                + (lock != null ? " lock=" + lock + "@" + lockProgressPermille : "")
                + " range=" + range + (range == Range.METRES ? " " + round(rangeMetres) + "m" : "")
                + (range == Range.BAND ? " " + rangeBucket + "/" + rangeBucketCount : "")
                + (closing ? " closing=" + round(closingMetresPerSecond) : "") + "]";
    }

    private static boolean same(double a, double b) {
        return Double.compare(a, b) == 0;
    }

    private static String round(double value) {
        return String.valueOf(Math.round(value * 10.0) / 10.0);
    }
}
