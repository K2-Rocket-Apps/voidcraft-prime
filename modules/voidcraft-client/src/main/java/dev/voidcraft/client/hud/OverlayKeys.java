package dev.voidcraft.client.hud;

import dev.voidcraft.model.sensor.IffRelation;
import java.util.Locale;

/**
 * Every translation key the conformal overlay draws, in one place, so {@code OverlayLangKeysTest} can
 * prove each one has a string and no surface spells a word inline.
 *
 * <p>Numbers are formatted here too ({@link #rangeValue}, {@link #closingValue}), with a fixed locale,
 * because they are arguments to a translated string rather than words: the key decides the unit and
 * the wording, and the number is the same in every language.
 */
public final class OverlayKeys {

    /** A contact's label on its mark: its number. */
    public static final String LABEL = "voidcraft.overlay.label";

    /** The designated target's label, which says so. */
    public static final String LABEL_SELECTED = "voidcraft.overlay.label.selected";

    /** The range tag for a believed position under a kilometre: the metres. */
    public static final String RANGE_METRES = "voidcraft.overlay.range.metres";

    /** The range tag from a kilometre out: the kilometres, one decimal. */
    public static final String RANGE_KILOMETRES = "voidcraft.overlay.range.kilometres";

    /** The range tag when only a band was disclosed: the bucket, never a number inside it. */
    public static final String RANGE_BAND = "voidcraft.overlay.range.band";

    /** The closing rate, signed, metres per second. */
    public static final String CLOSING = "voidcraft.overlay.closing";

    /** A whole tag: label, relation cue, range, closing rate. */
    public static final String TAG = "voidcraft.overlay.tag";

    /** How many contacts the draw cap left out. */
    public static final String HIDDEN = "voidcraft.overlay.hidden";

    /** The jamming line, with the band's own word. */
    public static final String JAMMED = "voidcraft.overlay.jammed";

    /** The overlay when the seat holds nothing. */
    public static final String NONE = "voidcraft.overlay.none";

    /** The text alternative's heading. */
    public static final String LISTING_HEADING = "voidcraft.overlay.listing.heading";

    /** One text-alternative line. */
    public static final String LISTING_LINE = "voidcraft.overlay.listing.line";

    /** A disclosed bearing sector, in whole degrees. */
    public static final String LISTING_BEARING = "voidcraft.overlay.listing.bearing";

    /** No bearing disclosed. */
    public static final String LISTING_NO_BEARING = "voidcraft.overlay.listing.bearing.none";

    /** A disclosed range band. */
    public static final String LISTING_RANGE = "voidcraft.overlay.listing.range";

    /** No range band disclosed. */
    public static final String LISTING_NO_RANGE = "voidcraft.overlay.listing.range.none";

    /** How many contacts the listing had no room for. */
    public static final String LISTING_MORE = "voidcraft.overlay.listing.more";

    /** The designated target's marker in the listing. */
    public static final String LISTING_SELECTED = "voidcraft.overlay.listing.selected";

    /** The heading a viewer sees over the whole view: what the marks are, and how to look around. */
    public static final String CAPTION = "voidcraft.overlay.caption";

    /** Shape words: {@code voidcraft.overlay.shape.<shape>}. */
    public static final String SHAPE_PREFIX = "voidcraft.overlay.shape.";

    /** Freshness words: {@code voidcraft.overlay.state.<contact state>}. */
    public static final String STATE_PREFIX = "voidcraft.overlay.state.";

    /** Relation words: {@code voidcraft.overlay.relation.<relation>}, or {@link #RELATION_UNKNOWN}. */
    public static final String RELATION_PREFIX = "voidcraft.overlay.relation.";

    /** The word for an undisclosed relation. */
    public static final String RELATION_UNKNOWN = RELATION_PREFIX + "unknown";

    /** Short relation cues for the tag: {@code voidcraft.overlay.relation_short.<relation>}. */
    public static final String RELATION_SHORT_PREFIX = "voidcraft.overlay.relation_short.";

    /** The short cue for an undisclosed relation. */
    public static final String RELATION_SHORT_UNKNOWN = RELATION_SHORT_PREFIX + "unknown";

    private static final double METRES_PER_KILOMETRE = 1000.0;

    private OverlayKeys() {
    }

    /**
     * The word for a relation.
     *
     * @param relation the disclosed relation, or null when none was
     * @return its lang key; UNKNOWN for null
     */
    public static String relationKey(IffRelation relation) {
        return relation == null ? RELATION_UNKNOWN : RELATION_PREFIX + relation.name().toLowerCase(Locale.ROOT);
    }

    /**
     * The short cue for a relation, drawn on the tag so it is never told by colour alone.
     *
     * @param relation the disclosed relation, or null when none was
     * @return its lang key; UNKNOWN for null
     */
    public static String relationShortKey(IffRelation relation) {
        return relation == null
                ? RELATION_SHORT_UNKNOWN
                : RELATION_SHORT_PREFIX + relation.name().toLowerCase(Locale.ROOT);
    }

    /**
     * The key a believed distance is worded with.
     *
     * @param metres the distance
     * @return {@link #RANGE_KILOMETRES} from a kilometre out, else {@link #RANGE_METRES}
     */
    public static String rangeKey(double metres) {
        return shownMetres(metres) >= METRES_PER_KILOMETRE ? RANGE_KILOMETRES : RANGE_METRES;
    }

    /**
     * A believed distance as its key's argument: tens of metres under a kilometre, kilometres to one
     * decimal beyond it. Never finer than ten metres, because the position behind it is a fix with an
     * error of eight metres at the very best, and a tag that counted single metres would claim a
     * precision nobody earned (and would be re-worded every frame as the eye drifts).
     *
     * @param metres the distance
     * @return the number, formatted
     */
    public static String rangeValue(double metres) {
        long shown = shownMetres(metres);
        if (shown >= METRES_PER_KILOMETRE) {
            return String.format(Locale.ROOT, "%.1f", shown / METRES_PER_KILOMETRE);
        }
        return String.valueOf(shown);
    }

    /**
     * The distance a tag states: tens of metres under a kilometre, hundreds beyond it.
     *
     * @param metres the believed distance
     * @return the rounded distance the tag words
     */
    public static long shownMetres(double metres) {
        long tens = Math.round(metres / RANGE_STEP_METRES) * RANGE_STEP_METRES;
        return tens >= METRES_PER_KILOMETRE
                ? Math.round(metres / KILOMETRE_STEP_METRES) * KILOMETRE_STEP_METRES
                : tens;
    }

    private static final long RANGE_STEP_METRES = 10L;
    private static final long KILOMETRE_STEP_METRES = 100L;

    /**
     * A closing rate as its key's argument: whole metres per second, signed, positive when closing.
     *
     * @param metresPerSecond the rate
     * @return the number, formatted with its sign
     */
    public static String closingValue(double metresPerSecond) {
        long rounded = Math.round(metresPerSecond);
        return rounded > 0 ? "+" + rounded : String.valueOf(rounded);
    }
}
