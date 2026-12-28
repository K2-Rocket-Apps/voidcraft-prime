package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class WarpScenarioTest {

    private static final WarpScenario.Orders NONE = new WarpScenario.Orders() {
        @Override
        public List<String> navigation(String request) {
            return List.of();
        }

        @Override
        public List<String> drive(String request) {
            return List.of();
        }

        @Override
        public Warp.Progress progress(ShipKey ship) {
            return Warp.Progress.idle();
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }
    };

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void sheIsBuiltInSpaceWhereverThePlayerStands() {
        UUID player = UUID.randomUUID();
        ScenarioStartRequest asked = new ScenarioStartRequest(new DimensionKey("minecraft", "overworld"),
                new WorldPoint(1, 70, 2), 90, Optional.of(player));
        ScenarioStartRequest settled = new WarpScenario(false, Warp.Kind.NORMAL, NONE).settle(asked);
        assertEquals(SpaceDimension.KEY, settled.dimension());
        assertEquals(Optional.of(player), settled.player());
    }

    @Test
    void bothHalvesAreRegisteredByNameAndLeaveThePlayerTheirHands() {
        ScenarioRegistry registry = ScenarioCatalog.builtIn();
        for (Warp.Kind kind : Warp.Kind.values()) {
            registry = registry.register(new WarpScenario(false, kind, NONE))
                    .register(new WarpScenario(true, kind, NONE));
        }
        for (String name : List.of("warp", "warp-watch", "transwarp", "transwarp-watch", "riptide", "riptide-watch")) {
            assertFalse(registry.find(name).orElseThrow().guardsArena());
        }
    }
}
