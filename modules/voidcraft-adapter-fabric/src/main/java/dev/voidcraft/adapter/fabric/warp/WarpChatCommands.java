package dev.voidcraft.adapter.fabric.warp;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ConsoleMenu;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /warp arm|confirm|engage|abort|resume|return|normal|transwarp|riptide} and {@code /warp factor <1-9>} (Issue
 * #43, ADR-0171 D4; ADR-0185), {@code /warp intercept <handle>} (ADR-0186) and {@code /warp slipstream <handle>
 * [behind|above|below]} or {@code /warp slipstream cancel} (ADR-0187): a warp order from whichever console
 * the player sits at. The Helm's console gives {@code warp.helm}, Engineering's {@code warp.engineering}, the Captain's
 * {@code warp.command}; the station pipeline then decides who may, and the warp runtime what the drive may do, and
 * every refusal comes back by name. The warp panel's keys send exactly this, so a typed order and a pressed key are
 * one path.
 */
public final class WarpChatCommands {

    private WarpChatCommands() {
    }

    /** Registers {@code /warp}. */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> warp = Commands.literal("warp");
        for (Warp.Intent intent : Warp.Intent.values()) {
            warp.then(Commands.literal(intent.word()).executes(
                    ctx -> order(ctx, new CommandPayload.WarpPayload(intent), intent.word())));
        }
        // ADR-0185: the warp factor, 1 to 9, which the panel's factor keys send.
        warp.then(Commands.literal("factor").then(Commands.argument("factor",
                IntegerArgumentType.integer(dev.voidcraft.model.warp.WarpFactors.MIN,
                        dev.voidcraft.model.warp.WarpFactors.MAX)).executes(ctx -> {
                            int factor = IntegerArgumentType.getInteger(ctx, "factor");
                            return order(ctx, new CommandPayload.WarpFactorPayload(factor), "factor " + factor);
                        })));
        // ADR-0186: INTERCEPT the field the warp scanner picture shows under this handle, which the panel's key sends.
        warp.then(Commands.literal("intercept").then(Commands.argument("handle",
                IntegerArgumentType.integer(1)).executes(ctx -> {
                    int handle = IntegerArgumentType.getInteger(ctx, "handle");
                    return order(ctx, new CommandPayload.InterceptPayload(handle), "intercept " + handle);
                })));
        // ADR-0187: SLIPSTREAM the field or wake shown under this handle, breaking in on a side (behind when none is
        // named), or call the chase off; the chase page's keys send exactly this.
        var handle = Commands.argument("handle", IntegerArgumentType.integer(1)).executes(ctx -> slipstream(ctx,
                CommandPayload.SlipstreamPayload.BEHIND));
        for (String side : SIDES) {
            handle.then(Commands.literal(side).executes(ctx -> slipstream(ctx, SIDES.indexOf(side))));
        }
        warp.then(Commands.literal("slipstream").then(Commands.literal("cancel").executes(ctx -> order(ctx,
                new CommandPayload.SlipstreamCancelPayload(), "slipstream cancel"))).then(handle));
        dispatcher.register(warp);
    }

    /** The sides a chaser breaks in on, in the payload's order. */
    static final java.util.List<String> SIDES = java.util.List.of("behind", "above", "below");

    private static int slipstream(CommandContext<CommandSourceStack> ctx, int side) {
        int handle = IntegerArgumentType.getInteger(ctx, "handle");
        return order(ctx, new CommandPayload.SlipstreamPayload(handle, side), "slipstream " + handle + " "
                + SIDES.get(side));
    }

    private static int order(CommandContext<CommandSourceStack> ctx, CommandPayload payload, String word) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        Optional<BridgeStationBlockEntity> console = player != null && player.containerMenu instanceof ConsoleMenu menu
                ? menu.console() : Optional.empty();
        if (console.isEmpty()) {
            source.sendFailure(Component.translatable("message.voidcraft.warp.not_seated"));
            return 0;
        }
        Optional<CommandAcknowledgement> ack = console.get().submitWarp(player, payload);
        if (ack.isEmpty()) {
            source.sendFailure(Component.translatable("message.voidcraft.warp.not_this_console"));
            return 0;
        }
        if (ack.get().status() == CommandStatus.REJECTED) {
            source.sendFailure(Component.translatable("message.voidcraft.console.command_refused",
                    ack.get().reason().map(BridgeStationBlockEntity::refusalText).orElse(Component.empty())));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.voidcraft.warp.sent", word), false);
        return 1;
    }
}
