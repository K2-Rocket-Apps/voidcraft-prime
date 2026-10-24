package dev.voidcraft.bootstrap.scenario;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One part a scenario casts a ship in (ADR-0136): the tower of {@code tow}, the capturer of {@code capture},
 * the fighter of {@code dogfight}, and the ships that can play it, the default first.
 *
 * @param id what {@code /voidcraftdev scenario <name> cast <id>=<ship>} names it by: lower case, one word
 * @param label what the cast picker calls it
 * @param options the ships that can play it; the first is the default, the ship the scenario was written for
 */
public record ScenarioRole(String id, String label, List<ShipOption> options) {

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]*");

    /** The most roles one scenario casts; the cast picker's button ids hold six. */
    public static final int MAX_ROLES = 6;
    /** The most ships one role offers; the cast picker's button ids hold sixteen a role. */
    public static final int MAX_OPTIONS = 16;
    /** The longest id the cast picker's opening data carries. */
    public static final int MAX_ID_LENGTH = 32;
    /** The longest label the cast picker's opening data carries. */
    public static final int MAX_LABEL_LENGTH = 32;

    public ScenarioRole {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
        options = List.copyOf(options);
        if (!ID.matcher(id).matches() || id.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException("a role id is one lower-case word of at most " + MAX_ID_LENGTH
                    + " characters, got '" + id + "'");
        }
        if (label.isBlank() || label.length() > MAX_LABEL_LENGTH) {
            throw new IllegalArgumentException("a role label is 1.." + MAX_LABEL_LENGTH + " characters, got '"
                    + label + "'");
        }
        if (options.isEmpty() || options.size() > MAX_OPTIONS) {
            throw new IllegalArgumentException("role " + id + " offers 1.." + MAX_OPTIONS + " ships, got "
                    + options.size());
        }
        Set<String> seen = new HashSet<>();
        for (ShipOption option : options) {
            if (!seen.add(option.id())) {
                throw new IllegalArgumentException("role " + id + " offers " + option.id() + " twice");
            }
        }
    }

    /** @return the ship the scenario was written for */
    public ShipOption defaultOption() {
        return options.get(0);
    }

    /**
     * @param ship a ship id
     * @return that ship, when this role offers it
     */
    public Optional<ShipOption> option(String ship) {
        return options.stream().filter(option -> option.id().equals(ship)).findFirst();
    }
}
