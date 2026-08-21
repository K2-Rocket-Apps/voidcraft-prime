package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PenetrationMathTest {

    private static final BlockTypeId AIR = BlockTypeId.AIR;
    private static final MaterialProfile THIN =
            new MaterialProfile(new MaterialId("voidcraft", "thin"), 1, 1, 0, AIR);
    private static final MaterialProfile THICK =
            new MaterialProfile(new MaterialId("voidcraft", "thick"), 8, 4, 10, AIR);
    private static final MaterialProfile PLATE =
            new MaterialProfile(new MaterialId("voidcraft", "plate"), 3, 2, 2, AIR);

    @Test
    @DisplayName("energy at or below armor class stops with no integrity loss")
    void bounceOnArmor() {
        CellStrike strike = PenetrationMath.strike(10, THICK);
        assertEquals(10, strike.incoming());
        assertEquals(10, strike.armorSpent());
        assertEquals(0, strike.toughnessSpent());
        assertEquals(0, strike.integrityRemoved());
        assertEquals(0, strike.leftover());
        assertFalse(strike.destroyed());
        assertEquals(strike.incoming(), strike.leftover() + strike.armorSpent() + strike.toughnessSpent());
    }

    @Test
    @DisplayName("a thin plate is destroyed and leftover continues")
    void thinDestroyedWithLeftover() {
        CellStrike strike = PenetrationMath.strike(5, THIN);
        assertTrue(strike.destroyed());
        assertEquals(1, strike.integrityRemoved());
        assertEquals(0, strike.armorSpent());
        assertEquals(1, strike.toughnessSpent());
        assertEquals(4, strike.leftover());
        assertEquals(5, strike.leftover() + strike.armorSpent() + strike.toughnessSpent());
    }

    @Test
    @DisplayName("a partial integrity hit records sub-integrity stopped energy and does not continue")
    void partialHitStops() {
        CellStrike strike = PenetrationMath.strike(5, PLATE);
        assertFalse(strike.destroyed());
        assertEquals(2, strike.armorSpent());
        assertEquals(1, strike.integrityRemoved());
        assertEquals(2, strike.toughnessSpent());
        assertEquals(1, strike.stopped());
        assertEquals(0, strike.leftover());
        assertEquals(5, strike.leftover() + strike.armorSpent()
                + strike.toughnessSpent() + strike.stopped());
    }

    @Test
    @DisplayName("exact destroy cost leaves no leftover")
    void exactDestroy() {
        assertEquals(8, PLATE.destroyCost());
        CellStrike strike = PenetrationMath.strike(8, PLATE);
        assertTrue(strike.destroyed());
        assertEquals(0, strike.leftover());
        assertEquals(3, strike.integrityRemoved());
    }

    @Test
    @DisplayName("negative incoming is refused")
    void negativeIncoming() {
        assertThrows(IllegalArgumentException.class, () -> PenetrationMath.strike(-1, THIN));
    }
}
