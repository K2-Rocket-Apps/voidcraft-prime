package dev.voidcraft.adapter.fabric.planet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.LongArgumentType;
import dev.voidcraft.adapter.fabric.match.ServerAdminCommands;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * {@code /vcadmin planet status} and {@code /vcadmin planet compat <ship>} (Issue #41, ADR-0170 D9): the operator's
 * read-only view of the planet runtime, under the same permission node and level as the rest of {@code /vcadmin}.
 * Nothing here admits, cancels or resolves a transfer; a quarantine is still resolved by hand (ADR-0163).
 */
public final class PlanetAdminCommands {

    /** What the running planet runtime answers. */
    public interface Admin {
        List<String> status();
        List<String> compat(ShipKey ship);
    }

    private PlanetAdminCommands() { }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, int permissionLevel,
            Supplier<Optional<Admin>> admin) {
        dispatcher.register(Commands.literal("vcadmin")
                .requires(source -> ServerAdminCommands.PERMISSION_CHECK.invoker()
                        .check(source, ServerAdminCommands.PERMISSION_NODE)
                        .orElseGet(() -> source.hasPermission(permissionLevel)))
                .then(Commands.literal("planet")
                        .then(Commands.literal("status").executes(context -> reply(context.getSource(), admin,
                                Admin::status)))
                        .then(Commands.literal("compat").then(Commands.argument("ship",
                                LongArgumentType.longArg(1, ShipKey.FIRST_RESERVED_VALUE - 1))
                                .executes(context -> reply(context.getSource(), admin, a -> a.compat(
                                        new ShipKey(LongArgumentType.getLong(context, "ship")))))))));
    }

    private static int reply(CommandSourceStack source, Supplier<Optional<Admin>> admin,
            Function<Admin, List<String>> action) {
        Optional<Admin> running = admin.get();
        if (running.isEmpty()) {
            source.sendFailure(Component.literal("The planet runtime is not running"));
            return 0;
        }
        for (String line : action.apply(running.orElseThrow())) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }
}
