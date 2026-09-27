package dev.voidcraft.bootstrap.scenario;

import java.util.Objects;

/**
 * How many of something a scenario lets its starter choose, such as how many enemy ships it fights:
 * the number typed after its name ({@code /voidcraftdev scenario fleet 5}).
 *
 * @param noun what the number counts, as a phrase for the lines a player reads, such as
 *     {@code enemy ships}
 * @param min the fewest allowed
 * @param max the most allowed: what the scenario's arena and budgets were sized for
 * @param defaultValue what a start with no number gets
 */
public record ScenarioSize(String noun, int min, int max, int defaultValue) {

    public ScenarioSize {
        Objects.requireNonNull(noun, "noun");
        if (min < 1 || max < min || defaultValue < min || defaultValue > max) {
            throw new IllegalArgumentException("a size needs 1 <= min <= default <= max, got " + min + ".."
                    + defaultValue + ".." + max);
        }
    }

    /**
     * The size a start asked for, checked.
     *
     * @param scenario the scenario's name, for the refusal
     * @param asked the number typed, or empty
     * @return the number the run gets
     * @throws ScenarioException when it is out of range
     */
    public int resolve(String scenario, java.util.OptionalInt asked) {
        Objects.requireNonNull(asked, "asked");
        int value = asked.orElse(defaultValue);
        if (value < min || value > max) {
            throw new ScenarioException(scenario + " takes " + min + " to " + max + " " + noun + ", not " + value);
        }
        return value;
    }
}
