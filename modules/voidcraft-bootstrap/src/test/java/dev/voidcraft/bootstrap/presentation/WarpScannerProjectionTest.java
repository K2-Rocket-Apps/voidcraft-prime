package dev.voidcraft.bootstrap.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.warp.WarpScannerPhase;
import dev.voidcraft.domain.sensor.WarpScannerTypes.Blindness;
import org.junit.jupiter.api.Test;

/** ADR-0186: what each warp scanner block shows, from the server's own scan alone. */
class WarpScannerProjectionTest {

    @Test
    void aBlindScannerShowsBlindWhateverIsAboutIt() {
        for (Blindness blindness : Blindness.values()) {
            if (blindness == Blindness.NONE) {
                continue;
            }
            assertEquals(WarpScannerPhase.BLIND, WarpScannerProjection.phaseOf(blindness, true, true),
                    blindness.name());
            assertEquals(WarpScannerPhase.BLIND, WarpScannerProjection.phaseOf(blindness, false, false),
                    blindness.name());
        }
    }

    @Test
    void theScannerSheReadsByShowsReadingOnlyWhileAFieldIsHeld() {
        assertEquals(WarpScannerPhase.READING, WarpScannerProjection.phaseOf(Blindness.NONE, true, true));
        assertEquals(WarpScannerPhase.IDLE, WarpScannerProjection.phaseOf(Blindness.NONE, true, false));
    }

    @Test
    void aSecondScannerSheDoesNotReadByIsIdle() {
        assertEquals(WarpScannerPhase.IDLE, WarpScannerProjection.phaseOf(Blindness.NONE, false, true));
    }

    @Test
    void theBlockStateNamesAreTheInterfaceListsWords() {
        assertEquals("idle", WarpScannerPhase.IDLE.getSerializedName());
        assertEquals("reading", WarpScannerPhase.READING.getSerializedName());
        assertEquals("blind", WarpScannerPhase.BLIND.getSerializedName());
        assertEquals("phase", WarpScannerPhase.PROPERTY.getName());
    }
}
