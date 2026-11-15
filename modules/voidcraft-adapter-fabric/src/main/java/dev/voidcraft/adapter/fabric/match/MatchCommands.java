package dev.voidcraft.adapter.fabric.match;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.match.MatchControl;
import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.application.match.MatchRole;
import net.minecraft.commands.SharedSuggestionProvider;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /vcmatch start|abort|status} (Issue #313): the operator surface of the server's one match.
 *
 * <p>It is not a developer command. It needs no {@code -Dvoidcraft.devCommands} and is not under
 * {@code /voidcraftdev}; it is gated by its own permission node, {@value #PERMISSION_NODE}. Until a permissions
 * API is composed (#324), the node resolves to a vanilla operator level: {@value #DEFAULT_PERMISSION_LEVEL} by
 * default (the level of {@code /ban} and {@code /op}), or {@code -Dvoidcraft.match.permissionLevel=<3-4>}; never 2,
 * the level command blocks and functions run at.
 *
 * <p>{@code start} takes every player connected when it is typed as a participant (the queue, #322, picks them
 * later), then optionally the ships a side (1 or 2) and a time limit in seconds.
 */
public final class MatchCommands {

    /** The match operator's permission node. */
    public static final String PERMISSION_NODE = "voidcraft.match.operator";
    /** The vanilla operator level the node resolves to by default. */
    public static final int DEFAULT_PERMISSION_LEVEL = 3;
    /** The property that changes it. */
    public static final String PERMISSION_LEVEL_PROPERTY = "voidcraft.match.permissionLevel";

    private MatchCommands() {
    }

    /**
     * @return the operator level {@value #PERMISSION_NODE} resolves to on this server
     */
    public static int permissionLevel() {
        int level = Integer.getInteger(PERMISSION_LEVEL_PROPERTY, DEFAULT_PERMISSION_LEVEL);
        // Never below 3: level 2 is what command blocks and functions run at.
        return Math.max(3, Math.min(4, level));
    }

    /**
     * Registers {@code /vcmatch}.
     *
     * @param dispatcher the server's dispatcher
     * @param control the runtime, or empty while none is composed
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
            Supplier<java.util.Optional<MatchControl>> control) {
        register(dispatcher, control, permissionLevel());
    }

    /** Registers the legacy command using the server's configured operator level. */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
            Supplier<java.util.Optional<MatchControl>> control, int level) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        Objects.requireNonNull(control, "control");
        dispatcher.register(Commands.literal("vcmatch")
                .requires(source -> source.hasPermission(level))
                .then(Commands.literal("start")
                        .executes(context -> start(context, control, OptionalInt.empty(), OptionalInt.empty()))
                        .then(Commands.argument("shipsPerSide", IntegerArgumentType.integer(1, 2))
                                .executes(context -> start(context, control,
                                        OptionalInt.of(IntegerArgumentType.getInteger(context, "shipsPerSide")),
                                        OptionalInt.empty()))
                                .then(Commands.argument("timeLimitSeconds", IntegerArgumentType.integer(1))
                                        .executes(context -> start(context, control,
                                                OptionalInt.of(IntegerArgumentType.getInteger(context,
                                                        "shipsPerSide")),
                                                OptionalInt.of(IntegerArgumentType.getInteger(context,
                                                        "timeLimitSeconds")))))))
                .then(Commands.literal("abort").executes(context -> run(context, control,
                        match -> match.abort(context.getSource().getTextName()))))
                .then(Commands.literal("status").executes(context -> run(context, control, MatchControl::status)))
                .then(Commands.literal("history").executes(context -> run(context, control,
                        match -> match.history(5)))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 100))
                                .executes(context -> run(context, control, match -> match.history(
                                        IntegerArgumentType.getInteger(context, "count")))))));
    }

    /**
     * Registers {@code /crew} and {@code /crew role <seat>} (Issue #316): every player's own command, at no operator
     * level. It names only the seat asked for; who asks is the command's own player, never a name the client typed, and
     * the runtime decides whether the seat is theirs, rate-limits the request and names why it refuses one.
     *
     * @param dispatcher the server's dispatcher
     * @param control the runtime, or empty while none is composed
     */
    public static void registerCrew(CommandDispatcher<CommandSourceStack> dispatcher,
            Supplier<java.util.Optional<MatchControl>> control) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        Objects.requireNonNull(control, "control");
        dispatcher.register(Commands.literal("crew")
                .requires(CommandSourceStack::isPlayer)
                .executes(context -> run(context, control,
                        match -> match.post(context.getSource().getPlayerOrException().getUUID())))
                .then(Commands.literal("role")
                        .then(Commands.argument("seat", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                        java.util.Arrays.stream(MatchRole.values()).map(MatchRole::id), builder))
                                .executes(context -> run(context, control, match -> match.requestRole(
                                        context.getSource().getPlayerOrException().getUUID(),
                                        StringArgumentType.getString(context, "seat")))))));
    }

    private static int start(CommandContext<CommandSourceStack> context,
            Supplier<java.util.Optional<MatchControl>> control, OptionalInt ships, OptionalInt seconds)
            throws CommandSyntaxException {
        List<UUID> participants = context.getSource().getServer().getPlayerList().getPlayers().stream()
                .map(ServerPlayer::getUUID).toList();
        return run(context, control, match -> match.start(participants, ships, seconds,
                context.getSource().getTextName()));
    }

    /** An action that may need the command's own player. */
    @FunctionalInterface
    private interface Action {
        List<String> apply(MatchControl match) throws CommandSyntaxException;
    }

    private static int run(CommandContext<CommandSourceStack> context,
            Supplier<java.util.Optional<MatchControl>> control, Action action) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        java.util.Optional<MatchControl> match = control.get();
        if (match.isEmpty()) {
            source.sendFailure(Component.literal("The match runtime is not running on this server"));
            return 0;
        }
        try {
            List<String> lines = action.apply(match.orElseThrow());
            for (String line : lines) {
                source.sendSuccess(() -> Component.literal(line), false);
            }
            return 1;
        } catch (MatchRefusedException refused) {
            source.sendFailure(Component.literal(refused.getMessage()));
            return 0;
        }
    }
}
