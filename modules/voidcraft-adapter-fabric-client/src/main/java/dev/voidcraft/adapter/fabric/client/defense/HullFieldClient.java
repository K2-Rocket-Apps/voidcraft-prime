package dev.voidcraft.adapter.fabric.client.defense;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.warp.WarpOutsideRenderer;
import dev.voidcraft.adapter.fabric.defense.HullFieldNetworking;
import dev.voidcraft.client.hullfield.CloakVisibility;
import dev.voidcraft.client.hullfield.HullFieldClientStore;
import dev.voidcraft.contract.hullfield.HullFieldWire;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client half of ADR-0148's replication: four receivers feeding {@link HullFieldClientStore}, the rule
 * {@link ClientShipEngine#hideShips} asks of every ship each frame, and the hooks that keep a hidden ship's selection
 * outline off the screen. It decides nothing the server did not say: whether a ship is stealthed comes from the
 * server's stealth list and states, and whether this player is aboard her from the server's occupancy answer.
 *
 * <p>{@code -Dvoidcraft.defense.renderDiagnostics=true} logs which hide path is active and every change of a ship's
 * draw mode for this player.
 */
public final class HullFieldClient {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.defense.renderDiagnostics");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    private static final HullFieldClientStore STORE = new HullFieldClientStore();
    private static final Set<Long> HIDDEN = new HashSet<>();
    private static long clientTick;

    private HullFieldClient() {
    }

    /** Registers the receivers, the hide rule and the outline hook; once, at client start. */
    public static void registerAll() {
        receive(HullFieldNetworking.STATE, HullFieldWire.STATE_BYTES, HullFieldWire::decodeState,
                state -> STORE.onState(state, clientTick));
        receive(HullFieldNetworking.EVENT, HullFieldWire.EVENT_BYTES, HullFieldWire::decodeEvent,
                event -> STORE.onEvent(event, clientTick));
        receive(HullFieldNetworking.STEALTH, HullFieldWire.STEALTH_BYTES, HullFieldWire::decodeStealth,
                list -> STORE.onStealth(list, clientTick));
        receive(HullFieldNetworking.OCCUPANCY, HullFieldWire.OCCUPANCY_BYTES, HullFieldWire::decodeOccupancy,
                STORE::onOccupancy);
        // Cloaked: never drawn. Camouflaged: her real hull is kept out of the frame only while her whole ghost stands
        // in for it, so camouflage never reads as a cloak (far away, still building, over the face budget).
        // And a hull that was just fired away to warp, until the engine takes it off this client (ADR-0171
        // Amendment 9).
        ClientShips.engine().hideShips(engineId -> {
            if (WarpOutsideRenderer.shotAway(engineId)) {
                return true;
            }
            CloakVisibility.Mode mode = STORE.mode(engineId, clientTick);
            return mode == CloakVisibility.Mode.HIDDEN
                    || (mode == CloakVisibility.Mode.GHOST && HullFieldRenderer.ghostReady(engineId));
        }, () -> WarpOutsideRenderer.anyShotAway() || !STORE.stealthed().isEmpty());
        HullFieldRenderer.registerAll();
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            STORE.reset();
            HIDDEN.clear();
            HullFieldRenderer.reset();
        }));
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register((context, hit) -> {
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block
                    && ClientShips.engine().hidesBlock(context.world(), block.getBlockPos())) {
                return false;
            }
            return true;
        });
        if (DIAGNOSTICS) {
            LOG.info("ADR-0148 render diagnostics on: vanilla hide path registered, Sodium path {}",
                    ClientShips.engine().hidingDiagnostics());
        }
    }

    /** @return what this client has been told */
    public static HullFieldClientStore store() {
        return STORE;
    }

    /** @return this client's tick count, the clock every stored moment is kept in */
    public static long clientTick() {
        return clientTick;
    }

    private static void tick() {
        clientTick++;
        STORE.prune(clientTick);
        Set<Long> now = new HashSet<>();
        for (HullFieldClientStore.Stealth stealth : STORE.stealthed()) {
            if (STORE.mode(stealth.engineId(), clientTick) != CloakVisibility.Mode.NORMAL) {
                now.add(stealth.engineId());
            }
        }
        boolean returned = false;
        for (Long ship : HIDDEN) {
            if (!now.contains(ship)) {
                returned = true;
                if (DIAGNOSTICS) {
                    LOG.info("ADR-0148 ship {} drawn again for this player", ship);
                }
            }
        }
        if (DIAGNOSTICS) {
            for (Long ship : now) {
                if (!HIDDEN.contains(ship)) {
                    LOG.info("ADR-0148 ship {} {} for this player (Sodium path: {})", ship,
                            STORE.mode(ship, clientTick), ClientShips.engine().hidingDiagnostics());
                }
            }
        }
        HIDDEN.clear();
        HIDDEN.addAll(now);
        if (returned) {
            ClientShips.engine().refreshHiddenShips();
        }
    }

    private static <T> void receive(ResourceLocation channel, int ceiling, Function<byte[], T> decode,
            java.util.function.Consumer<T> apply) {
        ClientPlayNetworking.registerGlobalReceiver(channel, (client, handler, buf, sender) -> {
            T value;
            try {
                value = decode.apply(read(buf, ceiling));
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed {} payload: {}", channel, malformed.getMessage());
                }
                return;
            }
            client.execute(() -> apply.accept(value));
        });
    }

    private static byte[] read(FriendlyByteBuf buf, int ceiling) {
        byte[] bytes = buf.readByteArray(ceiling);
        if (buf.isReadable()) {
            throw new IllegalArgumentException("trailing bytes");
        }
        return bytes;
    }

    /** @return whether the local player is in third person: the outline's rule for her own crew */
    static boolean thirdPerson() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.options != null && !minecraft.options.getCameraType().isFirstPerson();
    }
}
