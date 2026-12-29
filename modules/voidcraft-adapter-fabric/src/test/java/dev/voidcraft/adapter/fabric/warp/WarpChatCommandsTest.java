package dev.voidcraft.adapter.fabric.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

/** ADR-0185: {@code /warp factor <1-9>} is the factor the panel's keys send, bounded where it is typed. */
class WarpChatCommandsTest {

    @Test
    void factorArgumentIsBounded() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        WarpChatCommands.register(dispatcher);
        for (int factor = 1; factor <= 9; factor++) {
            assertTrue(complete(dispatcher, "warp factor " + factor), "factor " + factor);
        }
        assertFalse(complete(dispatcher, "warp factor 0"));
        assertFalse(complete(dispatcher, "warp factor 10"));
        assertFalse(complete(dispatcher, "warp factor"));
        assertTrue(complete(dispatcher, "warp riptide"));
    }

    private static boolean complete(CommandDispatcher<CommandSourceStack> dispatcher, String line) {
        var parse = dispatcher.parse(line, null);
        return parse.getExceptions().isEmpty() && !parse.getReader().canRead()
                && parse.getContext().getCommand() != null;
    }
}
