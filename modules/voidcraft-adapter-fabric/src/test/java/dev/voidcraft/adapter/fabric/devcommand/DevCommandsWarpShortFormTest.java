package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.WarpShortForm;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The owner, 2026-12-29, typed {@code /voidcraftdev warp 7} and was told "expected: warp status | <ship> inspect|...".
 * {@code warp}, {@code transwarp} and {@code riptide}, with a number and {@code watch} in either order, are the
 * scenario's own start, through the very helpers {@code scenario <name> ...} uses; {@code stop} is
 * {@code scenario stop}; every ship order still reaches the gateway as it was typed.
 */
class DevCommandsWarpShortFormTest {

    private final List<String> said = new ArrayList<>();
    private final List<String> calls = new ArrayList<>();
    private CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeEach
    void install() {
        DevCommandBridge.install((DevCommandGateway) Proxy.newProxyInstance(
                DevCommandGateway.class.getClassLoader(), new Class<?>[] {DevCommandGateway.class},
                (proxy, method, args) -> {
                    calls.add(method.getName() + (args == null ? "" : Arrays.toString(args)));
                    return switch (method.getName()) {
                        case "scenarioStop" -> List.of("scenario stopped");
                        case "warp" -> List.of("warp order " + args[0]);
                        case "scenarioNames" -> List.of("warp", "transwarp", "riptide");
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                }));
        dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);
    }

    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    void theShortFormIsTheScenariosOwnStart() {
        for (String verb : List.of("warp", "transwarp", "riptide")) {
            for (String rest : List.of(" 7", " 1", " 7 watch", " watch 7", " watch", " 3 watch")) {
                List<String> shortForm = run("voidcraftdev " + verb + rest);
                List<String> scenario = run("voidcraftdev scenario " + verb + rest);
                assertFalse(shortForm.isEmpty(), verb + rest);
                assertEquals(scenario, shortForm, verb + rest);
            }
            // From the console the start asks where to stage it, as "scenario warp 7" does: it reached the start.
            assertEquals(List.of("from the console, name where to stage it: /voidcraftdev scenario " + verb
                    + " <x> <y> <z> [<count>]"), run("voidcraftdev " + verb + " 7"));
            assertEquals(List.of("only a player can watch"), run("voidcraftdev " + verb + " 7 watch"));
        }
        assertEquals(run("voidcraftdev scenario transwarp"), run("voidcraftdev transwarp"));
        assertEquals(run("voidcraftdev scenario riptide"), run("voidcraftdev riptide"));
        assertFalse(calls.stream().anyMatch(call -> call.startsWith("warp[")), calls::toString);
    }

    @Test
    void stopIsScenarioStop() {
        for (String verb : List.of("warp", "transwarp", "riptide")) {
            calls.clear();
            assertEquals(List.of("scenario stopped"), run("voidcraftdev " + verb + " stop"));
            assertEquals(List.of("scenarioStop"), calls);
        }
        calls.clear();
        assertEquals(run("voidcraftdev scenario stop"), run("voidcraftdev warp stop"));
    }

    @Test
    void everyShipOrderStillReachesTheGatewayAsTyped() {
        for (String request : List.of("status", "12 inspect", "12 arm", "12 confirm", "12 engage", "12 abort",
                "12 resume", "12 return", "12 emergency", "12 normal", "12 transwarp", "12 riptide",
                "12 hazard drag 40", "12 turbulence", "7 engage", "foo engage")) {
            calls.clear();
            assertEquals(List.of("warp order " + request), run("voidcraftdev warp " + request), request);
            assertEquals(List.of("warp[" + request + "]"), calls, request);
        }
        calls.clear();
        assertEquals(List.of("warp order status"), run("voidcraftdev warp"));
    }

    @Test
    void turbulenceFromTheConsoleAsksForTheShipInOneSentence() {
        calls.clear();
        assertEquals(List.of("From the console name the ship: /voidcraftdev warp <ship> turbulence"),
                run("voidcraftdev warp turbulence"));
        assertEquals(List.of(), calls);
    }

    @Test
    void aCountOutOfRangeIsOneSentenceAndNothingIsStarted() {
        for (String verb : List.of("warp", "transwarp", "riptide")) {
            for (String count : List.of("0", "8", "20")) {
                calls.clear();
                List<String> lines = run("voidcraftdev " + verb + " " + count);
                assertEquals(1, lines.size(), lines::toString);
                assertEquals("/voidcraftdev " + verb + " takes 1 to 7 ships, not " + count + ".", lines.get(0));
                assertEquals(List.of(), calls);
            }
        }
    }

    @Test
    void anythingElseOnTranswarpOrRiptideNamesTheEasyFormFirst() {
        for (String verb : List.of("transwarp", "riptide")) {
            assertEquals(List.of(WarpShortForm.usage(verb)), run("voidcraftdev " + verb + " 7 engage"));
            assertEquals(List.of(WarpShortForm.usage(verb)), run("voidcraftdev " + verb + " now"));
        }
    }

    @Test
    void completionOffersTheNumbersWatchAndStop() {
        for (String verb : List.of("warp", "transwarp", "riptide")) {
            List<String> offered = suggested("voidcraftdev " + verb + " ");
            assertTrue(offered.containsAll(List.of("1", "2", "3", "4", "5", "6", "7", "watch", "stop")),
                    verb + ": " + offered);
            assertTrue(suggested("voidcraftdev " + verb + " 7 ").contains("7 watch"), verb);
            assertTrue(suggested("voidcraftdev " + verb + " watch ").contains("watch 5"), verb);
        }
        assertTrue(suggested("voidcraftdev warp ").contains("status"));
    }

    private List<String> run(String line) {
        said.clear();
        ParseResults<CommandSourceStack> parsed = dispatcher.parse(line, source());
        assertEquals("", parsed.getReader().getRemaining(), line);
        try {
            dispatcher.execute(parsed);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException syntax) {
            throw new AssertionError(line, syntax);
        }
        return List.copyOf(said);
    }

    private List<String> suggested(String line) {
        return dispatcher.getCompletionSuggestions(dispatcher.parse(line, source())).join().getList().stream()
                .map(Suggestion::getText).toList();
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
