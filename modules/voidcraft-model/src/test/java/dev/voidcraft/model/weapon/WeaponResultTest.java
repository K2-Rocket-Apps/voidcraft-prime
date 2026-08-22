package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WeaponResultTest {

    @Test
    void availableCarriesValue() {
        WeaponResult<Integer> result = WeaponResult.available(7);
        assertTrue(result.isAvailable());
        assertEquals(7, result.orElseThrow());
        assertTrue(result.fault().isEmpty());
    }

    @Test
    void unavailableCarriesFaultAndThrowsOnOrElseThrow() {
        WeaponFault fault = new WeaponFault(WeaponFaultCode.ON_COOLDOWN, "2 ticks remaining");
        WeaponResult<Integer> result = WeaponResult.unavailable(fault);
        assertFalse(result.isAvailable());
        assertEquals(fault, result.fault().orElseThrow());
        assertThrows(IllegalStateException.class, result::orElseThrow);
    }
}
