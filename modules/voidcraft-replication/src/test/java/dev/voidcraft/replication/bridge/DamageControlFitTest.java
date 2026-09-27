package dev.voidcraft.replication.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0064: a damage plan's cause reference may run to 256 characters; a Damage Control row is fitted
 * to its 32-character bound rather than refused, at the producer and again at the projection.
 */
class DamageControlFitTest {

    @Test
    @DisplayName("a 256-character cause is fitted, keeping its head, and the row builds")
    void longCauseIsFitted() {
        String cause = "weapon:beam:" + "x".repeat(230) + ":secondary:9:0";
        String fitted = DamageControlTaskContext.fit(cause);
        assertTrue(fitted.length() <= DamageControlStationProjector.TEXT_LIMIT, fitted);
        assertTrue(cause.startsWith(fitted.substring(0, fitted.length() - 1)), "the head is kept");
        assertEquals(fitted, DamageControlStationProjector.fit(cause));
        assertEquals("unspecified", DamageControlStationProjector.fit("   "));

        DamageControlTask task = new DamageControlTask(DamageControlTaskKind.REPAIR_HULL, new BlockCell(1, 2, 3),
                Optional.empty(), Optional.empty(), 1.0, new DamageControlTaskContext(fitted,
                        List.of("repair:hull_seal"), List.of("physical:reach"), List.of("voidcraft:hull_sealer"),
                        DamageControlTaskAccessibility.UNKNOWN, "repair"));
        DamageControlTaskProjection row = DamageControlStationProjector.row(task);
        assertEquals(fitted, row.causeRef());
        assertEquals("REPAIR_HULL", row.kind());
    }
}
