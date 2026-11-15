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
         * The holder asks something of their communicator from its overlay (plan section 9.4).
         *
         * @param player the holder
         * @param stack the communicator
         * @param action what they ask
         * @param standing for {@link Action#CONSENT}: standing consent to a beam-up
         * @param emergency for {@link Action#CONSENT}: emergency consent
         * @return what the holder is told
         */
        Reply act(ServerPlayer player, ItemStack stack, Action action, boolean standing, boolean emergency);

        /**
         * The holder recharges the communicator with a sneak right-click on a Transporter console (plan section 5.10):
         * only one bound to an installation that is powered now.
         *
         * @param player the holder
         * @param stack the communicator
         * @param level the console's level
         * @param console the console's position
         * @return what the holder is told
         */
        Reply recharge(ServerPlayer player, ItemStack stack, ServerLevel level, BlockPos console);

        /**
         * What the communicator's overlay shows (plan section 9.4).
         *
         * @param player the holder
         * @param stack the communicator
         * @return its status, empty when it is not paired to them
         */
        Optional<Status> status(ServerPlayer player, ItemStack stack);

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

    /** What a holder asks of their communicator from its overlay. */
    public enum Action {
        /** Beam me home. */
        RECALL,
        /** Call distress: for a minute an emergency extraction may take them. */
        DISTRESS,
        /** Cancel my recall while it locks and charges. */
        CANCEL,
        /** Unpair this communicator. */
        UNPAIR,
        /** Set the standing and emergency consent. */
        CONSENT
    }

    /**
     * What the communicator's overlay shows (plan section 9.4): "IN RANGE · PAD 2 FREE · PATH CLEAR", or the named
     * fault.
     *
     * @param home the paired ship's key
     * @param rangeMetres how far the holder is from her, -1 when she is not in their dimension
     * @param padsFree how many of her pads are free now
     * @param verdict why a recall would be refused now, empty when it would not
     * @param standingConsent their standing consent
     * @param emergencyConsent their emergency consent
     * @param charges recalls left in the cell
     * @param recalling whether a recall of theirs is under way
     */
    public record Status(long home, int rangeMetres, int padsFree, Optional<dev.voidcraft.model.transporter
            .TransportFaultCode> verdict, boolean standingConsent, boolean emergencyConsent, int charges,
            boolean recalling) {

        public Status {
            Objects.requireNonNull(verdict, "verdict");
        }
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

    /**
     * Registers {@code /transporter consent <request> accept|deny}, open to every player for their own prompts, and
     * {@code /transporter communicator recall|distress|cancel|unpair|status|consent <standing> <emergency>}, what the
     * communicator's overlay sends for the communicator in the player's hand (plan section 9.4).
     */
    public static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
                Commands.literal("transporter").then(Commands.literal("consent")
                        .then(Commands.argument("request", LongArgumentType.longArg(1))
                                .then(Commands.literal("accept").executes(context -> answer(context.getSource()
                                        .getPlayerOrException(), LongArgumentType.getLong(context, "request"), true,
                                        context.getSource())))
                                .then(Commands.literal("deny").executes(context -> answer(context.getSource()
                                        .getPlayerOrException(), LongArgumentType.getLong(context, "request"), false,
                                        context.getSource())))))
                        .then(Commands.literal("communicator")
                                .then(action("recall", Action.RECALL))
                                .then(action("distress", Action.DISTRESS))
                                .then(action("cancel", Action.CANCEL))
                                .then(action("unpair", Action.UNPAIR))
                                .then(Commands.literal("status").executes(context -> status(context.getSource()
                                        .getPlayerOrException())))
                                .then(Commands.literal("consent").then(Commands.argument("standing",
                                                com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                        .then(Commands.argument("emergency",
                                                com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                                .executes(context -> act(context.getSource().getPlayerOrException(),
                                                        Action.CONSENT,
                                                        com.mojang.brigadier.arguments.BoolArgumentType.getBool(
                                                                context, "standing"),
                                                        com.mojang.brigadier.arguments.BoolArgumentType.getBool(
                                                                context, "emergency")))))))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack>
            action(String name, Action action) {
        return Commands.literal(name).executes(context -> act(context.getSource().getPlayerOrException(), action,
                false, false));
    }

    /** The communicator in the player's main hand, else their off hand. */
    private static Optional<ItemStack> held(ServerPlayer player) {
        for (net.minecraft.world.InteractionHand hand : net.minecraft.world.InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.getItem() instanceof CommunicatorItem) {
                return Optional.of(stack);
            }
        }
        return Optional.empty();
    }

    private static int act(ServerPlayer player, Action action, boolean standing, boolean emergency) {
        Optional<ItemStack> stack = held(player);
        Optional<Source> server = source();
        if (stack.isEmpty() || server.isEmpty()) {
            player.displayClientMessage(Component.translatable(stack.isEmpty()
                    ? "voidcraft.transporter.communicator.not_held"
                    : "voidcraft.transporter.communicator.unavailable"), true);
            return 0;
        }
        player.displayClientMessage(server.get().act(player, stack.get(), action, standing, emergency).component(),
                true);
        TransporterNetworking.sendCommunicatorStatus(player, server.get().status(player, stack.get()));
        return 1;
    }

    private static int status(ServerPlayer player) {
        Optional<ItemStack> stack = held(player);
        Optional<Source> server = source();
        TransporterNetworking.sendCommunicatorStatus(player, stack.isEmpty() || server.isEmpty() ? Optional.empty()
                : server.get().status(player, stack.get()));
        return 1;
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
