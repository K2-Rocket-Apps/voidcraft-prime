package dev.voidcraft.adapter.fabric.gravity;

import com.mojang.brigadier.CommandDispatcher;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * Issue #513's operator lines, behind the developer-command flag and permission level 4 like the rest of
 * {@code /voidcraftdev}:
 * <ul>
 *   <li>{@code /voidcraftdev gravity}: how many held players' reports of their feet were believed, refused or ignored,
 *       how many holds the grace kept, every release by cause, and for each online player whether a field holds
 *       them, what their hold is judged from, and their last release with its cause;</li>
 *   <li>{@code /voidcraftdev residency}: for each loaded ship, the world chunks her physics residency tickets, the
 *       look-ahead they were given, and how many times her footprint has gone over the cap.</li>
 * </ul>
 * Both are reads.
 */
public final class CrewGravityDevCommands {

    private CrewGravityDevCommands() {
    }

    /**
     * @param dispatcher the command dispatcher
     * @param gravity the gravity hook's lines, empty when it is not running
     * @param residency the residency lines, empty when no ship is loaded
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, Supplier<List<String>> gravity,
            Supplier<List<String>> residency) {
        Objects.requireNonNull(gravity, "gravity");
        Objects.requireNonNull(residency, "residency");
        dispatcher.register(Commands.literal("voidcraftdev")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("gravity")
                        .executes(ctx -> print(ctx.getSource(), gravity.get(), "crew gravity is not running")))
                .then(Commands.literal("residency")
                        .executes(ctx -> print(ctx.getSource(), residency.get(), "no ship is loaded"))));
    }

    private static int print(CommandSourceStack source, List<String> lines, String none) {
        if (lines.isEmpty()) {
            source.sendFailure(Component.literal(none));
            return 0;
        }
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return lines.size();
    }
}
