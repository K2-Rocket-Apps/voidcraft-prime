package dev.voidcraft.model.tractor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Tractor v2: what one ship's crew set on her tractors that outlives a restart (plan section 1.4): her automatic
 * level, the switches on each emitter (by the emitter's ship-local cell, the only name a placed emitter keeps across
 * a restart), and her auto catch list. Links, charges and warm windows are never kept.
 *
 * @param level her automatic level
 * @param switches each emitter's switches that are not their defaults, by cell, in cell order
 * @param catches the ships she catches at {@link TractorAutoLevel#AUTO_CATCH} and the mode for each, in key order
 */
public record TractorShipSettings(
        TractorAutoLevel level,
        Map<BlockCell, EmitterSwitches> switches,
        Map<ShipKey, TractorMode> catches) {

    /** The most ships one crew lists for auto catch. */
    public static final int MAXIMUM_CATCHES = 8;

    /** The most switched emitters one ship keeps: every emitter she may own, with room. */
    public static final int MAXIMUM_SWITCHED = 256;

    private static final Comparator<BlockCell> CELL_ORDER = Comparator.comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z);

    public TractorShipSettings {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(switches, "switches");
        Objects.requireNonNull(catches, "catches");
        if (catches.size() > MAXIMUM_CATCHES) {
            throw new IllegalArgumentException("at most " + MAXIMUM_CATCHES + " ships are listed for auto catch");
        }
        Map<BlockCell, EmitterSwitches> kept = new LinkedHashMap<>();
        switches.entrySet().stream()
                .filter(entry -> !Objects.requireNonNull(entry.getValue(), "switch").isDefault())
                .sorted(Map.Entry.comparingByKey(CELL_ORDER))
                .forEach(entry -> kept.put(Objects.requireNonNull(entry.getKey(), "cell"), entry.getValue()));
        if (kept.size() > MAXIMUM_SWITCHED) {
            throw new IllegalArgumentException("at most " + MAXIMUM_SWITCHED + " emitters keep switches");
        }
        Map<ShipKey, TractorMode> listed = new LinkedHashMap<>();
        catches.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparingLong(ShipKey::value)))
                .forEach(entry -> {
                    TractorMode mode = Objects.requireNonNull(entry.getValue(), "mode");
                    if (mode == TractorMode.RELEASE) {
                        throw new IllegalArgumentException("a catch is made in a holding mode, not RELEASE");
                    }
                    listed.put(Objects.requireNonNull(entry.getKey(), "ship"), mode);
                });
        switches = Collections.unmodifiableMap(kept);
        catches = Collections.unmodifiableMap(listed);
    }

    /** @return a ship nobody set anything on */
    public static TractorShipSettings defaults() {
        return new TractorShipSettings(TractorTuning.DEFAULT_AUTO_LEVEL, Map.of(), Map.of());
    }

    /** @return whether there is nothing to keep: the ship needs no file */
    public boolean isDefault() {
        return level == TractorTuning.DEFAULT_AUTO_LEVEL && switches.isEmpty() && catches.isEmpty();
    }

    /**
     * One emitter's switches (tractor v2): Arm itself is not kept, a restart finds every emitter COLD.
     *
     * @param stayArmed whether it waits READY after a charge or a warm window ends
     * @param autoReLatch the crew's override of the mode's automatic re-latch, or empty for the mode's default
     * @param off whether its power is switched off (OFFLINE)
     */
    public record EmitterSwitches(boolean stayArmed, Optional<Boolean> autoReLatch, boolean off) {
        public EmitterSwitches {
            Objects.requireNonNull(autoReLatch, "autoReLatch");
        }

        /** @return whether every switch is at its default */
        public boolean isDefault() {
            return !stayArmed && autoReLatch.isEmpty() && !off;
        }
    }
}
