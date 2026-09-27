package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0059: {@code /voidcraftdev timescale} routes each form to its gateway verb with the text the
 * developer typed, prints every reply line, turns a refusal into a failure message, and sits behind
 * the suite's permission gate. What the gateway answers is {@code DevTimescaleTest}'s concern.
 */
class DevCommandsTimescaleTest {

    private final List<String> calls = new ArrayList<>();
    private final List<String> said = new ArrayList<>();

    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    @DisplayName("each form reaches its gateway verb, and replies and refusals reach the sender")
    void routing() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();

        assertEquals(1, run(dispatcher, "voidcraftdev timescale"));
        assertEquals(List.of("timescale()"), calls);
        assertEquals(List.of("Voidcraft simulation timescale: 1.0x"), said);

        assertEquals(2, run(dispatcher, "voidcraftdev timescale 0.25"));
        assertEquals(List.of("setTimescale(0.25)"), calls);
        assertEquals(List.of("set 0.25", "second line"), said);

        run(dispatcher, "voidcraftdev timescale 1");
        assertEquals(List.of("setTimescale(1)"), calls);

        run(dispatcher, "voidcraftdev timescale reset");
        assertEquals(List.of("resetTimescale()"), calls, "the literal wins over the scale argument");

        assertEquals(0, run(dispatcher, "voidcraftdev timescale 2"));
        assertEquals(List.of("setTimescale(2)"), calls);
        assertEquals(List.of("refused 2"), said, "a refusal reaches the sender as a failure");
    }

    @Test
    @DisplayName("timescale shares the suite's permission-level-4 gate")
    void permissionGate() {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        ParseResults<CommandSourceStack> denied = dispatcher.parse("voidcraftdev timescale 0.25", source(2));
        assertTrue(denied.getContext().getNodes().isEmpty(), "a level-2 operator does not reach the root");
        ParseResults<CommandSourceStack> allowed = dispatcher.parse("voidcraftdev timescale 0.25", source(4));
        assertEquals("", allowed.getReader().getRemaining());
        assertTrue(allowed.getContext().getCommand() != null);
    }

    private CommandDispatcher<CommandSourceStack> dispatcher() {
        DevCommandBridge.install((DevCommandGateway) Proxy.newProxyInstance(
                DevCommandGateway.class.getClassLoader(), new Class<?>[] {DevCommandGateway.class},
                (proxy, method, args) -> {
                    String arg = args == null ? "" : String.valueOf(args[0]);
                    calls.add(method.getName() + "(" + arg + ")");
                    return switch (method.getName()) {
                        case "timescale" -> List.of("Voidcraft simulation timescale: 1.0x");
                        case "resetTimescale" -> List.of("reset");
                        case "setTimescale" -> {
                            if (arg.equals("2")) {
                                throw new DevCommandGatewayException("refused " + arg);
                            }
                            yield List.of("set " + arg, "second line");
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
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
