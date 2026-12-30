package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.contract.scenario.ScenarioCaption;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Locale;

/**
 * How a chase is set up before the player is brought aboard, and what he is told (the owner, 2026-12-30: "2 ships
 * launch, I'm in, then 2 behind me. It needs to make sense to me, and like in the movie"). Everything that takes time
 * (the builds, the drives' charge, Engineering's sign-off, the turn onto the lane, and the Kestrel going) happens
 * while he waits where he stood and is told it is being set up; he is brought aboard when she is in warp and out of
 * sight and every chaser waits only to be sent, and his ship goes {@value #GO_AFTER_BOARD_TICKS} ticks later. On the
 * Kestrel's own bridge ({@code chase-quarry}) he is brought aboard when she waits only to be sent, and she goes as
 * soon. Pure.
 *
 * <p>Every line he is told is also sent to his client as a {@link ScenarioCaption}: its first sentence the title, the
 * rest its second line, and a title in capitals a warning.
 */
final class ChaseStaging {

    /** How long after he is brought aboard his ship goes, ticks: 5 s. */
    static final int GO_AFTER_BOARD_TICKS = 100;
    /** The longest the setup waits for the drives before he is brought aboard all the same, ticks: two minutes. */
    static final int SETUP_TIMEOUT_TICKS = 2_400;
    /** How long a "Setting up" caption is shown, ticks: until the next replaces it, or a minute. */
    static final int SETUP_HOLD_TICKS = 1_200;
    /** How long the words he is told aboard are shown, ticks. */
    static final int ABOARD_HOLD_TICKS = 240;
    /** How long one of the Movie's beats is shown, ticks. */
    static final int BEAT_HOLD_TICKS = 160;
    /** How long the last words are shown, ticks. */
    static final int END_HOLD_TICKS = 240;
    /** The key that shows the warp the way the Movie does. */
    static final String MOVIE_KEY = "=";

    private ChaseStaging() {
    }

    /**
     * The first words, before anything is built.
     *
     * @param mode whose bridge he is brought to
     * @param ship the ship he is brought aboard
     * @param chasers how many chase her
     * @return the line
     */
    static String building(ChaseScenario.Mode mode, String ship, int chasers) {
        String them = mode == ChaseScenario.Mode.QUARRY
                ? "the " + ChaseScenario.QUARRY + ", your ship, and " + (chasers == 1 ? "the ship" : chasers
                        + " ships") + " that chase her"
                : "the " + ChaseScenario.QUARRY + " and " + (chasers == 1 ? "your " + ship : "your " + ship + " with "
                        + (chasers - 1 == 1 ? "one more chaser" : chasers - 1 + " more chasers"));
        return "Setting up: building " + them + ". You are brought aboard when it is ready.";
    }

    /** @return what he is told while the drives charge */
    static String charging(ChaseScenario.Mode mode) {
        return mode == ChaseScenario.Mode.FLY
                ? "Setting up: the " + ChaseScenario.QUARRY + "'s drive is charging. She goes first."
                : "Setting up: the drives are charging, and every ship is turned onto the lane.";
    }

    /** @return what he is told when she has gone, before he is brought aboard */
    static String sheIsInWarp() {
        return "Setting up: the " + ChaseScenario.QUARRY + " is in warp. Taking you aboard.";
    }

    /** @return what he is told on the Kestrel's bridge view before he is brought aboard */
    static String readyToGo() {
        return "Setting up: every drive is charged. Taking you aboard the " + ChaseScenario.QUARRY + ".";
    }

    /**
     * What he is told when he is brought aboard a chaser: who he is, whom he chases, and what happens next.
     *
     * @param kind the drive they go by
     * @param ship his ship's name
     * @param others the other chasers' names
     * @param goSeconds how long until they go
     * @return the line
     */
    static String aboardChaser(Warp.Kind kind, String ship, List<String> others, int goSeconds) {
        String with = others.isEmpty() ? "" : " " + others.size() + (others.size() == 1 ? " more ship comes"
                : " more ships come") + " with you: " + String.join(", ", others) + ".";
        return "You are on the " + ship + ". The " + ChaseScenario.QUARRY + " is already in " + way(kind)
                + ", ahead of you. You go after her in " + goSeconds + " s." + with + " Press " + MOVIE_KEY
                + " to watch it like the Movie.";
    }

    /**
     * What he is told when he is brought aboard the Kestrel.
     *
     * @param kind the drive they go by
     * @param chasers the chasers' names
     * @param goSeconds how long until she goes
     * @return the line
     */
    static String aboardQuarry(Warp.Kind kind, List<String> chasers, int goSeconds) {
        String who = chasers.size() == 1 ? "The " + chasers.get(0) + " comes" : chasers.size() + " ships come";
        return "You are on the " + ChaseScenario.QUARRY + ". She goes to " + way(kind) + " in " + goSeconds + " s. "
                + who + " after her. Press " + MOVIE_KEY + " to watch it like the Movie.";
    }

    /**
     * What he is told when he is brought to {@code chase-fly}'s Helm.
     *
     * @param ship his ship's name
     * @param factor her factor
     * @return the line
     */
    static String aboardHelm(String ship, int factor) {
        return "You are at the " + ship + "'s Helm. The " + ChaseScenario.QUARRY + " is already in warp, at factor "
                + factor + ". Your warp scanner reads her wake: on the Helm's chase page set your factor, order"
                + " SLIPSTREAM on her and pick your side. The chase is yours. Press " + MOVIE_KEY
                + " to watch it like the Movie.";
    }

    /** @return the drive's way, as he is told it */
    static String way(Warp.Kind kind) {
        return switch (kind) {
            case NORMAL -> "warp";
            case TRANSWARP -> "transwarp";
            case RIPTIDE -> "her Riptide stream";
        };
    }

    /**
     * The caption a line is shown as: its first sentence the title, the rest its second line; a title in capitals is
     * a warning. Cut to the caption's limits.
     *
     * @param line what he is told
     * @param holdTicks how long it is shown
     * @return the caption
     */
    static ScenarioCaption caption(String line, int holdTicks) {
        String text = line.strip();
        int end = sentenceEnd(text);
        String title = end < 0 ? text : text.substring(0, end + 1);
        String rest = end < 0 ? "" : text.substring(end + 1).strip();
        boolean warning = title.chars().anyMatch(Character::isLetter)
                && title.equals(title.toUpperCase(Locale.ROOT));
        // The Movie shows its words without a full stop; a question or a cry keeps its mark.
        if (title.endsWith(".")) {
            title = title.substring(0, title.length() - 1);
        }
        if (title.isEmpty()) {
            title = "...";
        }
        return new ScenarioCaption(cut(title, ScenarioCaption.TITLE_LIMIT), cut(rest, ScenarioCaption.LINE_LIMIT),
                warning, Math.max(1, Math.min(ScenarioCaption.MAX_HOLD_TICKS, holdTicks)));
    }

    /** The end of the first sentence: a full stop, question or cry mark followed by a space, else -1. */
    private static int sentenceEnd(String text) {
        for (int i = 0; i < text.length() - 1; i++) {
            char c = text.charAt(i);
            if ((c == '.' || c == '!' || c == '?') && text.charAt(i + 1) == ' ') {
                return i;
            }
        }
        return -1;
    }

    private static String cut(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit - 3).stripTrailing() + "...";
    }
}
