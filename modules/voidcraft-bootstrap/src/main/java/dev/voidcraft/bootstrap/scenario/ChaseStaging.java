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
    /**
     * What {@code chase-fly} tells him when his drive starts charging: from then there is his warp to watch, and not
     * before (the owner, 1 January 2027, was told it at the Helm with his drive idle).
     */
    static final String WATCH_YOUR_WARP = "Press " + MOVIE_KEY + " to watch your warp like the Movie.";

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
        // "more come", not "more ships come": with four more by Riptide the line was one letter too long, and cut.
        String with = others.isEmpty() ? "" : " " + others.size() + (others.size() == 1 ? " more ship comes"
                : " more come") + " with you: " + String.join(", ", others) + ".";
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
                + factor + ". Your scanner reads her wake: on the Helm's NAV page press WARP, set your factor, press"
                + " CHASE, pick her and a side and press SLIPSTREAM.";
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
     * a warning. Nothing is cut with dots (the owner's live test of 30 Dec): a first sentence too long for a title is
     * broken at its last comma, colon or word that fits, and the rest of it begins the second line. The lines a chase
     * tells all fit so ({@code ChaseScenarioTest}); a second line too long for its limit would lose its last words at
     * a sentence or a word, still without dots.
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
        if (title.length() - (title.endsWith(".") ? 1 : 0) > ScenarioCaption.TITLE_LIMIT) {
            int at = breakAt(title, ScenarioCaption.TITLE_LIMIT);
            String more = title.substring(at + 1).strip();
            title = title.substring(0, at).strip();
            more = more.isEmpty() ? more : Character.toUpperCase(more.charAt(0)) + more.substring(1);
            rest = rest.isEmpty() ? more : more + " " + rest;
        }
        // The Movie shows its words without a full stop; a question or a cry keeps its mark.
        if (title.endsWith(".")) {
            title = title.substring(0, title.length() - 1);
        }
        if (title.isEmpty()) {
            title = "...";
        }
        return new ScenarioCaption(title, fit(rest, ScenarioCaption.LINE_LIMIT),
                warning, Math.max(1, Math.min(ScenarioCaption.MAX_HOLD_TICKS, holdTicks)));
    }

    /**
     * How soon a line is read when others are told in the same tick ({@link CaptionQueue}): the chase's last words
     * first, then a warning (its first sentence in capitals, as {@code WARP BUBBLE BREACHED}), then the rest.
     *
     * @param line what he is told
     * @return the higher, the sooner
     */
    static int importance(String line) {
        if (line.strip().endsWith(ChaseScenario.OVER)) {
            return 3;
        }
        return caption(line, 1).warning() ? 2 : 1;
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

    /** Where a title breaks: its last comma, colon or semicolon within the limit, else its last space. */
    private static int breakAt(String text, int limit) {
        for (int i = Math.min(limit, text.length() - 1); i > 0; i--) {
            char c = text.charAt(i);
            if ((c == ',' || c == ':' || c == ';') && i + 1 < text.length() && text.charAt(i + 1) == ' ') {
                return i;
            }
        }
        int space = text.lastIndexOf(' ', limit);
        return space > 0 ? space : limit;
    }

    /** A second line within its limit: whole sentences while they fit, else whole words; never dots. */
    private static String fit(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        for (int i = limit - 1; i > 0; i--) {
            char c = text.charAt(i);
            if ((c == '.' || c == '!' || c == '?') && text.charAt(i + 1) == ' ') {
                return text.substring(0, i + 1);
            }
        }
        int space = text.lastIndexOf(' ', limit);
        return space > 0 ? text.substring(0, space) : text.substring(0, limit);
    }
}
