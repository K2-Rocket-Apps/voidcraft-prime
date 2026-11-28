package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;

class CollisionDevCommandsTest {
    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    void routesOptionalEpisodeAndStatsResetToTheGateway() throws Exception {
        var calls = new ArrayList<String>();
        var ship = new ShipKey(7);
        DevCommandBridge.install((DevCommandGateway) Proxy.newProxyInstance(DevCommandGateway.class.getClassLoader(),
                new Class<?>[] {DevCommandGateway.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "resolveShip" -> throw new IllegalStateException("retired ship has no active handle");
                    case "inspectCollision" -> {
                        calls.add("inspect " + args[0] + " " + args[1]);
                        yield List.of("collision");
                    }
                    case "collisionStats" -> {
                        calls.add("stats " + args[0]);
                        yield List.of("stats");
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }));
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        DevCommands.register(dispatcher);
        assertEquals(1, dispatcher.execute("voidcraftdev inspect collision 7 ce-1-2", source(4)));
        assertEquals(1, dispatcher.execute("voidcraftdev collision stats reset", source(4)));
        assertEquals(List.of("inspect " + ship + " " + Optional.of("ce-1-2"), "stats true"), calls);
    }

    @Test
    void collisionInspectionAndStatsRequireOperatorAndParseEveryForm() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        DevCommands.register(dispatcher);
        for (String command : new String[] {"voidcraftdev inspect collision 7",
                "voidcraftdev inspect collision 7 ce-1-1", "voidcraftdev collision stats",
                "voidcraftdev collision stats reset"}) {
            var denied = dispatcher.parse(command, source(0));
            assertTrue(denied.getContext().getNodes().isEmpty(), command);
            var allowed = dispatcher.parse(command, source(4));
            assertEquals("", allowed.getReader().getRemaining(), command);
            assertNotNull(allowed.getContext().getCommand(), command);
        }
    }

    private static CommandSourceStack source(int permission) {
        return new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permission, "test",
                Component.literal("test"), null, null);
    }
}
