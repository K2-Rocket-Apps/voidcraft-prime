package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * A pattern buffer's draw (ADR-0152, plan section 5.5; PROPOSED until T14 measures it): its idle watts, and what it
 * asks for while an operation is between ENERGIZING and COMPLETING.
 *
 * @param idleWatts the draw while its installation waits
 * @param activeWatts the draw during an operation
 */
public record PatternBufferRatings(int idleWatts, int activeWatts) {

    /** The standard buffer. */
    public static final PatternBufferRatings STANDARD = new PatternBufferRatings(30, 200);

    /** The capital buffer. */
    public static final PatternBufferRatings CAPITAL = new PatternBufferRatings(60, 400);

    /** A supercapital buffer (ADR-0174). */
    public static final PatternBufferRatings SUPERCAPITAL = new PatternBufferRatings(120, 800);

    /** A strategic buffer (ADR-0174). */
    public static final PatternBufferRatings STRATEGIC = new PatternBufferRatings(240, 1_600);

    public PatternBufferRatings {
        if (idleWatts <= 0 || activeWatts < idleWatts) {
            throw new IllegalArgumentException("a buffer draws a positive idle and no less while active, got "
                    + idleWatts + " and " + activeWatts);
        }
    }

    /**
     * @param grade a buffer's class
     * @return its ratings: the standard buffer's for light and standard, and each larger class's own
     */
    public static PatternBufferRatings of(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT, STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
    }
}
