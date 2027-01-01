package dev.voidcraft.client.tractor;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorWire;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a client knows of every tractor emitter it was told about (tractor v2), by ship and cell: the store the
 * emitter's block entity renderer, the console's icons and the cinematic read.
 *
 * <p>The server's newest set for a ship replaces the ship's whole entry, so an emitter it leaves out reads as
 * cold. A ship not refreshed for {@link TractorWire#EMITTER_STALE_TICKS} is forgotten. Progress counts on from
 * the sample by the caller's clock (the client tick the packet arrived on, and the frame's partial tick), so a
 * bar moves smoothly between packets and stops at the end of its phase whatever the network does.
 *
 * <p>Client-thread confined; no Minecraft types, so it is tested as plain Java.
 */
public final class TractorEmitterStates {

    private final Map<Long, Ship> ships = new HashMap<>();

    /**
     * Takes one ship's newest set.
     *
     * @param sourceId the ship's Valkyrien Skies id
     * @param samples every emitter's state, as the packet carried it
     * @param clientTick the client tick it arrived on
     */
    public void accept(long sourceId, List<TractorEmitterSample> samples, long clientTick) {
        Objects.requireNonNull(samples, "samples");
        Map<BlockCell, View> byCell = new LinkedHashMap<>();
        for (TractorEmitterSample sample : samples) {
            byCell.put(sample.cell(), new View(sample, clientTick));
        }
        ships.put(sourceId, new Ship(byCell, clientTick));
    }

    /**
     * What is known of one emitter.
     *
     * @param sourceId its ship's Valkyrien Skies id
     * @param cell its cell (its block position in the shipyard)
     * @return its view, or empty when the client was told nothing of it, which means cold
     */
    public Optional<View> find(long sourceId, BlockCell cell) {
        Ship ship = ships.get(sourceId);
        return ship == null ? Optional.empty() : Optional.ofNullable(ship.byCell.get(cell));
    }

    /**
     * One emitter's phase, cold when nothing is known.
     *
     * @param sourceId its ship's id
     * @param cell its cell
     * @param clientTick now
     * @return the phase
     */
    public TractorEmitterPhase phaseOf(long sourceId, BlockCell cell, long clientTick) {
        return find(sourceId, cell).map(view -> view.sample().phase()).orElse(TractorEmitterPhase.COLD);
    }

    /**
     * Every emitter known aboard one ship.
     *
     * @param sourceId the ship's id
     * @return the views, in the server's slot order
     */
    public Collection<View> forShip(long sourceId) {
        Ship ship = ships.get(sourceId);
        return ship == null ? List.of() : List.copyOf(ship.byCell.values());
    }

    /**
     * Forgets every ship not refreshed for the stale time. Called once a client tick.
     *
     * @param clientTick now
     */
    public void expire(long clientTick) {
        ships.values().removeIf(ship -> clientTick - ship.receivedTick >= TractorWire.EMITTER_STALE_TICKS);
    }

    /** Forgets everything, as on a join or a disconnect. */
    public void reset() {
        ships.clear();
    }

    /** @return how many ships are known */
    public int ships() {
        return ships.size();
    }

    /**
     * One emitter as last told, with the client tick it arrived on.
     *
     * @param sample the server's sample
     * @param receivedTick the client tick it arrived on
     */
    public record View(TractorEmitterSample sample, long receivedTick) {

        public View {
            Objects.requireNonNull(sample, "sample");
        }

        /**
         * How far through its timed phase the emitter is now.
         *
         * @param clientTick now
         * @param partialTick the frame's partial tick, {@code 0..1}
         * @return {@code 0..1}; {@code 1} for an untimed phase
         */
        public double progress(long clientTick, double partialTick) {
            return sample.progress(clientTick - receivedTick + partialTick);
        }

        /**
         * Ticks left of its timed phase now.
         *
         * @param clientTick now
         * @param partialTick the frame's partial tick
         * @return ticks left, {@code 0} for an untimed phase
         */
        public double remainingTicks(long clientTick, double partialTick) {
            return sample.remainingTicks(clientTick - receivedTick + partialTick);
        }

        /**
         * Seconds left of its timed phase now, for the console's "CHARGING 0.8 s".
         *
         * @param clientTick now
         * @param partialTick the frame's partial tick
         * @return seconds left
         */
        public double remainingSeconds(long clientTick, double partialTick) {
            return remainingTicks(clientTick, partialTick) / 20.0;
        }
    }

    private record Ship(Map<BlockCell, View> byCell, long receivedTick) {
    }
}
