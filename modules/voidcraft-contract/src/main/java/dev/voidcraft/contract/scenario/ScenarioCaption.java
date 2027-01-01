package dev.voidcraft.contract.scenario;

import java.util.Objects;

/**
 * A scenario's words on the picture (chasestage, 2026-12-30): what the chase tells its player in chat, also sent as
 * data,
 * so that a view where chat cannot be read (the Warp camera) can show it. The Movie's captions are two lines: a title
 * and a second line, the title in capitals and red when it is a warning. Each caption takes the place of the one before
 * and is gone after its time.
 *
 * @param title the first line, never empty but in {@link #CLEAR}
 * @param line the second line, empty when there is none
 * @param warning whether it is a warning, drawn as the Movie draws {@code VESSEL CLOSING IN}
 * @param holdTicks how long it stays, server ticks; zero takes the caption shown away
 */
public record ScenarioCaption(String title, String line, boolean warning, int holdTicks) {

    /** The longest title, in characters. */
    public static final int TITLE_LIMIT = 80;
    /** The longest second line, in characters. */
    public static final int LINE_LIMIT = 200;
    /** The longest a caption stays: two minutes. */
    public static final int MAX_HOLD_TICKS = 2_400;
    /** Takes the caption shown away. */
    public static final ScenarioCaption CLEAR = new ScenarioCaption("", "", false, 0);

    public ScenarioCaption {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(line, "line");
        if (title.length() > TITLE_LIMIT || line.length() > LINE_LIMIT) {
            throw new IllegalArgumentException("a caption is at most " + TITLE_LIMIT + " and " + LINE_LIMIT
                    + " characters");
        }
        if (holdTicks < 0 || holdTicks > MAX_HOLD_TICKS) {
            throw new IllegalArgumentException("a caption stays 0 to " + MAX_HOLD_TICKS + " ticks, not " + holdTicks);
        }
        if (title.isEmpty() && (!line.isEmpty() || holdTicks > 0)) {
            throw new IllegalArgumentException("a caption shown has a title");
        }
    }

    /** @return whether this takes the caption shown away */
    public boolean clears() {
        return holdTicks == 0;
    }
}
