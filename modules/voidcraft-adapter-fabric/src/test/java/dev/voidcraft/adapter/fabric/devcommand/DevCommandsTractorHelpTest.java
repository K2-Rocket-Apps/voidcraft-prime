package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The owner, 2027-01-02: {@code scenario tractor} alone was "Unknown or incomplete command". It answers with the
 * tractor films' lines to type, as the server's scenario control words them.
 */
class DevCommandsTractorHelpTest {

    private static final List<String> FILMS = List.of("tractor films:",
            "  /voidcraftdev scenario tractor bringin - a film");

    private final List<String> said = new ArrayList<>();

    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    void tractorAloneAnswersWithTheFilms() throws CommandSyntaxException {
        DevCommandBridge.install((DevCommandGateway) Proxy.newProxyInstance(
                DevCommandGateway.class.getClassLoader(), new Class<?>[] {DevCommandGateway.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("scenarioTractorFilms")) {
                        return FILMS;
                    }
                    throw new UnsupportedOperationException(method.getName());
                }));
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);
        String line = "voidcraftdev scenario tractor";
        ParseResults<CommandSourceStack> parsed = dispatcher.parse(line, source());
        assertEquals("", parsed.getReader().getRemaining(), line);
        assertNotNull(parsed.getContext().getCommand(), "scenario tractor is a whole command");
        dispatcher.execute(parsed);
        assertEquals(FILMS, said);
    }

    private CommandSourceStack source() {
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
        return new CommandSourceStack(capture, Vec3.ZERO, Vec2.ZERO, null, 4, "test", Component.literal("test"),
                null, null);
    }
}
