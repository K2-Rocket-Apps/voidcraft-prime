package dev.voidcraft.client.lumen.voice;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The wake word, "Lumen" (Issue #522, ADR-0138): what the keyword spotter listens for, and the second check a
 * detection must pass before anything is said to Lumen.
 *
 * <p><b>Two stages.</b> The spotter hears sounds, not words, so it also answers to words that begin like "Lumen":
 * "luminous" woke it in 3 of 4 synthesized voices (2026-10-24). A detection is therefore only a reason to transcribe
 * the utterance; the transcript decides. It must open with the wake word, after at most {@value #MAX_FILLERS} fillers
 * such as "OK" or "hey". "Lumen, raise shields" passes with the order {@code raise shields}, and "Lumen." passes with
 * no order, which opens a short window for one. "The luminous nebula is beautiful" fails. So does "Lights, Lumen",
 * because the wake word must come first.
 *
 * <p><b>What Moonshine writes for it.</b> On the same clips Moonshine base wrote "Lumen", "lumen", "Lumens" and once
 * "Lemons". A word counts as the wake word when, in lower case, without punctuation and without a plural {@code s},
 * it is at most one edit from {@code lumen}, or is one of {@link #HEARD_AS}. "Woman", which Moonshine wrote once under
 * noise, is three edits away and is refused. Refusing an order costs the player one repetition; taking a stranger's
 * sentence as an order would cost far more.
 */
public final class WakeWord {

    /** The wake word as the player says it. */
    public static final String WORD = "Lumen";

    /**
     * The keyword spotter's keyword line, in the GigaSpeech zipformer's BPE pieces as its own {@code bpe.model} encodes
     * "LUMEN" ({@code ▁ LU M EN}). {@code :1.5} is the per-token boost and {@code #0.25} the trigger threshold. On 24
     * synthesized utterances (four Kokoro voices), clean and with noise added, that pair heard 21 of the 24 wake
     * words, and it falsely woke only on "luminous", which the transcript check refuses. With the default boost of 1.0
     * it heard 20 (2026-10-24, ADR-0138).
     */
    public static final String KEYWORD_LINE = "▁ LU M EN :1.5 #0.25 @LUMEN";

    /** The label the spotter prints for a detection. */
    public static final String KEYWORD_LABEL = "LUMEN";

    /** The most filler words allowed before the wake word. */
    public static final int MAX_FILLERS = 2;

    /** Words a player says before the wake word without meaning anything by them. */
    static final Set<String> FILLERS = Set.of("ok", "okay", "hey", "hi", "hello", "yo", "um", "uh", "er", "so",
            "alright", "right");

    /** What the recognizer writes for "Lumen" that is more than one edit from it. */
    static final Set<String> HEARD_AS = Set.of("lemon", "looman", "loomen");

    private WakeWord() {
    }

    /**
     * Checks a transcript of an utterance the spotter woke for.
     *
     * @param transcript what the recognizer wrote
     * @return the order after the wake word, stripped and possibly empty; empty when the transcript does not open with
     *     the wake word
     */
    public static Optional<String> order(String transcript) {
        String text = transcript == null ? "" : transcript.strip();
        int at = 0;
        int fillers = 0;
        while (at < text.length()) {
            int end = wordEnd(text, at);
            String word = normalize(text.substring(at, end));
            int next = skipSpace(text, end);
            if (word.isEmpty()) {
                // A number or a lone mark, such as the "3." Moonshine once wrote before a sentence.
                return Optional.empty();
            }
            if (isWakeWord(word)) {
                return Optional.of(trimOrder(text.substring(next)));
            }
            if (!FILLERS.contains(word) || ++fillers > MAX_FILLERS) {
                return Optional.empty();
            }
            at = next;
        }
        return Optional.empty();
    }

    /**
     * An utterance heard in the window the wake word alone opened: the player may repeat the wake word, which is
     * dropped, but needs not.
     *
     * @param transcript what the recognizer wrote
     * @return the order, stripped
     */
    public static String followUp(String transcript) {
        String text = transcript == null ? "" : transcript.strip();
        return order(text).orElse(trimOrder(text));
    }

    /**
     * @param word one word, already {@linkplain #normalize normalized}
     * @return whether it is the wake word as a recognizer may write it
     */
    static boolean isWakeWord(String word) {
        String singular = word.length() > 5 && word.endsWith("s") ? word.substring(0, word.length() - 1) : word;
        return HEARD_AS.contains(singular) || editDistance(singular, "lumen") <= 1;
    }

    /** @return the word in lower case with everything but letters removed */
    static String normalize(String word) {
        StringBuilder letters = new StringBuilder();
        word.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetter).forEach(letters::appendCodePoint);
        return letters.toString();
    }

    private static String trimOrder(String rest) {
        int start = 0;
        while (start < rest.length() && (Character.isWhitespace(rest.charAt(start))
                || ",.;:!?-—–".indexOf(rest.charAt(start)) >= 0)) {
            start++;
        }
        String order = rest.substring(start).strip();
        return normalize(order).isEmpty() ? "" : order;
    }

    private static int wordEnd(String text, int from) {
        int at = from;
        while (at < text.length() && !Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    private static int skipSpace(String text, int from) {
        int at = from;
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    /** Levenshtein distance; both words are short. */
    static int editDistance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int substitute = previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(substitute, Math.min(previous[j] + 1, current[j - 1] + 1));
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }
}
