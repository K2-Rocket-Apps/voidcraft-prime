package dev.voidcraft.adapter.vs.client;

import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.RunningOnDifferentThreadException;
import net.minecraft.util.thread.BlockableEventLoop;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VsClientDeliveryTest {
    private final Thread client = Thread.currentThread();
    private final BlockableEventLoop<Runnable> loop = new BlockableEventLoop<>("test-client") {
        @Override protected Runnable wrapRunnable(Runnable task) { return task; }
        @Override protected boolean shouldRun(Runnable task) { return true; }
        @Override protected Thread getRunningThread() { return client; }
    };

    @Test
    void clientConfigRegistersTheGuard() throws Exception {
        Path config = Path.of("modules/voidcraft-adapter-vs-client/src/main/resources/voidcraft.vs.client.mixins.json");
        var names = JsonParser.parseString(Files.readString(config)).getAsJsonObject().getAsJsonArray("client");
        assertTrue(names.contains(new com.google.gson.JsonPrimitive("VsPacketClientThreadMixin")));
    }

    @Test
    void onlyShipPacketsMoveToClientInOrderAndDisconnectedPacketsAreIgnored() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        List<Integer> deliveries = new ArrayList<>();
        var connected = new AtomicBoolean(true);
        var listener = (ClientGamePacketListener) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ClientGamePacketListener.class}, (proxy, method, args) -> {
                    if (method.getName().equals("isAcceptingMessages")) return connected.get();
                    if (method.getName().equals("handleCustomPayload")) {
                        assertSame(client, Thread.currentThread());
                        var packet = (ClientboundCustomPayloadPacket) args[0];
                        VsClientDelivery.route(packet, (ClientGamePacketListener) proxy, loop);
                        var buffer = packet.getData();
                        try { deliveries.add(buffer.readInt()); } finally { buffer.release(); }
                        return null;
                    }
                    throw new AssertionError(method);
                });
        var network = new FutureTask<Void>(() -> {
            for (int i = 1; i <= 3; i++) {
                var packet = packet("valkyrienskies", "vs_packet", i);
                assertThrows(RunningOnDifferentThreadException.class,
                        () -> VsClientDelivery.route(packet, listener, loop));
            }
            VsClientDelivery.route(packet("voidcraft", "vs_packet", 4), listener, loop);
            VsClientDelivery.route(packet("valkyrienskies", "other", 5), listener, loop);
            return null;
        });
        new Thread(network, "test-network").start();
        network.get();
        assertTrue(deliveries.isEmpty());
        assertTrue(loop.pollTask());
        assertTrue(loop.pollTask());
        connected.set(false);
        assertTrue(loop.pollTask());
        assertFalse(loop.pollTask());
        assertEquals(List.of(1, 2), deliveries);
    }

    private static ClientboundCustomPayloadPacket packet(String namespace, String path, int value) {
        return new ClientboundCustomPayloadPacket(new ResourceLocation(namespace, path),
                new FriendlyByteBuf(Unpooled.wrappedBuffer(new byte[]{0, 0, 0, (byte) value})));
    }
}
