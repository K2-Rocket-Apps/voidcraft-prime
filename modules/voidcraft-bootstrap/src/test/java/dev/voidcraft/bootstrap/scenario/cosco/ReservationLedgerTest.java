package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Issue #337: two features may not silently share a cell. A conflicting second reservation fails the plan
 * naming both; only the very same reservation stated twice is allowed, and every hull states exactly as many
 * repeats as are documented here, so a new one is a decision rather than an accident.
 */
class ReservationLedgerTest {

    private static final BlockCell CELL = new BlockCell(3, 40, 7);

    private static CoscoLayout.Reservation reservation(CoscoLayout.ReservationKind kind, String label, String group) {
        return new CoscoLayout.Reservation(kind, label, CELL, Optional.of(BlockFacing.NORTH), 4,
                Optional.of(CELL.offset(0, 0, -1)), group);
    }

    @Test
    void anotherKindOnAnOccupiedCellIsAConflictNamingBoth() {
        ReservationLedger ledger = new ReservationLedger();
        ledger.add(reservation(CoscoLayout.ReservationKind.WARP_CORE, "Warp core", "Main Engineering"));
        IllegalStateException conflict = assertThrows(IllegalStateException.class,
                () -> ledger.add(reservation(CoscoLayout.ReservationKind.CONSOLE, "CAPTAIN", "Battle Bridge")));
        assertTrue(conflict.getMessage().contains("WARP_CORE 'Warp core'"), conflict.getMessage());
        assertTrue(conflict.getMessage().contains("CONSOLE 'CAPTAIN'"), conflict.getMessage());
        assertTrue(conflict.getMessage().contains(CELL.toString()), conflict.getMessage());
        assertEquals(1, ledger.all().size(), "the conflicting reservation was not taken");
    }

    @Test
    void theSameKindUnderAnotherLabelOrGroupIsStillAConflict() {
        ReservationLedger ledger = new ReservationLedger();
        ledger.add(reservation(CoscoLayout.ReservationKind.TURBOLIFT_PAD, "Deck 3 Neck pad 1", "Neck"));
        assertThrows(IllegalStateException.class, () -> ledger.add(
                reservation(CoscoLayout.ReservationKind.TURBOLIFT_PAD, "Deck 3 Neck pad 2", "Neck")));
        assertThrows(IllegalStateException.class, () -> ledger.add(
                reservation(CoscoLayout.ReservationKind.TURBOLIFT_PAD, "Deck 3 Neck pad 1", "Saucer")),
                "the same label in another group is another owner");
    }

    @Test
    void theVeryReservationStatedTwiceIsAllowedKeptAndCounted() {
        ReservationLedger ledger = new ReservationLedger();
        CoscoLayout.Reservation pad = reservation(CoscoLayout.ReservationKind.TURBOLIFT_PAD, "Deck 3 Neck pad 1",
                "Neck");
        ledger.add(pad);
        ledger.add(pad);
        ledger.add(new CoscoLayout.Reservation(CoscoLayout.ReservationKind.TURBOLIFT_PAD, "Deck 3 Neck pad 1", CELL,
                Optional.of(BlockFacing.NORTH), 4, Optional.of(CELL.offset(0, 0, -1)), "Neck"));
        assertEquals(3, ledger.all().size(), "a repeat is kept, so the plan's output is as it was");
        assertEquals(2, ledger.repeats());
    }

    @Test
    void differentCellsNeverConflict() {
        ReservationLedger ledger = new ReservationLedger();
        ledger.add(reservation(CoscoLayout.ReservationKind.CONSOLE, "HELM", "Main Bridge"));
        ledger.add(new CoscoLayout.Reservation(CoscoLayout.ReservationKind.CONSOLE, "HELM", CELL.offset(1, 0, 0),
                Optional.of(BlockFacing.NORTH), 4, Optional.empty(), "Main Bridge"));
        assertEquals(2, ledger.all().size());
        assertEquals(0, ledger.repeats());
    }

    /** The Cosco at her design length and the Tempest state no repeat at all. */
    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void aCapitalHullAtHerDesignLengthRepeatsNothing(HullProfile profile) {
        assertEquals(0, CoscoRaster.of(profile).hull.layout().ledger.repeats(),
                profile + " reserves each cell once");
    }

    /**
     * The test-length Cosco (a unit-test hull, 200 blocks) lays six lift pads down twice where two bank passes
     * meet on a short hull: the same pad, label and bank each time, so the one idempotent repeat the generator
     * has. Pinned exactly: a seventh, or a repeat of anything else, fails here before it fails anywhere else.
     */
    @Test
    void theTestLengthCoscoRepeatsExactlySixLiftPadsAndNothingElse() {
        CoscoLayout layout = new CoscoHull(CoscoSpec.TEST_LENGTH).layout();
        assertEquals(6, layout.ledger.repeats());
        long pads = layout.reservations(CoscoLayout.ReservationKind.TURBOLIFT_PAD).size();
        long distinct = layout.reservations(CoscoLayout.ReservationKind.TURBOLIFT_PAD).stream()
                .map(CoscoLayout.Reservation::cell).distinct().count();
        assertEquals(6, pads - distinct, "all six repeats are lift pads");
    }
}
