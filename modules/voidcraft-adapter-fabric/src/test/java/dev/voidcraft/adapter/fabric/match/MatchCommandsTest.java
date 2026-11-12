package dev.voidcraft.adapter.fabric.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import dev.voidcraft.adapter.fabric.devcommand.DevCommands;
import java.util.Optional;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * Issue #313: {@code /vcmatch} is its own command under its own permission node, not a branch of
 * {@code /voidcraftdev}: an operator at the node's level reaches it with no developer flag and without the
 * developer suite's level 4, and a player below it cannot resolve it at all.
 */
class MatchCommandsTest {

    @Test
    void theNodeResolvesToOperatorLevelThreeAndNeedsNoDevFlag() {
        assertFalse(Boolean.getBoolean("voidcraft.devCommands"));
        assertEquals("voidcraft.match.operator", MatchCommands.PERMISSION_NODE);
        assertEquals(3, MatchCommands.permissionLevel());
        String before = System.getProperty(MatchCommands.PERMISSION_LEVEL_PROPERTY);
        try {
            System.setProperty(MatchCommands.PERMISSION_LEVEL_PROPERTY, "2");
            assertEquals(3, MatchCommands.permissionLevel(), "never the level command blocks run at");
            System.setProperty(MatchCommands.PERMISSION_LEVEL_PROPERTY, "4");
            assertEquals(4, MatchCommands.permissionLevel());
        } finally {
            if (before == null) {
                System.clearProperty(MatchCommands.PERMISSION_LEVEL_PROPERTY);
            } else {
                System.setProperty(MatchCommands.PERMISSION_LEVEL_PROPERTY, before);
            }
        }
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        MatchCommands.register(dispatcher, Optional::empty);

        for (String line : new String[] {"vcmatch start", "vcmatch start 2", "vcmatch start 1 600", "vcmatch abort",
                "vcmatch status", "vcmatch history", "vcmatch history 100"}) {
            ParseResults<CommandSourceStack> allowed = dispatcher.parse(line, source(3));
            assertEquals("", allowed.getReader().getRemaining(), line);
            assertTrue(allowed.getExceptions().isEmpty(), line + ": " + allowed.getExceptions());
            assertNotNull(allowed.getContext().getCommand(), line + " is executable");

            ParseResults<CommandSourceStack> denied = dispatcher.parse(line, source(2));
            assertTrue(denied.getContext().getNodes().isEmpty(), "a level-2 player must not resolve " + line);
        }
        ParseResults<CommandSourceStack> three = dispatcher.parse("vcmatch start 3", source(3));
        assertTrue(!three.getExceptions().isEmpty() || !three.getReader().getRemaining().isEmpty(),
                "a side fields 1 or 2 ships");
        assertThrows(com.mojang.brigadier.exceptions.CommandSyntaxException.class,
                () -> dispatcher.execute("vcmatch start 3", source(3)));
    }

    @Test
    void theMatchOperatorIsNotADeveloper() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        MatchCommands.register(dispatcher, Optional::empty);
        DevCommands.register(dispatcher);
        assertTrue(dispatcher.parse("voidcraftdev scenario list", source(3)).getContext().getNodes().isEmpty(),
                "level 3 runs matches but does not reach the developer suite");
        assertFalse(dispatcher.parse("vcmatch status", source(3)).getContext().getNodes().isEmpty());
    }

    @Test
    void crewIsAPlayersOwnCommandAndNamesOnlyASeat() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        MatchCommands.registerCrew(dispatcher, Optional::empty);
        // The console is no player: it has no seat to ask for, whatever its level.
        assertTrue(dispatcher.parse("crew role helm", source(4)).getContext().getNodes().isEmpty());
        assertTrue(dispatcher.parse("crew", source(4)).getContext().getNodes().isEmpty());
        // A seat is one word: there is no argument through which a client could name a ship, a side or a player.
        com.mojang.brigadier.tree.CommandNode<CommandSourceStack> role = dispatcher.getRoot().getChild("crew")
                .getChild("role");
        assertEquals(1, role.getChildren().size());
        assertEquals("seat", role.getChildren().iterator().next().getName());
        assertTrue(role.getChildren().iterator().next().getChildren().isEmpty());
    }

    @Test
    void anUnavailableRuntimeIsAFailureNotACrash() throws Exception {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        MatchCommands.register(dispatcher, Optional::empty);
        assertEquals(0, dispatcher.execute("vcmatch status", source(3)));
    }

    private static CommandSourceStack source(int permissionLevel) {
        return new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }
}
