package dev.voidcraft.adapter.fabric.protection;

import com.mojang.brigadier.CommandDispatcher;
import java.util.Objects;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/** Operator command adapter; bootstrap supplies only the server-owned reload action. */
public final class ProtectionCommands {

    private ProtectionCommands() {
    }

    public interface ReloadAction {
        Result reload(MinecraftServer server);
    }

    public record Result(boolean successful, String message) {
        public Result {
            Objects.requireNonNull(message, "message");
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                ReloadAction action) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        Objects.requireNonNull(action, "action");
        dispatcher.register(Commands.literal("voidcraft")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("protection")
                        .then(Commands.literal("reload").executes(context -> {
                            Result result = action.reload(context.getSource().getServer());
                            if (result.successful()) {
                                context.getSource().sendSuccess(
                                        () -> Component.literal(result.message()), false);
                                return 1;
                            }
                            context.getSource().sendFailure(Component.literal(result.message()));
                            return 0;
                        }))));
    }
}
