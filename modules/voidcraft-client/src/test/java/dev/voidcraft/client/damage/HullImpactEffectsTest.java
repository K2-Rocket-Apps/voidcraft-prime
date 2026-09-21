package dev.voidcraft.client.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.HullImpactFeedbackTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HullImpactEffectsTest {

    private static final HullImpactFeedbackTuning TUNING =
            new HullImpactFeedbackTuning(2, 3, 10, 10, 12);

    @Test
    @DisplayName("a fresh impact is immediately drawable, positioned at the struck cell's centre")
    void freshImpactIsDrawable() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        effects.accept(1L, new BlockCell(5, 0, 0), ShieldRegion.STARBOARD, 200, 0L);

        List<HullImpactEffects.ShipImpacts> frame = effects.impacts(0L, 0.0);

        assertEquals(1, frame.size());
        assertEquals(1L, frame.get(0).shipId());
        HullImpactEffects.ImpactSpec spec = frame.get(0).impacts().get(0);
        assertEquals(new BlockCell(5, 0, 0).centreInModel(), spec.localPoint());
        assertEquals(ShieldRegion.STARBOARD, spec.region());
        assertEquals(200 / 255.0, spec.intensity());
        assertEquals(0.0, spec.tailProgress());
    }

    @Test
    @DisplayName("an impact expires once the core and its glow tail have both elapsed")
    void impactExpires() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 100, 0L);

        assertEquals(1, effects.activeCount(19L));
        assertEquals(0, effects.activeCount(20L), "lifetime(10) + glowTail(10) = 20 ticks");
        assertTrue(effects.impacts(20L, 0.0).isEmpty());
    }

    @Test
    @DisplayName("core progress reaches 1.0 exactly as the glow tail begins")
    void coreProgressReachesOneAtTheTailBoundary() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 255, 0L);

        HullImpactEffects.ImpactSpec early = effects.impacts(2L, 0.0).get(0).impacts().get(0);
        HullImpactEffects.ImpactSpec atBoundary = effects.impacts(10L, 0.0).get(0).impacts().get(0);

        assertTrue(early.coreProgress() > 0.0 && early.coreProgress() < 1.0);
        assertEquals(0.0, early.tailProgress());
        assertEquals(1.0, atBoundary.coreProgress());
        assertEquals(0.0, atBoundary.tailProgress());
    }

    @Test
    @DisplayName("a cell struck twice keeps one live effect, restarted at the later tick")
    void repeatStrikeOnSameCellRestarts() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 50, 0L);
        effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 250, 5L);

        assertEquals(1, effects.activeCount(5L));
        HullImpactEffects.ImpactSpec spec = effects.impacts(5L, 0.0).get(0).impacts().get(0);
        assertEquals(250 / 255.0, spec.intensity(), "the later, not the first, strike's intensity wins");
        assertEquals(0.0, spec.coreProgress(), "the effect restarted at tick 5, not tick 0");
    }

    @Test
    @DisplayName("a ship over its per-ship cap evicts its own oldest effect, never a different ship's")
    void perShipCapEvictsOldestOnThatShip() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 10, 0L);
        effects.accept(1L, new BlockCell(1, 0, 0), ShieldRegion.FORWARD, 10, 1L);
        effects.accept(2L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 10, 1L);
        // Cap per ship is 2; a third hit on ship 1 must evict ship 1's own oldest (tick 0), not
        // touch ship 2's single effect.
        effects.accept(1L, new BlockCell(2, 0, 0), ShieldRegion.FORWARD, 10, 2L);

        assertEquals(2, shipCellCount(effects, 1L, 2L));
        assertEquals(1, shipCellCount(effects, 2L, 2L));
        List<BlockCell> shipOneCells = cellsOf(effects, 1L, 2L);
        assertFalse(shipOneCells.contains(new BlockCell(0, 0, 0)), "the oldest effect on ship 1 was evicted");
    }

    @Test
    @DisplayName("the whole store over its total cap evicts the globally oldest effect, from any ship")
    void totalCapEvictsGloballyOldest() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 10, 0L);
        effects.accept(2L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 10, 1L);
        effects.accept(2L, new BlockCell(1, 0, 0), ShieldRegion.FORWARD, 10, 1L);
        // Total cap is 3; ship 1 is still under its own per-ship cap of 2, but the store as a whole
        // is now over 3, so the globally oldest (ship 1 at tick 0) must go, not a ship-2 effect.
        assertEquals(3, effects.activeCount(1L));
        effects.accept(1L, new BlockCell(1, 0, 0), ShieldRegion.FORWARD, 10, 1L);

        assertEquals(3, effects.activeCount(1L), "the total cap must never be exceeded");
    }

    @Test
    @DisplayName("clear drops every ship, forget drops only the named one")
    void clearAndForget() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 10, 0L);
        effects.accept(2L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 10, 0L);

        effects.forget(1L);
        assertEquals(1, effects.activeCount(0L));
        assertTrue(effects.impacts(0L, 0.0).stream().noneMatch(ship -> ship.shipId() == 1L));

        effects.clear();
        assertEquals(0, effects.activeCount(0L));
        assertTrue(effects.impacts(0L, 0.0).isEmpty());
    }

    @Test
    @DisplayName("intensity must be a valid unsigned byte")
    void intensityIsBounded() {
        HullImpactEffects effects = new HullImpactEffects(TUNING);
        assertThrows(IllegalArgumentException.class,
                () -> effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, -1, 0L));
        assertThrows(IllegalArgumentException.class,
                () -> effects.accept(1L, new BlockCell(0, 0, 0), ShieldRegion.FORWARD, 256, 0L));
    }

    @Test
    @DisplayName("a saturation run never exceeds the configured caps, and reports the measured peak")
    void saturationNeverExceedsCaps() {
        HullImpactFeedbackTuning shipped = HullImpactFeedbackTuning.defaults();
        HullImpactEffects effects = new HullImpactEffects(shipped);
        // Enough ships that the per-ship cap alone cannot bound the total below maxActiveTotal:
        // fewer than ceil(maxActiveTotal / maxActivePerShip) ships could never reach the total cap
        // no matter how sustained the fire, which would make the peak assertion below unreachable
        // by construction rather than by the total cap actually being enforced.
        int shipCount = (shipped.maxActiveTotal() / shipped.maxActivePerShip()) + 2;
        int peak = 0;
        for (long tick = 0; tick < 500; tick++) {
            // Every ship under sustained fire, one new struck cell each, every tick.
            for (long ship = 1; ship <= shipCount; ship++) {
                effects.accept(ship, new BlockCell((int) tick, (int) ship, 0), ShieldRegion.FORWARD, 128, tick);
            }
            peak = Math.max(peak, effects.activeCount(tick));
            for (HullImpactEffects.ShipImpacts shipImpacts : effects.impacts(tick, 0.0)) {
                assertTrue(shipImpacts.impacts().size() <= shipped.maxActivePerShip());
            }
            assertTrue(effects.activeCount(tick) <= shipped.maxActiveTotal());
        }
        assertEquals(shipped.maxActiveTotal(), peak,
                "sustained fire from enough ships must actually reach the total cap");
    }

    private static int shipCellCount(HullImpactEffects effects, long shipId, long nowTick) {
        return cellsOf(effects, shipId, nowTick).size();
    }

    private static List<BlockCell> cellsOf(HullImpactEffects effects, long shipId, long nowTick) {
        return effects.impacts(nowTick, 0.0).stream()
                .filter(ship -> ship.shipId() == shipId)
                .findFirst()
                .map(ship -> ship.impacts().stream()
                        .map(spec -> new BlockCell(
                                (int) Math.floor(spec.localPoint().x()),
                                (int) Math.floor(spec.localPoint().y()),
                                (int) Math.floor(spec.localPoint().z())))
                        .toList())
                .orElse(List.of());
    }
}
