package dev.voidcraft.bootstrap.scenario;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One ship a scenario can give the player to command (ADR-0074): the crewless command ship of
 * {@code sandbox} and {@code fleet}.
 *
 * @param id what {@code /voidcraftdev scenario <name> ship <id>} names it by: lower case, one word
 * @param name what the picker calls it
 * @param description one line the picker shows under the name
 */
public record ShipOption(String id, String name, String description) {

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]*");

    /** The longest id the ship picker's opening data carries (ADR-0074). */
    public static final int MAX_ID_LENGTH = 32;
    /** The longest name the ship picker's opening data carries. */
    public static final int MAX_NAME_LENGTH = 64;
    /** The longest description the ship picker's opening data carries. */
    public static final int MAX_DESCRIPTION_LENGTH = 256;

    public ShipOption {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        if (!ID.matcher(id).matches() || id.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException("a ship id is one lower-case word of at most " + MAX_ID_LENGTH
                    + " characters, got '" + id + "'");
        }
        // Checked here, where a ship is declared, rather than found by the picker's encoder, which
        // would throw inside openMenu and report "unexpected error" instead of opening it.
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("a ship name is 1.." + MAX_NAME_LENGTH + " characters, got '" + name
                    + "'");
        }
        if (description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("a ship description is at most " + MAX_DESCRIPTION_LENGTH
                    + " characters, got " + description.length());
        }
    }
}
