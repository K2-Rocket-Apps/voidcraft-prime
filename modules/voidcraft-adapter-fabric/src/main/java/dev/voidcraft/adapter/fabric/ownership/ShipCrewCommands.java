package dev.voidcraft.adapter.fabric.ownership;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.ownership.CrewCommandPort;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /shipcrew} for every player, and {@code /voidcraft ownership commission} for a level-4 operator.
 * Neither needs the developer-command flag.
 */
public final class ShipCrewCommands {

    private static final int COMMISSION_LEVEL = 4;
    private static final String[] ROLES = {"captain", "officer", "crew", "guest"};
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/ownership");

    private ShipCrewCommands() {
    }

    /**
     * @param dispatcher the server's dispatcher
     * @param port the ownership host, or null while the runtime is not up
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, Supplier<CrewCommandPort> port) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        Objects.requireNonNull(port, "port");
        dispatcher.register(Commands.literal("shipcrew")
                .then(Commands.literal("roster")
                        .executes(context -> run(context, port, crew -> crew.roster(id(context)))))
                .then(Commands.literal("invites")
                        .executes(context -> run(context, port, crew -> crew.invites(id(context)))))
                .then(Commands.literal("leave")
                        .executes(context -> run(context, port, crew -> crew.leave(id(context)))))
                .then(Commands.literal("transfer-accept")
                        .executes(context -> run(context, port, crew -> crew.transferAccept(id(context), ""))))
                .then(Commands.literal("transfer-decline")
                        .executes(context -> run(context, port, crew -> crew.transferDecline(id(context), ""))))
                .then(Commands.literal("use")
                        .then(Commands.argument("index", IntegerArgumentType.integer(1))
                                .executes(context -> run(context, port, crew -> crew.use(id(context),
                                        IntegerArgumentType.getInteger(context, "index"))))))
                .then(Commands.literal("accept")
                        .then(Commands.argument("invitation", LongArgumentType.longArg(1))
                                .executes(context -> run(context, port, crew -> crew.accept(id(context),
                                        LongArgumentType.getLong(context, "invitation"))))))
                .then(Commands.literal("decline")
                        .then(Commands.argument("invitation", LongArgumentType.longArg(1))
                                .executes(context -> run(context, port, crew -> crew.decline(id(context),
                                        LongArgumentType.getLong(context, "invitation"))))))
                .then(Commands.literal("invite")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(role().executes(context -> run(context, port, crew -> crew.invite(id(context),
                                        StringArgumentType.getString(context, "player"),
                                        StringArgumentType.getString(context, "role")))))))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(context -> run(context, port, crew -> crew.cancel(id(context),
                                        StringArgumentType.getString(context, "player"))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(context -> run(context, port, crew -> crew.remove(id(context),
                                        StringArgumentType.getString(context, "player"))))))
                .then(Commands.literal("role")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(role().executes(context -> run(context, port, crew -> crew.role(id(context),
                                        StringArgumentType.getString(context, "player"),
                                        StringArgumentType.getString(context, "role")))))))
                .then(Commands.literal("transfer")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(context -> run(context, port, crew -> crew.transfer(id(context),
                                        StringArgumentType.getString(context, "player")))))));
        dispatcher.register(Commands.literal("voidcraft")
                .requires(source -> source.hasPermission(COMMISSION_LEVEL))
                .then(Commands.literal("ownership")
                        .then(Commands.literal("commission")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(context -> run(context, port, crew -> crew.commission(id(context),
                                                StringArgumentType.getString(context, "player"))))))));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> role() {
        return Commands.argument("role", StringArgumentType.word())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(ROLES, builder));
    }

    private static UUID id(CommandContext<CommandSourceStack> context) {
        try {
            return context.getSource().getPlayerOrException().getUUID();
        } catch (CommandSyntaxException denied) {
            throw new IllegalStateException(denied);
        }
    }

    private static int run(CommandContext<CommandSourceStack> context, Supplier<CrewCommandPort> port,
            Function<CrewCommandPort, String> action) throws CommandSyntaxException {
        context.getSource().getPlayerOrException();
        CrewCommandPort crew = port.get();
        String message = crew == null ? "Voidcraft is not ready." : action.apply(crew);
        LOGGER.info("command {} : {}", context.getSource().getTextName(), message);
        context.getSource().sendSuccess(() -> Component.literal(message), false);
        return 1;
    }
}
