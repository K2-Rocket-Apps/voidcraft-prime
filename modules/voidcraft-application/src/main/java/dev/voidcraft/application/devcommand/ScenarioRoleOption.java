package dev.voidcraft.application.devcommand;

import java.util.List;
import java.util.Objects;

/**
 * One part a developer scenario casts a ship in (ADR-0136), as the cast picker shows it.
 *
 * @param id what the cast is started with: {@code /voidcraftdev scenario <name> cast <id>=<ship>}
 * @param label what the picker calls the role
 * @param options the ships that can play it, the default first
 */
public record ScenarioRoleOption(String id, String label, List<ScenarioShipOption> options) {

    public ScenarioRoleOption {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
        options = List.copyOf(options);
    }
}
