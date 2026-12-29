package dev.voidcraft.application.devcommand;

import dev.voidcraft.model.warp.WarpFactors;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;

/**
 * How {@code /voidcraftdev warp|transwarp|riptide <words>} is read (the owner, 2026-12-29: "/voidcraftdev warp 7" must
 * send seven ships). A number alone, or with {@code watch} on either side, or {@code watch} alone, starts the scenario
 * of that name exactly as {@code scenario <name> ...} does; {@code stop} is {@code scenario stop}. For {@code warp}
 * everything else is a ship order, read by the gateway as before, so a number followed by an order is still a ship and
 * bare {@code warp} is still the status. {@code warp factor <1-9>} sets the warp factor of the ship the player stands
 * aboard (ADR-0185), as {@code warp <ship> factor <1-9>} does for a named one. {@code transwarp} and {@code riptide}
 * take nothing else.
 *
 * <p>Pure.
 */
public final class WarpShortForm {
    /** The fewest ships the short form sends. */
    public static final int MIN_SHIPS = 1;
    /** The most ships the short form sends: the warp scenario's formation's own limit. */
    public static final int MAX_SHIPS = 7;

    private static final String WATCH = "watch";
    private static final String STOP = "stop";
    private static final String TURBULENCE = "turbulence";
    private static final String FACTOR = "factor";

    private WarpShortForm() {
    }

    /** What the words ask for. */
    public sealed interface Reading permits Start, Stop, Turbulence, Factor, Orders, Wrong {
    }

    /**
     * Start the scenario.
     *
     * @param scenario its name
     * @param ships how many ships go, empty for the scenario's default
     * @param watch whether the player watches from outside
     */
    public record Start(String scenario, OptionalInt ships, boolean watch) implements Reading {
    }

    /** Stop whatever scenario is running. */
    public record Stop() implements Reading {
    }

    /** Turbulence ahead of the ship the player stands aboard, which must be in warp transit. */
    public record Turbulence() implements Reading {
    }

    /**
     * The warp factor of the ship the player stands aboard. The word is passed on as typed, the gateway decides it.
     *
     * @param factor the word after {@code factor}; empty when none was typed
     */
    public record Factor(String factor) implements Reading {
    }

    /**
     * A ship order (or the status) for the gateway's {@code warp}, unchanged.
     *
     * @param request the words as typed, trimmed
     */
    public record Orders(String request) implements Reading {
    }

    /**
     * Words that ask for nothing: the one line to answer.
     *
     * @param message the sentence
     */
    public record Wrong(String message) implements Reading {
    }

    /**
     * @param verb {@code warp}, {@code transwarp} or {@code riptide}
     * @param request the words after it
     * @return what they ask for
     */
    public static Reading read(String verb, String request) {
        String trimmed = request.trim();
        String[] words = trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
        boolean warp = verb.equals("warp");
        if (words.length == 0) {
            return warp ? new Orders("status") : new Start(verb, OptionalInt.empty(), false);
        }
        String first = words[0].toLowerCase(Locale.ROOT);
        if (words.length == 1 && first.equals(STOP)) {
            return new Stop();
        }
        if (words.length == 1 && first.equals(TURBULENCE)) {
            return new Turbulence();
        }
        if (warp && words.length <= 2 && first.equals(FACTOR)) {
            return new Factor(words.length == 2 ? words[1] : "");
        }
        if (words.length == 1 && first.equals(WATCH)) {
            return new Start(verb, OptionalInt.empty(), true);
        }
        String count = null;
        boolean watch = false;
        if (words.length == 1 && number(first)) {
            count = first;
        } else if (words.length == 2 && number(first) && words[1].equalsIgnoreCase(WATCH)) {
            count = first;
            watch = true;
        } else if (words.length == 2 && first.equals(WATCH) && number(words[1])) {
            count = words[1];
            watch = true;
        }
        if (count == null) {
            return warp ? new Orders(trimmed) : new Wrong(usage(verb));
        }
        long ships;
        try {
            ships = Long.parseLong(count);
        } catch (NumberFormatException tooLong) {
            ships = Long.MAX_VALUE;
        }
        if (ships < MIN_SHIPS || ships > MAX_SHIPS) {
            return new Wrong("/voidcraftdev " + verb + " takes " + MIN_SHIPS + " to " + MAX_SHIPS + " ships, not "
                    + count + ".");
        }
        return new Start(verb, OptionalInt.of((int) ships), watch);
    }

    /**
     * The line for words that ask for nothing: the easy form first, then the ship orders.
     *
     * @param verb {@code warp}, {@code transwarp} or {@code riptide}
     * @return the line
     */
    public static String usage(String verb) {
        String how = switch (verb) {
            case "transwarp" -> " through transwarp";
            case "riptide" -> " by Riptide";
            default -> "";
        };
        return "/voidcraftdev " + verb + " 7 sends seven ships to warp" + how + " (" + MIN_SHIPS + " to "
                + MAX_SHIPS + "; add watch to see them from outside; /voidcraftdev " + verb + " stop ends it;"
                + " /voidcraftdev warp turbulence shakes the ship you are aboard in transit;"
                + " /voidcraftdev warp factor <1-9> sets her warp factor)."
                + " Ship orders: /voidcraftdev warp status | <ship> inspect|arm|confirm|engage|abort|resume|return|"
                + "emergency|normal|transwarp|riptide|turbulence|scan | <ship> factor <1-9> | <ship> intercept <handle>"
                + " | <ship> hazard"
                + " turbulence|drag|interdiction|disclose [magnitude]";
    }

    /**
     * What tab completion offers for the words typed so far: the counts, {@code watch} and {@code stop} (and the
     * status for {@code warp}), each whole, so a choice replaces everything typed after the verb.
     *
     * @param verb {@code warp}, {@code transwarp} or {@code riptide}
     * @param typed the words typed after it, as typed
     * @return the offers, in order
     */
    public static List<String> suggestions(String verb, String typed) {
        List<String> all = new ArrayList<>();
        for (int i = MIN_SHIPS; i <= MAX_SHIPS; i++) {
            all.add(Integer.toString(i));
        }
        all.add(WATCH);
        all.add(STOP);
        if (verb.equals("warp")) {
            all.add("status");
        }
        all.add(TURBULENCE);
        if (verb.equals("warp")) {
            all.add(FACTOR);
            for (int i = WarpFactors.MIN; i <= WarpFactors.MAX; i++) {
                all.add(FACTOR + " " + i);
            }
        }
        for (int i = MIN_SHIPS; i <= MAX_SHIPS; i++) {
            all.add(i + " " + WATCH);
        }
        for (int i = MIN_SHIPS; i <= MAX_SHIPS; i++) {
            all.add(WATCH + " " + i);
        }
        String prefix = typed.toLowerCase(Locale.ROOT).stripLeading();
        List<String> offered = new ArrayList<>();
        for (String each : all) {
            if (prefix.isEmpty() ? !each.contains(" ") : each.startsWith(prefix) && each.length() > prefix.length()) {
                offered.add(each);
            }
        }
        return offered;
    }

    private static boolean number(String word) {
        return word.matches("-?\\d+");
    }
}
