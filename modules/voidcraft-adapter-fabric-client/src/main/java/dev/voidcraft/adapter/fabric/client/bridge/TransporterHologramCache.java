package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.transporter.HologramCachePolicy;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The transporter's ship models (ADR-0152 Amendment 6, plan section 6.3): up to four holograms at once (the console's
 * own ship, the chosen target, two recent contacts), least recently drawn released first, within 96 MiB of GPU memory,
 * kept apart from the Master Systems Display's single kept ship. Render thread only.
 */
public final class TransporterHologramCache {

    private static final HologramCachePolicy<Long> POLICY = new HologramCachePolicy<>();
    private static final Map<Long, ShipHologram> KEPT = new HashMap<>();
    private static Set<Long> pinned = Set.of();

    private TransporterHologramCache() {
    }

    /**
     * @param ship a ship, by its Valkyrien Skies id
     * @return its hologram, kept from earlier frames when it was drawn recently
     */
    static ShipHologram of(long ship) {
        ShipHologram hologram = KEPT.computeIfAbsent(ship, ShipHologram::detached);
        for (Long gone : POLICY.touch(ship, hologram.gpuBytes(), pinned)) {
            ShipHologram released = KEPT.remove(gone);
            if (released != null) {
                released.close();
            }
        }
        return hologram;
    }

    /** @param ownShip the ship whose console is open: kept while any other model can go */
    public static void pin(long ownShip) {
        pinned = Set.of(ownShip);
    }

    /** Releases every model: a disconnect or a level change. */
    public static void release() {
        for (ShipHologram hologram : KEPT.values()) {
            hologram.close();
        }
        KEPT.clear();
        POLICY.clear();
        pinned = Set.of();
    }

    /** Releases every Physical mesh (ADR-0152 Amendment 7): a disconnect or a level change. */
    public static void releasePhysical() {
        PhysicalHologram.release();
    }

    /** @return how many models are kept */
    public static int kept() {
        return KEPT.size();
    }

    /** @return the GPU bytes they hold */
    public static long bytes() {
        return POLICY.total();
    }
}
