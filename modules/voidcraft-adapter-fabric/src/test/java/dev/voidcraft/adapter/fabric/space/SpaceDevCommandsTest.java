package dev.voidcraft.adapter.fabric.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #38 slice 3: {@code /voidcraftdev space discoveries} and {@code space vessels [bind|unbind]} route to the
 * runtime with the text the operator typed, print every reply line as one line, and sit behind the suite's gate.
 */
class SpaceDevCommandsTest {

    private final List<String> calls = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new CommandDispatcher<>();
        SpaceDevCommands.register(dispatcher, new SpaceDiagnostics() {
            @Override
            public List<String> stats() {
                return List.of("stats");
            }

            @Override
            public List<String> resetStats() {
                return List.of("reset");
            }

            @Override
            public List<String> contentStatus() {
                return List.of("status");
            }

            @Override
            public List<String> contentReload() {
                return List.of("reload");
            }

            @Override
            public List<String> objectsNear(double x, double y, double z, int radiusMetres, int limit,
                    java.util.Optional<java.util.UUID> asPlayer) {
                return List.of("near");
            }

            @Override
            public List<String> inspect(String key, double x, double y, double z) {
                return List.of("inspect");
            }

            @Override
            public List<String> activity() {
                return List.of("activity");
            }

            @Override
            public List<String> verify(String key) {
                return List.of("verify");
            }

            @Override
            public List<String> discoveries(String player) {
                calls.add("discoveries(" + player + ")");
                return List.of("line one", "line\ntwo");
            }

            @Override
            public List<String> vessels() {
                calls.add("vessels()");
                return List.of("vessels line");
            }

            @Override
            public List<String> bindVessel(String key, long ship) {
                calls.add("bindVessel(" + key + ", " + ship + ")");
                return List.of("bound " + key);
            }

            @Override
            public List<String> unbindVessel(String key) {
                calls.add("unbindVessel(" + key + ")");
                return List.of("unbound " + key);
            }

            @Override
            public List<String> vesselSpawns() {
                calls.add("vesselSpawns()");
                return List.of("vessels: 1 declared with a spawn");
            }

            @Override
            public List<String> despawnVessel(String key, int revision) {
                calls.add("despawnVessel(" + key + ", " + revision + ")");
                return List.of("vessel " + key + " r1 REMOVED ship#4");
            }
        });
    }

    private int run(String line, int permissionLevel) throws CommandSyntaxException {
        calls.clear();
        said.clear();
        return dispatcher.execute(line, source(permissionLevel));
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
        return new CommandSourceStack(capture, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }

    @Test
    @DisplayName("bind reaches the runtime with the key as a resource location and the ship as a number")
    void bind() throws CommandSyntaxException {
        run("voidcraftdev space vessels bind voidcraft:harness 7", 4);
        assertEquals(List.of("bindVessel(voidcraft:harness, 7)"), calls);
        assertEquals(List.of("bound voidcraft:harness"), said);
        run("voidcraftdev space vessels bind my_pack:deep/ship_2 1234567890123", 4);
        assertEquals(List.of("bindVessel(my_pack:deep/ship_2, 1234567890123)"), calls);
    }

    @Test
    @DisplayName("unbind and the status forms route, and discoveries takes an optional player")
    void otherForms() throws CommandSyntaxException {
        run("voidcraftdev space vessels unbind voidcraft:harness", 4);
        assertEquals(List.of("unbindVessel(voidcraft:harness)"), calls);
        run("voidcraftdev space vessels", 4);
        assertEquals(List.of("vessels()"), calls);
        run("voidcraftdev space discoveries", 4);
        assertEquals(List.of("discoveries()"), calls, "no player is the empty name");
        run("voidcraftdev space discoveries SpaceWitnessA", 4);
        assertEquals(List.of("discoveries(SpaceWitnessA)"), calls);
    }

    @Test
    @DisplayName("status and despawn reach the vessel spawner (Issue #414), and despawn takes a resource location")
    void spawnerForms() throws CommandSyntaxException {
        run("voidcraftdev space vessels status", 4);
        assertEquals(List.of("vesselSpawns()"), calls);
        run("voidcraftdev space vessels despawn voidcraft:cradle_skiff", 4);
        assertEquals(List.of("despawnVessel(voidcraft:cradle_skiff, 0)"), calls);
        assertEquals(List.of("vessel voidcraft:cradle_skiff r1 REMOVED ship#4"), said);
        run("voidcraftdev space vessels despawn voidcraft:cradle_skiff 2", 4);
        assertEquals(List.of("despawnVessel(voidcraft:cradle_skiff, 2)"), calls);
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(
                "voidcraftdev space vessels despawn voidcraft:cradle_skiff 0", source(4)));
        assertThrows(CommandSyntaxException.class,
                () -> dispatcher.execute("voidcraftdev space vessels despawn", source(4)));
        assertThrows(CommandSyntaxException.class,
                () -> dispatcher.execute("voidcraftdev space vessels despawn voidcraft:cradle_skiff", source(2)),
                "level 4 only, like every space command");
    }

    @Test
    @DisplayName("a ship of zero or less, a ship that is not a number, a missing argument and a key with a character "
            + "no resource location has are refused by the parser, and call nothing")
    void parserRefusals() {
        for (String line : List.of("voidcraftdev space vessels bind voidcraft:harness 0",
                "voidcraftdev space vessels bind voidcraft:harness -3",
                "voidcraftdev space vessels bind voidcraft:harness ship",
                "voidcraftdev space vessels bind voidcraft:harness",
                "voidcraftdev space vessels bind Bad\"Key 3",
                "voidcraftdev space vessels unbind")) {
            calls.clear();
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(line, source(4)), line);
            assertEquals(List.of(), calls, line);
        }
    }

    @Test
    @DisplayName("a key with no namespace is not refused by the parser: the game reads it as minecraft:<name>, which "
            + "the runtime then refuses as undeclared (review minor 1)")
    void bareKeyIsMinecraft() throws CommandSyntaxException {
        run("voidcraftdev space vessels bind harness 3", 4);
        assertEquals(List.of("bindVessel(minecraft:harness, 3)"), calls);
        run("voidcraftdev space vessels unbind harness", 4);
        assertEquals(List.of("unbindVessel(minecraft:harness)"), calls);
    }

    @Test
    @DisplayName("every reply line is one line, however the runtime phrased it")
    void oneLineEach() throws CommandSyntaxException {
        run("voidcraftdev space discoveries", 4);
        assertEquals(2, said.size());
        for (String line : said) {
            assertTrue(line.chars().noneMatch(c -> c == '\n' || c == '\r'), line);
        }
    }

    @Test
    @DisplayName("the new commands share the suite's permission level 4: a level-2 operator does not reach them")
    void permissionGate() {
        for (String line : List.of("voidcraftdev space vessels", "voidcraftdev space discoveries",
                "voidcraftdev space vessels bind voidcraft:harness 7",
                "voidcraftdev space vessels unbind voidcraft:harness")) {
            ParseResults<CommandSourceStack> denied = dispatcher.parse(line, source(2));
            assertTrue(denied.getContext().getNodes().isEmpty(), line);
            ParseResults<CommandSourceStack> allowed = dispatcher.parse(line, source(4));
            assertEquals("", allowed.getReader().getRemaining(), line);
            assertTrue(allowed.getContext().getCommand() != null, line);
        }
    }

    @Test
    @DisplayName("space go, with or without a position, reaches the travel code; a console has no player to move and "
            + "is told how to name one, and a level-2 operator does not reach it")
    void go() throws CommandSyntaxException {
        assertEquals(0, run("voidcraftdev space go", 4));
        assertEquals(1, said.size());
        assertTrue(said.get(0).contains("only a player can go to space") && said.get(0).contains("execute as"),
                said.toString());
        assertEquals(0, run("voidcraftdev space go 2000000 128 1000", 4));
        assertTrue(said.get(0).contains("only a player"), said.toString());
        assertEquals(0, run("voidcraftdev space go ~ ~ ~", 4));
        assertThrows(CommandSyntaxException.class, () -> run("voidcraftdev space go 1 2", 4),
                "a position is three numbers or none");
        assertThrows(CommandSyntaxException.class, () -> run("voidcraftdev space go", 2));
    }
}
