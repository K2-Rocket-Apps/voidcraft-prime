package dev.voidcraft.contract.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Issue #682 (D6): Engineering's damper rows are bounded, checked and worded as the inspector words them. */
class DamperRowProjectionTest {

    @Test
    void aRowIsWordedInMetresAndPercentAndRefusesHeadroomAboveItsPulse() {
        DamperRowProjection row = new DamperRowProjection(12, DamperRowProjection.decis(30.0),
                DamperRowProjection.decis(15.0), DamperRowProjection.decis(9.5), DamperRowProjection.permille(1.0),
                DamperRowProjection.permille(0.5));
        assertEquals("DAMPER 12: 30.0 m/s2, pulse 9.5/15.0 m/s, power 100%, health 50%", row.words());
        assertThrows(IllegalArgumentException.class, () -> new DamperRowProjection(12, 300, 150, 151, 1000, 1000));
        assertThrows(IllegalArgumentException.class, () -> new DamperRowProjection(0, 300, 150, 150, 1000, 1000));
        assertEquals(0, DamperRowProjection.decis(Double.NaN));
        assertEquals(DamperRowProjection.MAX_DECIS, DamperRowProjection.decis(1e9));
        assertEquals(1000, DamperRowProjection.permille(3));
    }

    @Test
    void onlyAnEntitledProjectionCarriesDampersAndNeverMoreThanItsCap() {
        EngineeringStationProjection omitted = EngineeringStationProjection.omitted();
        List<DamperRowProjection> many = new ArrayList<>();
        for (int index = 1; index <= 40; index++) {
            many.add(new DamperRowProjection(index, 300, 150, 150, 1000, 1000));
        }
        assertSame(omitted, omitted.withDampers(many));
        EngineeringStationProjection shown = new EngineeringStationProjection(true, List.of(), List.of(), 0)
                .withDampers(many);
        assertEquals(EngineeringStationProjection.MAX_DAMPERS, shown.dampers().size());
        assertThrows(IllegalArgumentException.class,
                () -> new EngineeringStationProjection(false, List.of(), List.of(), 0, many.subList(0, 1)));
    }
}
