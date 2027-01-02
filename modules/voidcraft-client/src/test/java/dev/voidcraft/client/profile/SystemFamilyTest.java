package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.profile.TickWork;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class SystemFamilyTest {
    @Test
    void everySystemHasAFamilyAndEveryFamilyHasASystem() {
        var used = EnumSet.noneOf(SystemFamily.class);
        for (var work : TickWork.values()) {
            used.add(SystemFamily.of(work));
            if (work.name().endsWith("_NETWORK")) {
                assertEquals(SystemFamily.NETWORK, SystemFamily.of(work), work.name());
            }
            if (work.name().endsWith("_SAVE")) {
                assertEquals(SystemFamily.SAVING, SystemFamily.of(work), work.name());
            }
        }
        assertEquals(EnumSet.allOf(SystemFamily.class), used);
    }

    @Test
    void theOwnersGroupingsHold() {
        assertEquals(SystemFamily.POWER, SystemFamily.of(TickWork.THERMAL));
        assertEquals(SystemFamily.COLLISIONS, SystemFamily.of(TickWork.EXTERIOR_SCAN));
        assertEquals(SystemFamily.SENSORS, SystemFamily.of(TickWork.SILHOUETTES));
        assertEquals(SystemFamily.NETWORK, SystemFamily.of(TickWork.VISUALS));
        assertEquals(SystemFamily.NETWORK, SystemFamily.of(TickWork.COMBAT_STATUS));
        assertEquals(SystemFamily.SPACE, SystemFamily.of(TickWork.FAR_HULL_GALLERY));
        assertEquals(SystemFamily.SESSION, SystemFamily.of(TickWork.DIAGNOSTICS));
        assertEquals(SystemFamily.WEAPONS, SystemFamily.of(TickWork.ENGAGE_ALL));
        assertEquals(SystemFamily.AIR, SystemFamily.of(TickWork.DOORS));
        assertEquals(SystemFamily.ENGINE, SystemFamily.of(TickWork.OWNERSHIP));
    }
}
