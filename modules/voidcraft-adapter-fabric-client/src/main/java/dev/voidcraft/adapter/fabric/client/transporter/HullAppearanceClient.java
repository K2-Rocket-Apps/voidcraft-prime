package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.model.transporter.HullAppearanceShell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * The hostile contacts' appearance shells the server sent this operator (ADR-0154 D3), assembled from their chunks on
 * {@code voidcraft:hull_appearance}. A shell is drawn only once every chunk of it has arrived; one whose chunks stop
 * arriving is dropped when another begins, and every shell is dropped when the server sends an empty message. At
 * most {@value #MOST_SHELLS} are kept, and none past a disconnect. Client thread only.
 */
public final class HullAppearanceClient {

    /** The most shells kept. */
    static final int MOST_SHELLS = 4;

    private static final Map<Long, HullAppearanceShell> SHELLS = new HashMap<>();
    private static final Map<Long, Partial> PARTIAL = new HashMap<>();

    private HullAppearanceClient() {
    }

    /** One shell's chunks so far. */
    private record Partial(long revision, boolean deep, int count, List<HullAppearanceShell.Chunk> chunks) {
    }

    /** Registers the receiver; once. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.HULL_APPEARANCE,
                (client, handler, buf, sender) -> {
                    HullAppearanceShell.Chunk chunk;
                    try {
                        byte[] bytes = buf.readByteArray(HullAppearanceShell.CHUNK_BYTES + 32);
                        if (bytes.length == 0) {
                            // The operator is no longer entitled to a shell: drop every one held.
                            client.execute(HullAppearanceClient::reset);
                            return;
                        }
                        chunk = HullAppearanceShell.Chunk.decode(bytes);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> accept(chunk));
                });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(HullAppearanceClient::reset));
    }

    static void accept(HullAppearanceShell.Chunk chunk) {
        Partial partial = PARTIAL.get(chunk.target());
        if (partial == null || partial.revision() != chunk.revision() || partial.deep() != chunk.deep()
                || partial.count() != chunk.count()) {
            partial = new Partial(chunk.revision(), chunk.deep(), chunk.count(), new ArrayList<>());
            PARTIAL.put(chunk.target(), partial);
        }
        partial.chunks().removeIf(held -> held.index() == chunk.index());
        partial.chunks().add(chunk);
        if (partial.chunks().size() < partial.count()) {
            return;
        }
        PARTIAL.remove(chunk.target());
        HullAppearanceShell shell;
        try {
            shell = HullAppearanceShell.join(partial.chunks());
        } catch (RuntimeException malformed) {
            return;
        }
        if (SHELLS.size() >= MOST_SHELLS && !SHELLS.containsKey(shell.target())) {
            SHELLS.clear();
        }
        SHELLS.put(shell.target(), shell);
    }

    /**
     * @param target a contact's ship, as the console view names her
     * @return the last whole shell of her the server sent, if any
     */
    public static Optional<HullAppearanceShell> shellOf(long target) {
        return Optional.ofNullable(SHELLS.get(target));
    }

    /** Forgets every shell: a disconnect or a level change. */
    public static void reset() {
        SHELLS.clear();
        PARTIAL.clear();
    }
}
