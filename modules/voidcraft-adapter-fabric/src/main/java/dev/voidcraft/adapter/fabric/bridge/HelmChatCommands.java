package dev.voidcraft.adapter.fabric.bridge;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * {@code /helm goto <x> <y> <z>} and {@code /helm autopilot off|hold|approach|follow}: the Helm's
 * autopilot orders, typed (Issue #283, ADR-0077).
 *
 * <p><b>Not a developer command, and not a way round the Helm.</b> It is open to every player and
 * works only for a player who is seated at a Helm console — has its screen open — and holds that
 * console's control lease. It submits exactly the {@code nav.set_autopilot} envelope the console's
 * own keys submit, under the seat's own session and station, so the station pipeline's lease, role
 * and proximity checks decide it as they decide a key; the lease check here only tells a player who
 * does not hold it so, rather than letting the pipeline refuse them a tick later out of sight.
 *
 * <p>The Helm screen opens a chat line over itself on the chat or command key and comes back after
 * the line is sent, without closing the menu, so a seated pilot keeps the seat and the lease while
 * typing ({@code HelmCommandScreen} on the client).
 *
 * <p>Coordinates are world coordinates, as the rest of Minecraft's commands take them — {@code ~}
 * is relative to the player — and they are converted onto the ship's own axes on the server, each
 * tick, by {@code WaypointGeometry}.
 */
public final class HelmChatCommands {

    /** The command's name. */
    public static final String NAME = "helm";
    /** What the Helm screen's chat line starts with, ready for a subcommand. */
    public static final String CHAT_PREFIX = "/" + NAME + " ";

    private HelmChatCommands() {
    }

    /**
     * Registers {@code /helm}.
     *
     * @param dispatcher the server's command dispatcher
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(root());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> root() {
        return Commands.literal(NAME)
                .then(Commands.literal("goto").then(Commands.argument("position", Vec3Argument.vec3(false))
                        .executes(HelmChatCommands::goTo)))
                .then(Commands.literal("autopilot")
                        .then(Commands.literal("off").executes(ctx -> order(ctx, AutopilotOrder.OFF)))
                        .then(Commands.literal("hold").executes(ctx -> order(ctx, AutopilotOrder.HOLD)))
                        .then(Commands.literal("cruise").executes(ctx -> order(ctx, AutopilotOrder.CRUISE)))
                        .then(standoffOrder("approach", true))
                        .then(standoffOrder("follow", false)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> standoffOrder(String name, boolean approach) {
        return Commands.literal(name)
                .executes(ctx -> order(ctx, standoff(approach, AutopilotOrder.DEFAULT_STANDOFF_METRES)))
                .then(Commands.argument("standoff", DoubleArgumentType.doubleArg(
                                AutopilotOrder.MIN_STANDOFF_METRES, AutopilotOrder.MAX_STANDOFF_METRES))
                        .executes(ctx -> order(ctx,
                                standoff(approach, DoubleArgumentType.getDouble(ctx, "standoff")))));
    }

    private static AutopilotOrder standoff(boolean approach, double metres) {
        return approach ? AutopilotOrder.approach(metres) : AutopilotOrder.follow(metres);
    }

    private static int goTo(CommandContext<CommandSourceStack> ctx) {
        Vec3 position = Vec3Argument.getVec3(ctx, "position");
        AutopilotOrder order;
        try {
            order = AutopilotOrder.goTo(new WorldPoint(position.x, position.y, position.z));
        } catch (IllegalArgumentException outsideTheWorld) {
            ctx.getSource().sendFailure(Component.translatable("message.voidcraft.helm.command.out_of_world"));
            return 0;
        }
        return order(ctx, order);
    }

    private static int order(CommandContext<CommandSourceStack> ctx, AutopilotOrder order) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        Optional<BridgeStationBlockEntity> console = player != null
                && player.containerMenu instanceof HelmConsoleMenu menu
                ? menu.console()
                : Optional.empty();
        if (console.isEmpty()) {
            source.sendFailure(Component.translatable("message.voidcraft.helm.command.not_seated"));
            return 0;
        }
        if (!console.get().holdsHelmLease(player)) {
            source.sendFailure(Component.translatable("message.voidcraft.helm.command.no_lease"));
            return 0;
        }
        Optional<CommandAcknowledgement> ack = console.get().submitAsHelm(
                player, StationCommandKinds.NAV_SET_AUTOPILOT, new CommandPayload.AutopilotPayload(order));
        if (ack.isEmpty()) {
            source.sendFailure(Component.translatable("message.voidcraft.helm.command.not_seated"));
            return 0;
        }
        if (ack.get().status() == CommandStatus.REJECTED) {
            source.sendFailure(Component.translatable("message.voidcraft.console.command_refused",
                    ack.get().reason().map(BridgeStationBlockEntity::refusalText).orElse(Component.empty())));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.voidcraft.helm.command.sent", describe(order)),
                false);
        return 1;
    }

    private static Component describe(AutopilotOrder order) {
        String mode = order.mode().name().toLowerCase(Locale.ROOT);
        return order.waypoint()
                .map(point -> Component.translatable("message.voidcraft.helm.command.order_goto",
                        Math.round(point.x()), Math.round(point.y()), Math.round(point.z())))
                .orElseGet(() -> Component.translatable("voidcraft.helm.autopilot.mode." + mode));
    }
}
