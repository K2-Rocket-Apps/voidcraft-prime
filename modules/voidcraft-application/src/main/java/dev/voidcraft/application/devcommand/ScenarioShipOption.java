package dev.voidcraft.application.devcommand;

import java.util.Objects;

/**
 * One ship a developer scenario offers the player to command (ADR-0074), as the picker shows it.
 *
 * @param id what the scenario is started with: {@code /voidcraftdev scenario <name> ship <id>}
 * @param name the ship's name
 * @param description one line about her
 */
public record ScenarioShipOption(String id, String name, String description) {

    public ScenarioShipOption {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
    }
}
