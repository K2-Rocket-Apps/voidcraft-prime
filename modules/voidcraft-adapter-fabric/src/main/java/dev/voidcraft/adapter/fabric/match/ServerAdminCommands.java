package dev.voidcraft.adapter.fabric.match;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.application.match.ServerAdminControl;
import dev.voidcraft.application.match.ServerAdminControl.Destination;
import dev.voidcraft.application.match.ServerAdminControl.Inspection;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;

/** The operator command tree is permission-gated independently from gameplay and developer commands. */
public final class ServerAdminCommands {

    public static final String PERMISSION_NODE = "voidcraft.admin.operator";

    /** Optional permission providers return DEFAULT to use the configured vanilla operator level. */
    @FunctionalInterface
    public interface PermissionCheck {
        TriState check(CommandSourceStack source, String node);
    }

    /** The first explicit permission decision wins. With no provider, the default is vanilla operator level 3. */
    public static final Event<PermissionCheck> PERMISSION_CHECK = EventFactory.createArrayBacked(
            PermissionCheck.class, listeners -> (source, node) -> {
                for (PermissionCheck listener : listeners) {
                    TriState decision = listener.check(source, node);
                    if (decision != TriState.DEFAULT) {
                        return decision;
                    }
                }
                return TriState.DEFAULT;
            });

    private ServerAdminCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, int permissionLevel,
            Supplier<Optional<ServerAdminControl>> control) {
        if (permissionLevel < 3 || permissionLevel > 4) {
            throw new IllegalArgumentException("admin permission level must be 3 or 4");
        }
        var start = Commands.literal("start")
                .executes(context -> start(context, control, OptionalInt.empty(), OptionalInt.empty()))
                .then(Commands.argument("shipsPerSide", IntegerArgumentType.integer(1, 2))
                        .executes(context -> start(context, control, shipsPerSide(context), OptionalInt.empty()))
                        .then(Commands.argument("timeLimitSeconds", IntegerArgumentType.integer(10, 3_600))
                                .executes(context -> start(context, control, shipsPerSide(context), OptionalInt.of(
                                        IntegerArgumentType.getInteger(context, "timeLimitSeconds"))))));
        var move = Commands.argument("player", EntityArgument.player());
        for (Destination destination : Destination.values()) {
            move.then(Commands.literal(destination.name().toLowerCase(Locale.ROOT))
                    .executes(context -> run(context, control, admin -> admin.move(
                            EntityArgument.getPlayer(context, "player").getUUID(), destination, operator(context)))));
        }
        dispatcher.register(Commands.literal("vcadmin")
                .requires(source -> PERMISSION_CHECK.invoker().check(source, PERMISSION_NODE)
                        .orElseGet(() -> source.hasPermission(permissionLevel)))
                .then(Commands.literal("match")
                        .then(Commands.literal("status").executes(context -> run(context, control,
                                ServerAdminControl::status)))
                        .then(start)
                        .then(Commands.literal("abort").executes(context -> run(context, control,
                                admin -> admin.abort(operator(context)))))
                        .then(Commands.literal("extend")
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 3_600))
                                        .executes(context -> run(context, control, admin -> admin.extend(
                                                IntegerArgumentType.getInteger(context, "seconds"),
                                                operator(context)))))))
                .then(Commands.literal("queue")
                        .then(Commands.literal("list").executes(context -> run(context, control,
                                ServerAdminControl::queue)))
                        .then(Commands.literal("clear").executes(context -> run(context, control,
                                admin -> admin.clearQueue(operator(context))))))
                .then(Commands.literal("player")
                        .then(Commands.literal("kick-from-match")
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(context -> run(context, control, admin -> admin.kick(
                                                EntityArgument.getPlayer(context, "player").getUUID(),
                                                operator(context))))))
                        .then(Commands.literal("move").then(move)))
                .then(Commands.literal("arena").then(Commands.literal("check")
                        .executes(context -> run(context, control, ServerAdminControl::arenaCheck))))
                .then(Commands.literal("inspect").then(Commands.literal("ship").then(ship(control)))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Long> ship(
            Supplier<Optional<ServerAdminControl>> control) {
        var ship = Commands.argument("id", LongArgumentType.longArg(1, ShipKey.FIRST_RESERVED_VALUE - 1))
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                        control.get().map(ServerAdminControl::shipIds).orElse(List.of()), builder));
        for (Inspection inspection : Inspection.values()) {
            ship.then(Commands.literal(inspection.name().toLowerCase(Locale.ROOT))
                    .executes(context -> run(context, control, admin -> admin.inspect(
                            new ShipKey(LongArgumentType.getLong(context, "id")), inspection))));
        }
        return ship;
    }

    private static OptionalInt shipsPerSide(CommandContext<CommandSourceStack> context) {
        return OptionalInt.of(IntegerArgumentType.getInteger(context, "shipsPerSide"));
    }

    private static String operator(CommandContext<CommandSourceStack> context) {
        return context.getSource().getTextName();
    }

    private static int start(CommandContext<CommandSourceStack> context,
            Supplier<Optional<ServerAdminControl>> control, OptionalInt shipsPerSide, OptionalInt seconds)
            throws CommandSyntaxException {
        return run(context, control, admin -> admin.start(shipsPerSide, seconds, operator(context)));
    }

    @FunctionalInterface
    private interface Action {
        List<String> apply(ServerAdminControl admin) throws CommandSyntaxException;
    }

    private static int run(CommandContext<CommandSourceStack> context, Supplier<Optional<ServerAdminControl>> control,
            Action action) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        Optional<ServerAdminControl> active = control.get();
        if (active.isEmpty()) {
            source.sendFailure(Component.literal("The match administration runtime is unavailable"));
            return 0;
        }
        try {
            for (String line : action.apply(active.orElseThrow())) {
                source.sendSuccess(() -> Component.literal(line), false);
            }
            return 1;
        } catch (MatchRefusedException refused) {
            source.sendFailure(Component.literal(refused.getMessage()));
            return 0;
        }
    }
}
