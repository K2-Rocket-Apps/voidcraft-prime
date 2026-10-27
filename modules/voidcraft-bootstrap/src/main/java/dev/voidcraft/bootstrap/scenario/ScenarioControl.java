package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.bootstrap.devcommand.DevScenarioControl;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/** The scenario manager as the developer command gateway reaches it. */
public final class ScenarioControl implements DevScenarioControl {

    private final ScenarioManager manager;

    public ScenarioControl(ScenarioManager manager) {
        this.manager = Objects.requireNonNull(manager, "manager");
    }

    @Override
    public List<String> list() {
        return manager.list();
    }

    @Override
    public List<String> names() {
        return manager.names();
    }

    @Override
    public List<String> start(String id, DimensionKey dimension, WorldPoint origin, float yaw, Optional<UUID> player,
            OptionalInt size) {
        try {
            return manager.start(id, new ScenarioStartRequest(dimension, origin, yaw, player, size));
        } catch (ScenarioException refused) {
            throw new DevCommandException("refused: " + refused.getMessage());
        }
    }

    @Override
    public List<String> start(String id, DimensionKey dimension, WorldPoint origin, float yaw, Optional<UUID> player,
            OptionalInt size, Optional<String> ship) {
        try {
            return manager.start(id, new ScenarioStartRequest(dimension, origin, yaw, player, size, ship));
        } catch (ScenarioException refused) {
            throw new DevCommandException("refused: " + refused.getMessage());
        }
    }

    @Override
    public List<String> start(String id, DimensionKey dimension, WorldPoint origin, float yaw, Optional<UUID> player,
            OptionalInt size, Optional<String> ship, java.util.Map<String, String> cast) {
        try {
            return manager.start(id, new ScenarioStartRequest(dimension, origin, yaw, player, size, ship, cast));
        } catch (ScenarioException refused) {
            throw new DevCommandException("refused: " + refused.getMessage());
        }
    }

    @Override
    public List<dev.voidcraft.application.devcommand.ScenarioRoleOption> roles(String id) {
        try {
            return manager.roles(id).stream()
                    .map(role -> new dev.voidcraft.application.devcommand.ScenarioRoleOption(role.id(), role.label(),
                            role.options().stream().map(ScenarioControl::option).toList()))
                    .toList();
        } catch (ScenarioException unknown) {
            return List.of();
        }
    }

    private static dev.voidcraft.application.devcommand.ScenarioShipOption option(ShipOption option) {
        return new dev.voidcraft.application.devcommand.ScenarioShipOption(option.id(), option.name(),
                option.description());
    }

    @Override
    public List<dev.voidcraft.application.devcommand.ScenarioShipOption> ships(String id) {
        try {
            return manager.ships(id).stream()
                    .map(option -> new dev.voidcraft.application.devcommand.ScenarioShipOption(
                            option.id(), option.name(), option.description()))
                    .toList();
        } catch (ScenarioException unknown) {
            return List.of();
        }
    }

    @Override
    public List<String> stop() {
        return manager.stop();
    }

    @Override
    public List<String> status() {
        return manager.status();
    }

    @Override
    public List<String> startStaged(String id) {
        try {
            return manager.startStaged(id);
        } catch (ScenarioException refused) {
            throw new DevCommandException("refused: " + refused.getMessage());
        }
    }

    @Override
    public List<String> status(String id) {
        try {
            return manager.status(id);
        } catch (ScenarioException refused) {
            throw new DevCommandException("refused: " + refused.getMessage());
        }
    }

    @Override
    public List<String> stop(String id) {
        try {
            return manager.stop(id);
        } catch (ScenarioException refused) {
            throw new DevCommandException("refused: " + refused.getMessage());
        }
    }
}
