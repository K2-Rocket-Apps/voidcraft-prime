package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev ship select} and {@code ship copy}: each form reaches its gateway verb with the ship the
 * developer named, a bare {@code copy} names none (so the gateway uses the operator's selection), replies and refusals
 * reach the sender, and the pair sits behind the suite's permission-level-4 gate. What the gateway does with them is
 * {@code ShipCopyIntegrationTest}'s concern.
 */
class DevCommandsShipCopyTest {

    private final List<String> calls = new ArrayList<>();
    private final List<String> said = new ArrayList<>();

    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    @DisplayName("select and copy reach their gateway verbs with the ship typed, or none for a bare copy")
    void routing() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();

        assertEquals(1, run(dispatcher, "voidcraftdev ship select 12"));
        assertEquals(List.of("resolveShip(12)", "shipSelect(ship#12)"), calls);
        assertEquals(List.of("selected ship#12"), said);

        assertEquals(1, run(dispatcher, "voidcraftdev ship select"));
        assertEquals(List.of("shipSelection()"), calls);
        assertEquals(List.of("selection line"), said);

        assertEquals(1, run(dispatcher, "voidcraftdev ship copy"));
        assertEquals(List.of("shipCopy(selection)"), calls,
                "a bare copy names no ship; the gateway uses the selection");
        assertEquals(List.of("copying"), said);

        assertEquals(1, run(dispatcher, "voidcraftdev ship copy 34"));
        assertEquals(List.of("resolveShip(34)", "shipCopy(ship#34)"), calls);
    }

    @Test
    @DisplayName("here needs a player, so from the console it is refused rather than guessed")
    void hereFromTheConsole() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        assertEquals(0, run(dispatcher, "voidcraftdev ship select here"));
        assertEquals(List.of("'here' requires a player source; pass an explicit ship id from console"), said);
        assertEquals(0, run(dispatcher, "voidcraftdev ship copy here"));
        assertTrue(calls.isEmpty(), "nothing reached the gateway: " + calls);
    }

    @Test
    @DisplayName("a refusal from the gateway reaches the sender as a failure")
    void refusal() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        assertEquals(0, run(dispatcher, "voidcraftdev ship copy 99"));
        assertEquals(List.of("ship#99 is not usable: SHIP_UNKNOWN"), said);
    }

    @Test
    @DisplayName("select and copy share the suite's permission-level-4 gate")
    void permissionGate() {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        for (String line : List.of("voidcraftdev ship select 12", "voidcraftdev ship copy",
                "voidcraftdev ship copy 12")) {
            ParseResults<CommandSourceStack> denied = dispatcher.parse(line, source(2));
            assertTrue(denied.getContext().getNodes().isEmpty(), "a level-2 operator does not reach the root: " + line);
            ParseResults<CommandSourceStack> allowed = dispatcher.parse(line, source(4));
            assertEquals("", allowed.getReader().getRemaining(), line);
            assertFalse(allowed.getContext().getNodes().isEmpty());
            assertTrue(allowed.getContext().getCommand() != null, line + " is executable");
        }
    }

    private CommandDispatcher<CommandSourceStack> dispatcher() {
        DevCommandBridge.install((DevCommandGateway) Proxy.newProxyInstance(
                DevCommandGateway.class.getClassLoader(), new Class<?>[] {DevCommandGateway.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "resolveShip" -> {
                        calls.add("resolveShip(" + args[0] + ")");
                        if (args[0].equals("99")) {
                            throw new DevCommandGatewayException("ship#99 is not usable: SHIP_UNKNOWN");
                        }
                        yield new ShipHandle(new ShipKey(Long.parseLong((String) args[0])), ShipEpoch.INITIAL);
                    }
                    case "shipSelect" -> {
                        calls.add("shipSelect(" + ((ShipHandle) args[1]).ship() + ")");
                        yield "selected " + ((ShipHandle) args[1]).ship();
                    }
                    case "shipSelection" -> {
                        calls.add("shipSelection()");
                        yield List.of("selection line");
                    }
                    case "shipCopy" -> {
                        @SuppressWarnings("unchecked")
                        Optional<ShipHandle> named = (Optional<ShipHandle>) args[1];
                        assertTrue(args[0] instanceof ActorKey, "the operator is named so the selection is theirs");
                        calls.add("shipCopy(" + named.map(handle -> handle.ship().toString()).orElse("selection")
                                + ")");
                        yield List.of("copying");
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }));
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);
        return dispatcher;
    }

    private int run(CommandDispatcher<CommandSourceStack> dispatcher, String line) throws CommandSyntaxException {
        calls.clear();
        said.clear();
        return dispatcher.execute(line, source(4));
    }

    private CommandSourceStack source(int permissionLevel) {
        CommandSource capture = new CommandSource() {
            @Override
            public void sendSystemMessage(Component message) {
                said.add(message.getString());
            }

            @Override
            public boolean acceptsSuccess() {
                return true;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        };
        return new CommandSourceStack(
                capture, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }
}
