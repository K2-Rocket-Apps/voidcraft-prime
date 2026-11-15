package dev.voidcraft.adapter.fabric.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.Optional;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ServerAdminCommandsTest {

    private static final List<String> LEAVES = List.of("match status", "match start", "match start 2",
            "match start 1 60", "match abort", "match extend 60", "queue list", "queue clear",
            "player kick-from-match Alice", "player move Alice lobby", "player move Alice queue", "arena check",
            "inspect ship 42 condition", "inspect ship 42 flight", "inspect ship 42 power");

    @Test
    void everyAdminLeafIsReachableAtLevelThreeAndHiddenFromPlayersAndCommandBlocks() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        ServerAdminCommands.register(dispatcher, 3, Optional::empty);

        assertNull(dispatcher.getRoot().getChild("voidcraftdev"));
        for (String leaf : LEAVES) {
            String command = "vcadmin " + leaf;
            var allowed = dispatcher.parse(command, source(3));
            assertEquals("", allowed.getReader().getRemaining(), command);
            assertNotNull(allowed.getContext().getCommand(), command);
            for (int permission : List.of(0, 2)) {
                assertTrue(dispatcher.parse(command, source(permission)).getContext().getNodes().isEmpty(), command);
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(command, source(permission)),
                        command);
            }
        }
    }

    @Test
    void raisingTheFallbackLevelAlsoHidesTheEntireCommand() throws CommandSyntaxException {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        ServerAdminCommands.register(dispatcher, 4, Optional::empty);
        assertTrue(dispatcher.parse("vcadmin match status", source(3)).getContext().getNodes().isEmpty());
        assertEquals(0, dispatcher.execute("vcadmin match status", source(4)), "runtime not yet available");
    }

    private static CommandSourceStack source(int permissionLevel) {
        return new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }
}
