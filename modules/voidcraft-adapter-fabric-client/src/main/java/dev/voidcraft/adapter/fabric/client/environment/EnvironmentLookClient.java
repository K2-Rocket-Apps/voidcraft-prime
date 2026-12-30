package dev.voidcraft.adapter.fabric.client.environment;

import dev.voidcraft.adapter.fabric.environment.EnvironmentNetworking;
import dev.voidcraft.contract.environment.EnvironmentLookWire;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #1055: what this client has been told about the environment: each nearby ship's look (her plating's heat by
 * face, her re-entry sheath, her scorch marks) and what reaches this player (dose rate, flare). A look the server stops
 * repeating lapses after {@link #EXPIRY_TICKS}; a ship's scorch list is kept until a new one replaces it. Nothing here
 * is gameplay: a dropped packet changes only what is drawn.
 */
public final class EnvironmentLookClient {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/environment");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    /** A look not repeated for this long is forgotten (the server repeats every ten ticks). */
    public static final long EXPIRY_TICKS = 60;

    /** One ship as last told. */
    public record Seen(EnvironmentLookWire.ShipLook look, int[] scorch, long tick) {
    }

    private static final Map<Long, Seen> SHIPS = new HashMap<>();
    private static EnvironmentLookWire.CrewLook crew = EnvironmentLookWire.CrewLook.NONE;
    private static long crewTick;
    private static long tick;
    private static long received;

    private EnvironmentLookClient() {
    }

    /** Registers both receivers, the tick and the disconnect reset; once, at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(EnvironmentNetworking.LOOK, (client, handler, buf, sender) -> {
            List<EnvironmentLookWire.ShipLook> looks;
            try {
                byte[] bytes = buf.readByteArray(EnvironmentLookWire.LOOK_BYTES);
                if (buf.isReadable()) {
                    throw new IllegalArgumentException("trailing bytes");
                }
                looks = EnvironmentLookWire.decodeLooks(bytes);
            } catch (RuntimeException malformed) {
                warn(malformed);
                return;
            }
            client.execute(() -> looks.forEach(EnvironmentLookClient::accept));
        });
        ClientPlayNetworking.registerGlobalReceiver(EnvironmentNetworking.CREW, (client, handler, buf, sender) -> {
            EnvironmentLookWire.CrewLook look;
            try {
                byte[] bytes = buf.readByteArray(EnvironmentLookWire.CREW_BYTES);
                if (buf.isReadable()) {
                    throw new IllegalArgumentException("trailing bytes");
                }
                look = EnvironmentLookWire.decodeCrew(bytes);
            } catch (RuntimeException malformed) {
                warn(malformed);
                return;
            }
            client.execute(() -> {
                crew = look;
                crewTick = tick;
            });
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            tick++;
            SHIPS.values().removeIf(seen -> tick - seen.tick() > EXPIRY_TICKS);
            if (tick - crewTick > EXPIRY_TICKS) {
                crew = EnvironmentLookWire.CrewLook.NONE;
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            SHIPS.clear();
            crew = EnvironmentLookWire.CrewLook.NONE;
        }));
    }

    private static void accept(EnvironmentLookWire.ShipLook look) {
        received++;
        Seen before = SHIPS.get(look.engineId());
        int[] scorch = look.withScorch() ? look.scorch() : before == null ? new int[0] : before.scorch();
        SHIPS.put(look.engineId(), new Seen(look, scorch, tick));
    }

    private static void warn(RuntimeException malformed) {
        long now = System.nanoTime();
        long last = LAST_WARNED.get();
        if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
            LOG.warn("dropped a malformed environment payload: {}", malformed.getMessage());
        }
    }

    /** @return every ship's current look; render thread only */
    public static List<Seen> ships() {
        return new ArrayList<>(SHIPS.values());
    }

    /** @return what reaches this player now */
    public static EnvironmentLookWire.CrewLook crew() {
        return crew;
    }

    /** @return this client's tick count */
    public static long tick() {
        return tick;
    }

    /** @return {@code environment looks: received= ships=}, for diagnostics */
    public static String describe() {
        return "environment looks #1055: received=" + received + " ships=" + SHIPS.size() + " crewRate="
                + crew.doseRateNanoGrayPerSecond() + " flare=" + crew.flareStage();
    }
}
