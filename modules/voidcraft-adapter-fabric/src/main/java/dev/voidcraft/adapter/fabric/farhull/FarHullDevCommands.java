package dev.voidcraft.adapter.fabric.farhull;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * Issue #999's operator lines, behind the developer-command flag and permission level 4 like the rest of
 * {@code /voidcraftdev}:
 * <ul>
 *   <li>{@code /voidcraftdev farhull}: the far-hull service's settings and counters, each viewer's stream, and every
 *       hull being sent: active or dormant, her shape's revision, each level's quads and bytes, and how many players
 *       are sent her;</li>
 *   <li>{@code /voidcraftdev farhull gallery [space]}: the far-ship gallery, an Endeavour, a Tempest and a Cosco
 *       built along the player's heading at distances up to many kilometres (in {@code voidcraft:space} with
 *       {@code space}), for judging how a far hull looks and when it hands over to the engine's own;</li>
 *   <li>{@code /voidcraftdev terrain} (Issue #1002): the distant-terrain service's settings, counters and each
 *       player's queue.</li>
 * </ul>
 */
public final class FarHullDevCommands {

    private FarHullDevCommands() {
    }

    /**
     * @param dispatcher the command dispatcher
     * @param lines the service's lines, empty when it is not running
     * @param gallery starts the gallery for a player ({@code true} for space), answering its lines
     * @param terrain Issue #1002's distant-terrain service's lines, empty when it is not running
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, Supplier<List<String>> lines,
            BiFunction<ServerPlayer, Boolean, List<String>> gallery, Supplier<List<String>> terrain) {
        Objects.requireNonNull(lines, "lines");
        Objects.requireNonNull(gallery, "gallery");
        Objects.requireNonNull(terrain, "terrain");
        dispatcher.register(Commands.literal("voidcraftdev")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("farhull")
                        .executes(ctx -> print(ctx.getSource(), lines.get(), "far hulls are not running"))
                        .then(Commands.literal("gallery")
                                .executes(ctx -> gallery(ctx.getSource(), gallery, false))
                                .then(Commands.literal("space")
                                        .executes(ctx -> gallery(ctx.getSource(), gallery, true)))))
                .then(Commands.literal("terrain")
                        .executes(ctx -> print(ctx.getSource(), terrain.get(), "distant terrain is not running"))));
    }

    private static int gallery(CommandSourceStack source, BiFunction<ServerPlayer, Boolean, List<String>> gallery,
            boolean space) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        return print(source, gallery.apply(player, space), "the gallery is not available");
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
