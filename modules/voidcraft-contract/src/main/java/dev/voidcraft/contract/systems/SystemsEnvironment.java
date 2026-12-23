package dev.voidcraft.contract.systems;

import java.util.List;
import java.util.Objects;

/**
 * The environment around the Captain's ship, as the server's console words (ADR-0180): the same
 * numbers the Engineering console shows.
 *
 * @param words {@code EnvironmentReadout.words()}, each a non-negative short
 */
public record SystemsEnvironment(List<Integer> words) {

    /** How many words travel. */
    public static final int WORDS = 15;

    public SystemsEnvironment {
        Objects.requireNonNull(words, "words");
        words = List.copyOf(words);
        if (words.size() != WORDS) {
            throw new IllegalArgumentException("environment words must be " + WORDS + ", got " + words.size());
        }
        for (int word : words) {
            if (word < 0 || word > Short.MAX_VALUE) {
                throw new IllegalArgumentException("environment word out of range: " + word);
            }
        }
    }

    /**
     * The words as an array, for the console lines.
     *
     * @return a copy
     */
    public int[] toArray() {
        return words.stream().mapToInt(Integer::intValue).toArray();
    }
}
