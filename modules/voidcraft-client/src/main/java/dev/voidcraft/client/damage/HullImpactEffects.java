package dev.voidcraft.client.damage;

import dev.voidcraft.model.damage.HullImpactFeedbackTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The client's bounded, capped set of live hull impact sparks, one entry per real struck cell.
 *
 * <p>Pure and engine-agnostic on purpose, the same discipline {@code ShieldImpactEffects} follows:
 * it names no Minecraft and no Valkyrien Skies type, so the whole cap, lifetime, and eviction policy
 * is unit-testable with no game running. It holds ship-local geometry exactly as it arrived; the
 * conversion to world space happens once, later, at a renderer's coordinate boundary.
 *
 * <p><b>No coalescing window, unlike {@code ShieldImpactEffects}.</b> A shield region can be hit
 * again while its charge is still draining, so sustained fire on one region has to fold into a
 * single continuously-aging effect or it would strobe. A struck hull cell cannot be hit again: once
 * a block is destroyed the cell is air, so every entry here already corresponds to a genuinely new
 * piece of destruction and {@link #accept} simply keys by the cell. This is also what keeps the
 * class honest against Issue #158's "the presentation never draws damage that did not happen": an
 * entry exists only because {@code HullImpactProjector} found a real dirtied cell.
 *
 * <p><b>Hard caps, enforced where the store is written, not where it is read.</b> A ship over
 * {@link HullImpactFeedbackTuning#maxActivePerShip()} evicts its own oldest effect; the whole store
 * over {@link HullImpactFeedbackTuning#maxActiveTotal()} evicts the globally oldest effect,
 * regardless of which ship it belongs to. Both are oldest-first, the same policy
 * {@code ShieldImpactEffects} uses: a sustained bombardment degrades by dropping effects, never by
 * queueing them, and never by growing past either bound.
 *
 * <p>Single-threaded by contract: the client render/tick thread owns an instance.
 */
public final class HullImpactEffects {

    private final HullImpactFeedbackTuning tuning;
    private final Map<Long, Map<BlockCell, Effect>> byShip = new LinkedHashMap<>();

    /** A store with the shipped caps. */
    public HullImpactEffects() {
        this(HullImpactFeedbackTuning.defaults());
    }

    /**
     * @param tuning the caps and lifetimes this store enforces
     */
    public HullImpactEffects(HullImpactFeedbackTuning tuning) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * Records one committed hull impact.
     *
     * @param shipId the renderer's identity for the struck ship
     * @param cell the ship-local cell that was actually destroyed
     * @param region which of the ship's six faces the cell is closest to
     * @param intensity the coarse 0..255 committed-magnitude scale
     * @param nowTick the current client tick
     * @return true when the effect is still live after caps were enforced; false when this exact
     *     insertion was itself the one evicted (a ship or store already saturated with strictly
     *     newer effects), so a caller must not draw a burst for it
     */
    public boolean accept(long shipId, BlockCell cell, ShieldRegion region, int intensity, long nowTick) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(region, "region");
        if (intensity < 0 || intensity > 255) {
            throw new IllegalArgumentException("intensity must be 0..255, got " + intensity);
        }
        prune(nowTick);
        Map<BlockCell, Effect> ship = byShip.computeIfAbsent(shipId, id -> new LinkedHashMap<>());
        // Re-inserted last, so per-ship iteration order is oldest-first for eviction.
        ship.remove(cell);
        ship.put(cell, new Effect(cell, region, intensity, nowTick));
        enforceCaps(shipId);
        Map<BlockCell, Effect> survivors = byShip.get(shipId);
        return survivors != null && survivors.containsKey(cell);
    }

    /**
     * Every impact a renderer should draw this frame, per ship.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return live impacts, ships in insertion order; a ship with nothing left to draw does not
     *     appear at all
     */
    public List<ShipImpacts> impacts(long nowTick, double partialTick) {
        prune(nowTick);
        List<ShipImpacts> out = new ArrayList<>();
        for (Map.Entry<Long, Map<BlockCell, Effect>> entry : byShip.entrySet()) {
            List<ImpactSpec> specs = new ArrayList<>();
            for (Effect effect : entry.getValue().values()) {
                if (!effect.expired(nowTick, tuning)) {
                    specs.add(effect.spec(nowTick, partialTick, tuning));
                }
            }
            if (!specs.isEmpty()) {
                out.add(new ShipImpacts(entry.getKey(), List.copyOf(specs)));
            }
        }
        return List.copyOf(out);
    }

    /**
     * How many effects are currently live, across every ship.
     *
     * @param nowTick the current client tick
     * @return the live count, never above {@link HullImpactFeedbackTuning#maxActiveTotal()}
     */
    public int activeCount(long nowTick) {
        prune(nowTick);
        int count = 0;
        for (Map<BlockCell, Effect> ship : byShip.values()) {
            count += ship.size();
        }
        return count;
    }

    /** Drops one ship's effects, for an unload. */
    public void forget(long shipId) {
        byShip.remove(shipId);
    }

    /** Drops every effect, for a disconnect or on joining a world. */
    public void clear() {
        byShip.clear();
    }

    private void prune(long nowTick) {
        byShip.entrySet().removeIf(entry -> {
            entry.getValue().values().removeIf(effect -> effect.expired(nowTick, tuning));
            return entry.getValue().isEmpty();
        });
    }

    private void enforceCaps(long shipId) {
        Map<BlockCell, Effect> ship = byShip.get(shipId);
        while (ship != null && ship.size() > tuning.maxActivePerShip()) {
            evictOldest(ship);
        }
        while (totalActive() > tuning.maxActiveTotal()) {
            long oldestShip = -1L;
            long oldestTick = Long.MAX_VALUE;
            for (Map.Entry<Long, Map<BlockCell, Effect>> entry : byShip.entrySet()) {
                for (Effect effect : entry.getValue().values()) {
                    if (effect.startTick < oldestTick) {
                        oldestTick = effect.startTick;
                        oldestShip = entry.getKey();
                    }
                }
            }
            if (oldestShip == -1L) {
                break;
            }
            Map<BlockCell, Effect> victim = byShip.get(oldestShip);
            evictOldest(victim);
            if (victim.isEmpty()) {
                byShip.remove(oldestShip);
            }
        }
    }

    private static void evictOldest(Map<BlockCell, Effect> ship) {
        BlockCell oldestCell = null;
        long oldestTick = Long.MAX_VALUE;
        for (Effect effect : ship.values()) {
            if (effect.startTick < oldestTick) {
                oldestTick = effect.startTick;
                oldestCell = effect.cell;
            }
        }
        if (oldestCell != null) {
            ship.remove(oldestCell);
        }
    }

    private int totalActive() {
        int count = 0;
        for (Map<BlockCell, Effect> ship : byShip.values()) {
            count += ship.size();
        }
        return count;
    }

    private record Effect(BlockCell cell, ShieldRegion region, int intensity, long startTick) {

        boolean expired(long nowTick, HullImpactFeedbackTuning tuning) {
            return nowTick - startTick >= tuning.lifetimeTicks() + tuning.glowTailTicks();
        }

        ImpactSpec spec(long nowTick, double partialTick, HullImpactFeedbackTuning tuning) {
            double ageTicks = (nowTick - startTick) + partialTick;
            double coreProgress = clamp01(ageTicks / tuning.lifetimeTicks());
            double tailProgress = tuning.glowTailTicks() == 0
                    ? 1.0
                    : clamp01((ageTicks - tuning.lifetimeTicks()) / tuning.glowTailTicks());
            return new ImpactSpec(
                    cell.centreInModel(), region, intensity / 255.0, coreProgress, tailProgress);
        }

        private static double clamp01(double value) {
            return Math.max(0.0, Math.min(1.0, value));
        }
    }

    /** One ship's drawable impacts for one frame. */
    public record ShipImpacts(long shipId, List<ImpactSpec> impacts) {

        public ShipImpacts {
            Objects.requireNonNull(impacts, "impacts");
            impacts = List.copyOf(impacts);
        }
    }

    /**
     * One drawable impact.
     *
     * @param localPoint the struck cell's ship-local centre
     * @param region which face the cell is closest to
     * @param intensity committed magnitude scaled to {@code [0, 1]}
     * @param coreProgress how far through the spark/flash core phase this frame is, {@code [0, 1]};
     *     {@code 1.0} once the core phase has finished
     * @param tailProgress how far through the fading debris tail this frame is, {@code [0, 1]};
     *     {@code 0.0} until the core phase finishes
     */
    public record ImpactSpec(
            ModelPoint localPoint, ShieldRegion region, double intensity, double coreProgress,
            double tailProgress) {
    }
}
