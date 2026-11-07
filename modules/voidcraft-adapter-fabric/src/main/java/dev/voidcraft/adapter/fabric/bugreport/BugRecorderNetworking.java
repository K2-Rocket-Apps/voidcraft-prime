package dev.voidcraft.adapter.fabric.bugreport;

import dev.voidcraft.contract.bugreport.BugRecorderCodec;
import dev.voidcraft.contract.bugreport.BugTraceEvent;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Bug Recorder's two channels (ADR-0159 D3).
 *
 * <p><b>{@code voidcraft:bug_recorder_control}</b>, serverbound: one {@link BugRecorderCodec.Control}, decoded on
 * the network thread by the strict codec, rate-limited per player, and handed to the composition root's handler on
 * the server thread. An {@code ACTION} tag is sent immediately before the vanilla packet it tags; both are handled
 * on the server thread in the order they arrived.
 *
 * <p><b>{@code voidcraft:bug_recorder_trace}</b>, clientbound: one batch of the server's observations for that
 * player, within the codec's event and byte bounds, sent only to that player.
 */
public final class BugRecorderNetworking {

    /** Serverbound: one control. */
    public static final ResourceLocation CONTROL = new ResourceLocation("voidcraft", "bug_recorder_control");
    /** Clientbound: one trace batch. */
    public static final ResourceLocation TRACE = new ResourceLocation("voidcraft", "bug_recorder_trace");
    /** Controls one player may send in a second; a console mashed at 20 presses a second stays within it. */
    public static final int CONTROLS_PER_SECOND = 60;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/bug-recorder");
    private static final Map<UUID, long[]> WINDOWS = new ConcurrentHashMap<>();
    private static volatile Handler handler = (player, control) -> {
    };

    private BugRecorderNetworking() {
    }

    /** What the composition root does with a control, on the server thread. */
    @FunctionalInterface
    public interface Handler {

        /**
         * One decoded control.
         *
         * @param player who sent it
         * @param control what they asked
         */
        void control(ServerPlayer player, BugRecorderCodec.Control control);
    }

    /** Registers the receiver; once. */
    public static void registerAll() {
        ServerPlayNetworking.registerGlobalReceiver(CONTROL, (server, player, network, buf, sender) -> {
            if (!admit(player.getUUID(), System.nanoTime())) {
                return;
            }
            BugRecorderCodec.Control control;
            try {
                byte[] bytes = buf.readByteArray(BugRecorderCodec.MAX_CONTROL_BYTES);
                if (buf.isReadable()) {
                    throw new IllegalArgumentException("trailing bytes");
                }
                control = BugRecorderCodec.decodeControl(bytes);
            } catch (RuntimeException malformed) {
                LOG.debug("dropped a malformed bug recorder control from {}: {}", player.getGameProfile().getName(),
                        malformed.getMessage());
                return;
            }
            server.execute(() -> handler.control(player, control));
        });
    }

    /** Installs the composition root's handler. */
    public static void use(Handler control) {
        handler = Objects.requireNonNull(control, "control");
    }

    /** Forgets a player's rate window. */
    public static void forget(UUID player) {
        WINDOWS.remove(player);
    }

    /**
     * Sends one batch to its player.
     *
     * @return false when the player's client does not take the channel
     */
    public static boolean send(ServerPlayer player, List<BugTraceEvent> batch) {
        if (batch.isEmpty() || !ServerPlayNetworking.canSend(player, TRACE)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(BugRecorderCodec.encodeBatch(batch));
        ServerPlayNetworking.send(player, TRACE, buf);
        return true;
    }

    /** The client's half: wraps one control as the bytes {@link #CONTROL} carries. */
    public static FriendlyByteBuf controlBuffer(BugRecorderCodec.Control control) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeByteArray(BugRecorderCodec.encodeControl(control));
        return buf;
    }

    private static boolean admit(UUID player, long now) {
        long[] window = WINDOWS.computeIfAbsent(player, id -> new long[] {now, 0});
        synchronized (window) {
            if (now - window[0] > 1_000_000_000L) {
                window[0] = now;
                window[1] = 0;
            }
            window[1]++;
            return window[1] <= CONTROLS_PER_SECOND;
        }
    }
}
