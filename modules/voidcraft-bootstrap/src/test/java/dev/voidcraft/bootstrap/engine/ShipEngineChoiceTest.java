package dev.voidcraft.bootstrap.engine;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

final class ShipEngineChoiceTest {

    @Test
    void theSelectedEngineDoesNotNeedTheOtherEngineToRegister() {
        var selected = ShipEngines.choose(true);
        assertSame(selected, ShipEngines.choose(true));
        assertDoesNotThrow(selected::registerAttachments);
    }

    @Test
    void readOnlyNamedBlockMassTables() throws java.io.IOException {
        var engine = ShipEngines.choose(true);
        try (var stream = engine.blockMassTable("voidcraft_five_class")) {
            assertNotNull(stream);
        }
        assertNull(engine.blockMassTable("../voidcraft_five_class"));
    }

    @Test
    void oldBuildRetainsItsOwnBinding() {
        assertNotSame(ShipEngines.choose(true), ShipEngines.choose(false));
    }
}
