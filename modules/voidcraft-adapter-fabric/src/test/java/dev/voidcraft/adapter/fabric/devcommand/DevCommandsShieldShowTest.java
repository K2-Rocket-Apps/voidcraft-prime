package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.ShieldShow;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev shield show}: each form reaches the gateway with the steps, energy and ship it names, an
 * unknown weapon is refused before the gateway is asked, weapon names tab-complete, and the suite's permission gate
 * holds. What the show then sends is {@code ShieldShowTest}'s and the live run's concern.
 */
class DevCommandsShieldShowTest {

    private final List<String> calls = new ArrayList<>();
    private final List<String> said = new ArrayList<>();

    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    void aBareShowIsEveryStepOnTheNearestShipAtDefaultEnergies() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        assertEquals(1, run(dispatcher, "voidcraftdev shield show"));
        assertEquals(List.of("shieldShow(nearest, " + words(List.of(ShieldShow.Step.values())) + ", default)"),
                calls);
        assertEquals(List.of("started"), said);
        run(dispatcher, "voidcraftdev shield show all");
        assertEquals(List.of("shieldShow(nearest, " + words(List.of(ShieldShow.Step.values())) + ", default)"),
                calls);
    }

    @Test
    void aWeaponAnEnergyAndAShipAreEachPassedOn() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        run(dispatcher, "voidcraftdev shield show torpedo");
        assertEquals(List.of("shieldShow(nearest, [torpedo], default)"), calls);
        run(dispatcher, "voidcraftdev shield show beam 0.3");
        assertEquals(List.of("shieldShow(nearest, [beam], 0.3)"), calls);
        run(dispatcher, "voidcraftdev shield show flak 0.9 7");
        assertEquals(List.of("resolveShip(7)", "shieldShow(ship#7, [flak], 0.9)"), calls);
    }

    @Test
    void aFallIsAlwaysFollowedByItsReturn() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        run(dispatcher, "voidcraftdev shield show fall");
        assertEquals(List.of("shieldShow(nearest, [fall, return], default)"), calls);
    }

    @Test
    void anUnknownWeaponIsRefusedWithoutAskingTheGateway() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        assertEquals(0, run(dispatcher, "voidcraftdev shield show laser"));
        assertTrue(calls.isEmpty(), calls.toString());
        assertEquals(1, said.size());
        assertTrue(said.get(0).contains("unknown weapon 'laser'"), said.get(0));
    }

    @Test
    void stopEndsEveryShowOrOneShips() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        run(dispatcher, "voidcraftdev shield show stop");
        assertEquals(List.of("shieldShowStop(all)"), calls);
        run(dispatcher, "voidcraftdev shield show stop 7");
        assertEquals(List.of("resolveShip(7)", "shieldShowStop(ship#7)"), calls);
    }

    @Test
    void weaponNamesTabComplete() throws Exception {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        ParseResults<CommandSourceStack> parsed = dispatcher.parse("voidcraftdev shield show ", source(4));
        List<String> offered = dispatcher.getCompletionSuggestions(parsed).get().getList().stream()
                .map(Suggestion::getText).toList();
        for (String word : ShieldShow.words()) {
            assertTrue(offered.contains(word), word + " in " + offered);
        }
    }

    @Test
    void showSharesTheSuitesPermissionGate() {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        ParseResults<CommandSourceStack> denied = dispatcher.parse("voidcraftdev shield show beam", source(2));
        assertTrue(denied.getContext().getNodes().isEmpty(), "a level-2 operator does not reach the root");
        ParseResults<CommandSourceStack> allowed = dispatcher.parse("voidcraftdev shield show beam", source(4));
        assertEquals("", allowed.getReader().getRemaining());
    }

    private static String words(List<ShieldShow.Step> steps) {
        return steps.stream().map(ShieldShow.Step::word).toList().toString();
    }

    @SuppressWarnings("unchecked")
    private CommandDispatcher<CommandSourceStack> dispatcher() {
        DevCommandBridge.install((DevCommandGateway) Proxy.newProxyInstance(
                DevCommandGateway.class.getClassLoader(), new Class<?>[] {DevCommandGateway.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "resolveShip" -> {
                        calls.add("resolveShip(" + args[0] + ")");
                        yield new ShipHandle(new ShipKey(Long.parseLong((String) args[0])), ShipEpoch.INITIAL);
                    }
                    case "shieldShow" -> {
                        calls.add("shieldShow(" + ship((Optional<ShipHandle>) args[0]) + ", "
                                + words((List<ShieldShow.Step>) args[1]) + ", " + energy((OptionalDouble) args[2])
                                + ")");
                        yield "started";
                    }
                    case "shieldShowStop" -> {
                        Optional<ShipHandle> ship = (Optional<ShipHandle>) args[0];
                        calls.add("shieldShowStop(" + (ship.isPresent() ? ship(ship) : "all") + ")");
                        yield "stopped";
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }));
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);
        return dispatcher;
    }

    private static String ship(Optional<ShipHandle> ship) {
        return ship.map(handle -> "ship#" + handle.ship().value()).orElse("nearest");
    }

    private static String energy(OptionalDouble energy) {
        return energy.isPresent() ? Double.toString(energy.getAsDouble()) : "default";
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
