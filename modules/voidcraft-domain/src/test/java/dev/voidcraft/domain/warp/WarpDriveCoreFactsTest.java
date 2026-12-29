package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp.Kind;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0185: what the drive is told of her cores, and what her crew are told she can choose. */
class WarpDriveCoreFactsTest {

    @Test
    void drivesAreABitPerKindAndWarpIsAlwaysOne() {
        assertEquals(0b001, WarpFacts.DriveCoreFacts.none().drives());
        assertEquals(0b011, new WarpFacts.DriveCoreFacts(Optional.of(ComponentGrade.LIGHT), Optional.empty(), 0, 0)
                .drives());
        assertEquals(0b101, new WarpFacts.DriveCoreFacts(Optional.empty(), Optional.of(ComponentGrade.LIGHT), 0, 0)
                .drives());
        assertEquals(0b111, new WarpFacts.DriveCoreFacts(Optional.of(ComponentGrade.STRATEGIC),
                Optional.of(ComponentGrade.LIGHT), 0, 0).drives());
    }

    @Test
    void aCoreIsPoweredWhenServedHalfOfWhatItAsksOrWhenItAsksNothing() {
        assertTrue(WarpFacts.DriveCoreFacts.none().powered(0.5));
        WarpFacts.DriveCoreFacts asked = new WarpFacts.DriveCoreFacts(Optional.of(ComponentGrade.CAPITAL),
                Optional.empty(), 120, 240);
        assertTrue(asked.powered(0.5));
        assertFalse(new WarpFacts.DriveCoreFacts(Optional.of(ComponentGrade.CAPITAL), Optional.empty(), 119, 240)
                .powered(0.5));
        assertTrue(asked.available(Kind.TRANSWARP));
        assertFalse(asked.available(Kind.RIPTIDE));
        assertTrue(asked.available(Kind.NORMAL));
    }
}
