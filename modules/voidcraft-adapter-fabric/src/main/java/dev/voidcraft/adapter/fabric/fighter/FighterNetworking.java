package dev.voidcraft.adapter.fabric.fighter;

import dev.voidcraft.contract.fighter.FighterCodec;
import dev.voidcraft.contract.fighter.FighterControls;
import dev.voidcraft.contract.fighter.FighterScene;
import java.util.Optional;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Carries the fighter's controls in and its scene out. A malformed message is dropped. */
public final class FighterNetworking {

    /** Serverbound: one client tick at the controls. */
    public static final ResourceLocation CONTROLS = new ResourceLocation("voidcraft", "fighter_controls");
    /** Clientbound: one server tick of the arena; no bytes at all once she is no longer flown. */
    public static final ResourceLocation SCENE = new ResourceLocation("voidcraft", "fighter_scene");

    private static volatile BiConsumer<ServerPlayer, FighterControls> receiver = (player, controls) -> { };

    private FighterNetworking() {
    }

    /** Registers the receiver, once. */
    public static void registerAll() {
        ServerPlayNetworking.registerGlobalReceiver(CONTROLS, (server, player, handler, buf, sender) -> {
            FighterControls controls;
            try {
                controls = FighterCodec.controls(buf.readByteArray(FighterCodec.MAX_CONTROLS_BYTES));
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> receiver.accept(player, controls));
        });
    }

    /** @param next who is told of every message, on the server thread */
    public static void receive(BiConsumer<ServerPlayer, FighterControls> next) {
        receiver = next;
    }

    /** Tells a pilot one tick, or that she is no longer flown. */
    public static void send(ServerPlayer player, Optional<FighterScene> scene) {
        if (!ServerPlayNetworking.canSend(player, SCENE)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        scene.ifPresent(s -> buf.writeByteArray(FighterCodec.encode(s)));
        ServerPlayNetworking.send(player, SCENE, buf);
    }
}
