package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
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
 * {@code /voidcraftdev ship space} and {@code ship overworld} (Issue #745): each form reaches its verb with the ship
 * typed and the anchor typed or none, {@code status} reaches its own verb, {@code here} is refused from the console, a
 * gateway refusal reaches the sender, and the commands sit behind the suite's permission-level-4 gate. What the move
 * does is {@code SpaceRelocationPlannerTest}'s and the live smoke's concern.
 */
class DevCommandsShipSpaceTest {

    private final List<String> calls = new ArrayList<>();
    private final List<String> said = new ArrayList<>();

    @AfterEach
    void uninstall() {
        DevCommandBridge.uninstall();
    }

    @Test
    @DisplayName("an id alone sends her to the default arrival; an id and a point names her anchor")
    void routing() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();

        assertEquals(1, run(dispatcher, "voidcraftdev ship space 12"));
        assertEquals(List.of("resolveShip(12)", "shipSpace(ship#12, default)"), calls);
        assertEquals(List.of("sending"), said);

        assertEquals(1, run(dispatcher, "voidcraftdev ship space 12 1000 200 -3000.5"));
        assertEquals(List.of("resolveShip(12)", "shipSpace(ship#12, 1000.0 200.0 -3000.5)"), calls);

        assertEquals(1, run(dispatcher, "voidcraftdev ship overworld 12"));
        assertEquals(List.of("resolveShip(12)", "shipOverworld(ship#12, default)"), calls);

        assertEquals(1, run(dispatcher, "voidcraftdev ship overworld 12 8 -60 8"));
        assertEquals(List.of("resolveShip(12)", "shipOverworld(ship#12, 8.0 -60.0 8.0)"), calls);

        assertEquals(1, run(dispatcher, "voidcraftdev ship space status"));
        assertEquals(List.of("shipSpaceStatus()"), calls);
        assertEquals(List.of("status line"), said);
    }

    @Test
    @DisplayName("here needs a player, so from the console it is refused rather than guessed")
    void hereFromTheConsole() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        assertEquals(0, run(dispatcher, "voidcraftdev ship space here"));
        assertEquals(List.of("'here' requires a player source; pass an explicit ship id from console"), said);
        assertEquals(0, run(dispatcher, "voidcraftdev ship overworld here"));
        assertTrue(calls.isEmpty(), "nothing reached the gateway: " + calls);
    }

    @Test
    @DisplayName("a refusal from the gateway reaches the sender as a failure")
    void refusal() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        assertEquals(0, run(dispatcher, "voidcraftdev ship space 99"));
        assertEquals(List.of("ship 99 not sent: she is already in voidcraft:space"), said);
    }

    @Test
    @DisplayName("every form shares the suite's permission-level-4 gate")
    void permissionGate() {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        for (String line : List.of("voidcraftdev ship space 12", "voidcraftdev ship space here",
                "voidcraftdev ship space 12 0 100 0", "voidcraftdev ship space status",
                "voidcraftdev ship overworld 12", "voidcraftdev ship overworld here 0 64 0")) {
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
                        yield new ShipHandle(new ShipKey(Long.parseLong((String) args[0])), ShipEpoch.INITIAL);
                    }
                    case "shipSpace" -> {
                        ShipHandle ship = (ShipHandle) args[0];
                        if (ship.ship().value() == 99) {
                            throw new DevCommandGatewayException("ship 99 not sent: she is already in voidcraft:space");
                        }
                        @SuppressWarnings("unchecked")
                        Optional<WorldPoint> at = (Optional<WorldPoint>) args[1];
                        calls.add("shipSpace(" + ship.ship() + ", "
                                + at.map(p -> p.x() + " " + p.y() + " " + p.z()).orElse("default") + ")");
                        yield List.of("sending");
                    }
                    case "shipOverworld" -> {
                        @SuppressWarnings("unchecked")
                        Optional<WorldPoint> at = (Optional<WorldPoint>) args[1];
                        calls.add("shipOverworld(" + ((ShipHandle) args[0]).ship() + ", "
                                + at.map(p -> p.x() + " " + p.y() + " " + p.z()).orElse("default") + ")");
                        yield List.of("bringing back");
                    }
                    case "shipSpaceStatus" -> {
                        calls.add("shipSpaceStatus()");
                        yield List.of("status line");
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
