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

    /** What {@code board} is given for {@code scenario swivel swap}: the ship the player is not in. */
    public static final int SWAP = 0;

    private final ScenarioManager manager;
    private final java.util.Map<ScenarioRun, java.util.Set<UUID>> boarded = new java.util.IdentityHashMap<>();

    public ScenarioControl(ScenarioManager manager) {
        this.manager = Objects.requireNonNull(manager, "manager");
    }

    @Override
    public List<String> board(String id, UUID player, int number) {
        ScenarioRun run = manager.active().orElseThrow(() -> new DevCommandException("no active scenario"));
        if (number == SWAP) {
            if (!(run.definition() instanceof SwivelScenario pair) || !run.definition().id().equals(id)) {
                throw new DevCommandException("swap is for the running swivel scenario");
            }
            try {
                return pair.swap(run, player);
            } catch (ScenarioException refused) {
                throw new DevCommandException("refused: " + refused.getMessage());
            }
        }
        if (!(run.definition() instanceof HalcyonFlightScenario comparison) || !run.definition().id().equals(id)
                || run.lifecycle() != ScenarioLifecycle.RUNNING || number < 1 || number > 6) {
            throw new DevCommandException("board 1..6 requires the named running Halcyon flight comparison");
        }
        ScenarioContext context = run.context();
        var style = comparison.styles().get(number - 1);
        var ship = context.ship(HalcyonFlightScenario.shipName(style));
        var frame = new ScenarioReadouts(context.systems()).frame(ship)
                .orElseThrow(() -> new DevCommandException("this ship has no readable frame"));
        var chair = ship.local(HalcyonHull.CONN);
        var feet = frame.toWorld(new dev.voidcraft.model.space.ModelPoint(chair.x() + 0.5,
                chair.y() + 0.1, chair.z() + 1.9));
        var look = frame.toWorld(chair.centreInModel());
        var before = context.stage().boardPlayer(player, context.dimension(), feet, look)
                .orElseThrow(() -> new DevCommandException("you must be online in the comparison's dimension"));
        if (boarded.computeIfAbsent(run, key -> new java.util.HashSet<>()).add(player)) {
            // One return snapshot per player/run, regardless of how many times they switch comparison ships.
            context.resources().hold("return comparison pilot " + player, () -> {
                try {
                    if (!context.stage().returnPlayer(before)) {
                        throw new ScenarioException("comparison pilot is offline or elsewhere; left where they are");
                    }
                } finally {
                    var players = boarded.get(run);
                    players.remove(player);
                    if (players.isEmpty()) {
                        boarded.remove(run);
                    }
                }
            });
        }
        return List.of(number + ": " + style.label() + ". Right-click the Conn chair to take control.");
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
    public Optional<String> startRefusal(String id) {
        return manager.startRefusal(id).map(refusal -> "refused: " + refusal);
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
