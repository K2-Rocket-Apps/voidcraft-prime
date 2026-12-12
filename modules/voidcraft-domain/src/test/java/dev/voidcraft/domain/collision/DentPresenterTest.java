package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Issue #677 (D1): dents announced from integrity alone, within a budget, refreshed and cleared. */
class DentPresenterTest {
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final ShipKey A = new ShipKey(1);
    private static final ShipKey B = new ShipKey(2);

    private final Map<ShipKey, TreeMap<BlockCell, DamageIntegrityEntry>> integrity = new HashMap<>();
    private final DentPresenter presenter = new DentPresenter(new DentPresenter.Source() {
        @Override
        public Set<ShipKey> ships() {
            return integrity.keySet();
        }

        @Override
        public List<DamageIntegrityEntry> page(ShipKey ship, Optional<BlockCell> after, int limit) {
            var map = integrity.get(ship);
            var tail = after.map(cell -> map.tailMap(cell, false)).orElse(map);
            return tail.values().stream().limit(limit).toList();
        }
    }, MechanicalMaterialCatalog::stagesOf);

    private void damage(ShipKey ship, BlockCell cell, int remaining) {
        integrity.computeIfAbsent(ship, key -> new TreeMap<>(java.util.Comparator.comparingInt(BlockCell::x)
                .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z)))
                .put(cell, new DamageIntegrityEntry(cell, PLATE, 12, remaining));
    }

    @Test
    void stagesComeFromIntegrityAndStrainIsNotShown() {
        damage(A, new BlockCell(0, 0, 0), 11);
        damage(A, new BlockCell(1, 0, 0), 9);
        damage(A, new BlockCell(2, 0, 0), 4);
        var marks = presenter.tick(0);
        assertEquals(List.of(new DentPresenter.Mark(A, new BlockCell(1, 0, 0), DentPresenter.DENTED_PROGRESS),
                new DentPresenter.Mark(A, new BlockCell(2, 0, 0), DentPresenter.CRUSHED_PROGRESS)), marks);
    }

    @Test
    void aFiveHundredCellDentRespectsTheBudgetAndRefreshesBeforeTheClientForgets() {
        for (int i = 0; i < 500; i++) {
            damage(A, new BlockCell(i, 0, 0), 6);
        }
        List<DentPresenter.Mark> all = new ArrayList<>();
        long tick = 0;
        for (; tick < 30; tick++) {
            var marks = presenter.tick(tick);
            assertTrue(marks.size() <= DentPresenter.CELLS_PER_TICK);
            all.addAll(marks);
        }
        assertEquals(500, all.size(), "every cell announced once, within 16 ticks");
        assertTrue(presenter.tick(tick).isEmpty(), "nothing more until the refresh");
        assertEquals(DentPresenter.CELLS_PER_TICK, presenter.tick(DentPresenter.REFRESH_TICKS + 15).size());
        assertTrue(DentPresenter.REFRESH_TICKS < 400, "inside the client's 400-tick overlay expiry");
    }

    @Test
    void aRepairedCellIsClearedAfterTheNextWalk() {
        damage(A, new BlockCell(0, 0, 0), 6);
        damage(A, new BlockCell(1, 0, 0), 6);
        assertEquals(2, presenter.tick(0).size());
        integrity.get(A).remove(new BlockCell(1, 0, 0));
        presenter.tick(DentPresenter.REFRESH_TICKS);
        var next = presenter.tick(DentPresenter.REFRESH_TICKS + 1);
        assertEquals(List.of(new DentPresenter.Mark(A, new BlockCell(1, 0, 0), DentPresenter.CLEAR)), next);
    }

    @Test
    void shipsShareTheBudgetInTurn() {
        for (int i = 0; i < 100; i++) {
            damage(A, new BlockCell(i, 0, 0), 6);
            damage(B, new BlockCell(i, 0, 0), 6);
        }
        var first = presenter.tick(0);
        var second = presenter.tick(1);
        assertTrue(first.stream().allMatch(mark -> mark.ship().equals(A)));
        assertTrue(second.stream().allMatch(mark -> mark.ship().equals(B)), "B is served next, not starved");
    }

    @Test
    void oneShipShowsAtMostItsCap() {
        for (int i = 0; i < DentPresenter.MAX_SHOWN_PER_SHIP + 40; i++) {
            damage(A, new BlockCell(i, 0, 0), 6);
        }
        int shown = 0;
        for (long tick = 0; tick < 40; tick++) {
            shown += presenter.tick(tick).size();
        }
        assertEquals(DentPresenter.MAX_SHOWN_PER_SHIP, shown);
        assertTrue(presenter.describe().contains("capped=40"), presenter.describe());
    }
}
