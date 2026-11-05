package dev.voidcraft.adapter.fabric.transporter;

import com.mojang.brigadier.arguments.LongArgumentType;
import java.util.Objects;
import java.util.Optional;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * The server's side of the communicator (ADR-0152 Amendment 8, plan section 9): what the item asks for, and the
 * {@code /transporter consent} command a beam-up prompt's buttons run. The adapter only forwards: whether a pairing,
 * a recall or an answer is allowed is the recall service's, behind {@link Source}.
 */
public final class TransporterCommunicators {

    /** The server's side. */
    public interface Source {

        /**
         * The holder pairs the communicator with the ship whose core they clicked.
         *
         * @param player the holder
         * @param stack the communicator
         * @param level the core's level
         * @param core the core's position
         * @return what the holder is told
         */
        Reply pair(ServerPlayer player, ItemStack stack, ServerLevel level, BlockPos core);

        /**
         * The holder uses the communicator: a recall, or with sneak held a distress call.
         *
         * @param player the holder
         * @param stack the communicator
         * @param distress whether it is a distress call
         * @return what the holder is told
         */
        Reply use(ServerPlayer player, ItemStack stack, boolean distress);

        /**
         * The holder answers a beam-up prompt.
         *
         * @param player who answers
         * @param request the prompt
         * @param accept whether they agree
         * @return what they are told
         */
        Reply answer(ServerPlayer player, long request, boolean accept);
    }

    /**
     * What a holder is told: a translation key and its arguments, each argument itself a key when {@code nested}.
     *
     * @param key the message's key
     * @param argument its one argument's key, or null
     * @param warning whether it is a refusal
     */
    public record Reply(String key, String argument, boolean warning) {

        public Reply {
            Objects.requireNonNull(key, "key");
        }

        /** @return the message */
        public Component component() {
            Component text = argument == null ? Component.translatable(key)
                    : Component.translatable(key, Component.translatable(argument));
            return warning ? text.copy().withStyle(net.minecraft.ChatFormatting.GOLD) : text;
        }
    }

    /**
     * Tells a holder they are asked to be beamed up, with buttons that run the consent command.
     *
     * @param server the server
     * @param holder who is asked
     * @param request the prompt's id
     * @param home the asking ship's key
     */
    public static void prompt(net.minecraft.server.MinecraftServer server, java.util.UUID holder, long request,
            long home) {
        ServerPlayer player = server.getPlayerList().getPlayer(holder);
        if (player == null) {
            return;
        }
        net.minecraft.network.chat.MutableComponent message = Component.translatable(
                "voidcraft.transporter.communicator.prompt", "#" + home);
        message.append(button("voidcraft.transporter.communicator.accept", net.minecraft.ChatFormatting.GREEN,
                "/transporter consent " + request + " accept"));
        message.append(Component.literal(" "));
        message.append(button("voidcraft.transporter.communicator.deny", net.minecraft.ChatFormatting.RED,
                "/transporter consent " + request + " deny"));
        player.sendSystemMessage(message);
    }

    private static Component button(String key, net.minecraft.ChatFormatting colour, String command) {
        return Component.translatable(key).withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(colour)
                .withBold(true).withClickEvent(new net.minecraft.network.chat.ClickEvent(
                        net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, command)));
    }

    private static volatile Source source;

    private TransporterCommunicators() {
    }

    /** @param installed the server's side */
    public static void install(Source installed) {
        source = Objects.requireNonNull(installed, "installed");
    }

    /** Forgets the server's side at shutdown. */
    public static void clear() {
        source = null;
    }

    /** @return the server's side, empty before a server installs it */
    public static Optional<Source> source() {
        return Optional.ofNullable(source);
    }

    /** Registers {@code /transporter consent <request> accept|deny}, open to every player for their own prompts. */
    public static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
                Commands.literal("transporter").then(Commands.literal("consent")
                        .then(Commands.argument("request", LongArgumentType.longArg(1))
                                .then(Commands.literal("accept").executes(context -> answer(context.getSource()
                                        .getPlayerOrException(), LongArgumentType.getLong(context, "request"), true,
                                        context.getSource())))
                                .then(Commands.literal("deny").executes(context -> answer(context.getSource()
                                        .getPlayerOrException(), LongArgumentType.getLong(context, "request"), false,
                                        context.getSource())))))));
    }

    private static int answer(ServerPlayer player, long request, boolean accept,
            net.minecraft.commands.CommandSourceStack reply) {
        Optional<Source> server = source();
        if (server.isEmpty()) {
            reply.sendFailure(Component.translatable("voidcraft.transporter.communicator.unavailable"));
            return 0;
        }
        player.displayClientMessage(server.get().answer(player, request, accept).component(), true);
        return 1;
    }
}
