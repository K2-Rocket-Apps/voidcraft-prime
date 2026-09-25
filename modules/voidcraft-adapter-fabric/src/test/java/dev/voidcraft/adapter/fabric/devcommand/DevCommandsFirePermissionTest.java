package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #107: the live-fire verb is behind the suite's permission gate, and parses the arguments it
 * documents.
 *
 * <p>The flag half of the gate is not here: without {@code -Dvoidcraft.devCommands=true} the
 * composition root never calls {@link DevCommands#register} at all, which {@code
 * scripts/torpedo-cascade-smoke.sh} checks against a real server that booted without it.
 */
class DevCommandsFirePermissionTest {

    @Test
    @DisplayName("an operator below permission level 4 cannot reach fire at all")
    void fireRequiresPermissionLevelFour() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);

        ParseResults<CommandSourceStack> denied = dispatcher.parse("voidcraftdev fire 2 7 3", source(2));
        assertTrue(denied.getContext().getNodes().isEmpty(),
                "a level-2 operator must not even resolve the voidcraftdev root");
        assertFalse(denied.getReader().getRemaining().isEmpty());

        ParseResults<CommandSourceStack> allowed = dispatcher.parse("voidcraftdev fire 2 7 3", source(4));
        assertEquals("", allowed.getReader().getRemaining(), "level 4 parses the whole line");
        assertTrue(allowed.getExceptions().isEmpty(), allowed.getExceptions().toString());
        assertEquals(5, allowed.getContext().getNodes().size(),
                "voidcraftdev, fire, ship, mount, and target each resolve to a node");
        assertTrue(allowed.getContext().getCommand() != null, "and the targeted form is executable");
    }

    @Test
    @DisplayName("the target is optional, and a mount id must be a positive number")
    void fireArguments() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);

        ParseResults<CommandSourceStack> untargeted = dispatcher.parse("voidcraftdev fire 2 7", source(4));
        assertEquals("", untargeted.getReader().getRemaining());
        assertTrue(untargeted.getContext().getCommand() != null, "fire <ship> <mount> is executable");

        ParseResults<CommandSourceStack> zeroMount = dispatcher.parse("voidcraftdev fire 2 0", source(4));
        assertFalse(zeroMount.getExceptions().isEmpty() && zeroMount.getReader().getRemaining().isEmpty(),
                "component ids start at 1");
    }

    private static CommandSourceStack source(int permissionLevel) {
        return new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }
}
