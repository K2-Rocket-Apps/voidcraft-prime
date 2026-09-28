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

    public ShipOption {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("a ship id is one lower-case word, got '" + id + "'");
        }
    }
}
