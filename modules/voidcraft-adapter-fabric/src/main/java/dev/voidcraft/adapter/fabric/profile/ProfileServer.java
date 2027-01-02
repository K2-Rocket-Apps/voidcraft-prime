package dev.voidcraft.adapter.fabric.profile;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.voidcraft.adapter.fabric.match.ServerAdminCommands;
import dev.voidcraft.application.profile.ProfileQuery;
import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.ProfileOpen;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.ProfileView;
import dev.voidcraft.contract.profile.ProfileWire;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Read-only, opt-in telemetry. The client supplies only a view and an opaque focus: a ship alias or a system. */
public final class ProfileServer {
    private static final ResourceLocation DATA = new ResourceLocation("voidcraft", "tps_v2");
    private static final ResourceLocation OPEN = new ResourceLocation("voidcraft", "tps_open_v2");
    private final boolean aggregate = Boolean.parseBoolean(System.getProperty("voidcraft.tps.public", "true"));
    private final int level;
    private final java.util.Map<Object, ProfileRequest> pending = new java.util.concurrent.ConcurrentHashMap<>();

    public ProfileServer(int level) {
        this.level = level;
    }

    @FunctionalInterface
    public interface Subscribe {
        /** Return true only for an explicit refusal. Drop throttled requests silently. */
        boolean denied(UUID id, ProfileRequest request, boolean operator, boolean aggregate);
    }

    public boolean aggregate() {
        return aggregate;
    }

    public static boolean authorized(TriState operator, TriState debug, boolean vanilla) {
        return operator != TriState.FALSE && debug != TriState.FALSE
                && (operator == TriState.TRUE || debug == TriState.TRUE || vanilla);
    }

    public boolean allowed(MinecraftServer server, UUID id) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player == null) {
            return false;
        }
        return permitted(player.createCommandSourceStack());
    }

    public void register(ProfileQuery query, Subscribe subscribe, Consumer<UUID> remove) {
        ServerPlayNetworking.registerGlobalReceiver(DATA, (server, player, handler, buf, response) -> {
            if (buf.readableBytes() > ProfileWire.REQUEST_MAX) {
                return;
            }
            byte[] data = new byte[buf.readableBytes()];
            buf.readBytes(data);
            ProfileWire.request(data).ifPresent(latest -> {
                // At most one queued task per connection. A later OFF also supersedes an in-flight request.
                if (pending.put(handler, latest) != null) {
                    return;
                }
                server.execute(() -> {
                    ProfileRequest request = pending.remove(handler);
                    if (request != null) {
                        UUID id = player.getUUID();
                        if (server.getPlayerList().getPlayer(id) != player) {
                            return;
                        }
                        if (request.view() == ProfileView.OFF) {
                            subscribe.denied(id, request, false, false);
                        } else if (ServerPlayNetworking.canSend(player, DATA)
                                && subscribe.denied(id, request, allowed(server, id), aggregate)) {
                            send(server, id, ProfileFrame.DENIED.forRequest(request.requestId()));
                        }
                    }
                });
            });
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            // A request queued just before the player left holds the connection, and with it the player and their
            // level, until its task runs; a server that stops first never runs it.
            pending.remove(handler);
            remove.accept(handler.player.getUUID());
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED
                .register(server -> pending.clear());
        net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD
                .register((player, from, to) -> remove.accept(player.getUUID()));
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> {
            dispatcher.register(Commands.literal("vcadmin")
                    .requires(source -> ServerAdminCommands.PERMISSION_CHECK.invoker()
                            .check(source, ServerAdminCommands.PERMISSION_NODE)
                            .orElseGet(() -> source.hasPermission(level)))
                    .then(commands(Commands.literal("tps"), query)));
            dispatcher.register(commands(Commands.literal("vcprofile"), query));
        });
    }

    private boolean permitted(CommandSourceStack source) {
        var policy = ServerAdminCommands.PERMISSION_CHECK.invoker();
        return authorized(policy.check(source, ServerAdminCommands.PERMISSION_NODE),
                policy.check(source, "voidcraft.debug.tps"), source.hasPermission(level));
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> commands(
            com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root, ProfileQuery query) {
        return root.requires(this::permitted)
                .executes(c -> status(c.getSource(), query))
                .then(Commands.literal("status").executes(c -> status(c.getSource(), query)))
                .then(Commands.literal("systems").executes(c ->
                        open(c.getSource(), ProfileOpen.of(ProfileOpen.Tab.SYSTEMS))))
                .then(Commands.literal("phases").executes(c ->
                        open(c.getSource(), ProfileOpen.of(ProfileOpen.Tab.PHASES))))
                .then(Commands.literal("ships").executes(c ->
                        open(c.getSource(), ProfileOpen.of(ProfileOpen.Tab.SHIPS))))
                .then(Commands.literal("ship").then(Commands.argument("id",
                        IntegerArgumentType.integer(1)).executes(c -> open(c.getSource(),
                                new ProfileOpen(ProfileOpen.Tab.SHIPS, FocusKind.SHIP,
                                        IntegerArgumentType.getInteger(c, "id"))))));
    }

    private int status(CommandSourceStack source, ProfileQuery query) {
        var t = query.summary();
        String message = t.samples() < 2 ? "Warming up" : String.format(Locale.ROOT,
                "TPS 1/5/60s %.2f / %.2f / %.2f   MSPT %.2f   p95 %.2f   samples %d",
                t.one(), t.five(), t.minute(), t.latest() / 1000., t.p95() / 1000., t.samples());
        source.sendSuccess(() -> Component.literal(message + "   public=" + aggregate), false);
        return 1;
    }

    private int open(CommandSourceStack source, ProfileOpen request) {
        if (!(source.getEntity() instanceof ServerPlayer player) || !ServerPlayNetworking.canSend(player, OPEN)
                || !allowed(source.getServer(), player.getUUID())) {
            source.sendFailure(Component.literal("Requires an authorized player with the Voidcraft profiler."));
            return 0;
        }
        var packet = PacketByteBufs.create();
        packet.writeBytes(ProfileWire.encode(request));
        ServerPlayNetworking.send(player, OPEN, packet);
        return 1;
    }

    public void send(MinecraftServer server, UUID id, ProfileFrame frame) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null && ServerPlayNetworking.canSend(player, DATA)) {
            var packet = PacketByteBufs.create();
            packet.writeBytes(ProfileWire.encode(frame));
            ServerPlayNetworking.send(player, DATA, packet);
        }
    }
}
