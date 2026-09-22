package dev.voidcraft.client.hud;

import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The overlay's text alternative: one line per contact the seat holds, saying in words what the
 * marks say in shapes and colours — bearing, range, relation, lock and freshness — so nothing on the
 * overlay is carried by colour or position alone.
 *
 * <p>It lists every contact in the report, including the ones the draw cap left out and the ones
 * the view cannot place (a contact with only a presence, or one the server has lost), in the same
 * priority order the marks use. It is a function of the report alone, so it is built once per report,
 * and every word is a translation key ({@link OverlayKeys}).
 */
public final class OverlayListing {

    private OverlayListing() {
    }

    /**
     * What the view can show of a contact, which is what its mark's shape means.
     */
    public enum Shape {

        /** A believed position: bracketed, or pointed at from the edge. */
        POSITION,

        /** A bearing and no position: strobed. */
        BEARING,

        /** Nothing the view can place: listed only. */
        UNPLACED,

        /** The server no longer plots it. */
        LOST
    }

    /**
     * One listed contact.
     *
     * @param token the observer's opaque handle
     * @param shape what the view can show of it
     * @param relation the disclosed relation, empty for UNKNOWN
     * @param bearing whether a bearing sector was disclosed
     * @param bearingFromDegrees the sector's start, rounded down to a whole degree
     * @param bearingToDegrees the sector's end, rounded up to a whole degree, so the words never claim a
     *     narrower sector than the one disclosed
     * @param ranged whether a range band was disclosed
     * @param rangeBucket the band, meaningful only when {@code ranged}
     * @param rangeBucketCount its scale
     * @param lock this seat's lock on it, empty when none
     * @param state the contact's own lifecycle state
     * @param selected whether it is the seat's designated target
     */
    public record Line(
            ContactToken token,
            Shape shape,
            Optional<IffRelation> relation,
            boolean bearing,
            int bearingFromDegrees,
            int bearingToDegrees,
            boolean ranged,
            int rangeBucket,
            int rangeBucketCount,
            Optional<LockState> lock,
            ContactState state,
            boolean selected) {

        public Line {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(relation, "relation");
            Objects.requireNonNull(lock, "lock");
            Objects.requireNonNull(state, "state");
        }

        /** @return the lang key naming the shape */
        public String shapeKey() {
            return OverlayKeys.SHAPE_PREFIX + shape.name().toLowerCase(Locale.ROOT);
        }

        /** @return the lang key naming the relation, UNKNOWN when none was disclosed */
        public String relationKey() {
            return OverlayKeys.relationKey(relation.orElse(null));
        }

        /** @return the lang key naming the contact's freshness */
        public String stateKey() {
            return OverlayKeys.STATE_PREFIX + state.name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * The listing for one decoded report.
     *
     * @param contacts the report, decoded
     * @return one line per contact, in priority order
     */
    public static List<Line> linesOf(OverlayContacts contacts) {
        Objects.requireNonNull(contacts, "contacts");
        List<Line> lines = new ArrayList<>(contacts.contacts().size());
        for (OverlayContact contact : contacts.contacts()) {
            lines.add(new Line(
                    contact.token(),
                    shapeOf(contact),
                    contact.relation(),
                    contact.bearing(),
                    (int) Math.floor(contact.bearingFromDegrees()),
                    (int) Math.ceil(contact.bearingToDegrees()),
                    contact.ranged(),
                    contact.rangeBucket(),
                    contact.rangeBucketCount(),
                    contact.lock(),
                    contact.state(),
                    contact.selected()));
        }
        return lines;
    }

    static Shape shapeOf(OverlayContact contact) {
        if (!contact.state().plotted()) {
            return Shape.LOST;
        }
        if (contact.positioned()) {
            return Shape.POSITION;
        }
        return contact.bearing() ? Shape.BEARING : Shape.UNPLACED;
    }
}
