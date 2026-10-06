package dev.voidcraft.adapter.fabric.space;

import com.mojang.brigadier.CommandDispatcher;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * {@code /voidcraftdev space stats} and {@code /voidcraftdev space stats reset}: Issue #37's
 * measurement surface for the space runtime — observers, active sectors, the runtime's own cost
 * per tick, the sky bytes it queued, the server's tick time and heap.
 *
 * <p>Registered only beside the other developer commands, behind the same
 * {@code -Dvoidcraft.devCommands=true} flag and permission level 4. It reads; it changes nothing
 * but its own counters.
 */
public final class SpaceDevCommands {

    private SpaceDevCommands() {
    }

    /**
     * @param dispatcher the command dispatcher
     * @param stats the current stats lines, empty when space is not running
     * @param reset resets the stats window and returns its confirmation
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
            Supplier<List<String>> stats, Supplier<List<String>> reset) {
        Objects.requireNonNull(stats, "stats");
        Objects.requireNonNull(reset, "reset");
        dispatcher.register(Commands.literal("voidcraftdev")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("space")
                        .then(Commands.literal("stats")
                                .executes(ctx -> print(ctx.getSource(), stats.get()))
                                .then(Commands.literal("reset")
                                        .executes(ctx -> print(ctx.getSource(), reset.get()))))));
    }

    private static int print(CommandSourceStack source, List<String> lines) {
        if (lines.isEmpty()) {
            source.sendFailure(Component.literal("space is not running"));
            return 0;
        }
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return lines.size();
    }
}
