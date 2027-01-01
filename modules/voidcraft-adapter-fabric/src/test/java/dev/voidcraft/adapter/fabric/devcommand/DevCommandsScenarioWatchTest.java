package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario warp 5} and {@code scenario warp watch 5} (the owner, 2026-12-28): the number of ships that go to
 * warp together is the scenario's size, typed after its name, and the watcher's half takes it on either side of
 * {@code watch}.
 */
class DevCommandsScenarioWatchTest {

    private final List<String> said = new ArrayList<>();

    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    void watchTakesTheNumberAfterItOrBeforeIt() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        for (String line : List.of("voidcraftdev scenario warp watch", "voidcraftdev scenario warp watch 5",
                "voidcraftdev scenario warp 5 watch", "voidcraftdev scenario transwarp watch 7",
                "voidcraftdev scenario riptide 3 watch")) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(line, source());
            assertEquals("", parsed.getReader().getRemaining(), line);
            assertNotNull(parsed.getContext().getCommand(), line);
            said.clear();
            // From the console there is nobody to put outside: the watcher's half answers so, whatever the number.
            assertEquals(0, dispatcher.execute(parsed), line);
            assertEquals(List.of("only a player can watch"), said, line);
        }
    }

    @Test
    void theTractorFilmsAreLiteralsAndWatchIsTheirsToo() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        CommandNode<CommandSourceStack> tractor = dispatcher.getRoot().getChild("voidcraftdev").getChild("scenario")
                .getChild("tractor");
        assertNotNull(tractor, "scenario tractor is a word of the tree, not a name typed after scenario");
        for (String film : List.of("towline", "pushoff", "bringin")) {
            assertNotNull(tractor.getChild(film), film);
            assertNotNull(tractor.getChild(film).getChild("watch"), film + " watch");
            String line = "voidcraftdev scenario tractor " + film + " watch";
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(line, source());
            assertEquals("", parsed.getReader().getRemaining(), line);
            said.clear();
            assertEquals(0, dispatcher.execute(parsed), line);
            assertEquals(List.of("only a player can watch"), said, line);
        }
    }

    @Test
    void theUsageShowsTheNumber() {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        CommandNode<CommandSourceStack> name = dispatcher.getRoot().getChild("voidcraftdev").getChild("scenario")
                .getChild("name");
        Map<CommandNode<CommandSourceStack>, String> usage = dispatcher.getSmartUsage(name, source());
        // "[watch] [<count>]" after the name, and "[watch|<y>]" after a number: both shapes show the number.
        assertTrue(usage.values().contains("[watch] [<count>]"), usage::toString);
        assertTrue(usage.values().contains("[<x>] [watch|<y>]"), usage::toString);
    }

    private CommandDispatcher<CommandSourceStack> dispatcher() {
        DevCommandBridge.install((DevCommandGateway) Proxy.newProxyInstance(
                DevCommandGateway.class.getClassLoader(), new Class<?>[] {DevCommandGateway.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                }));
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);
        return dispatcher;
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
