package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import org.junit.jupiter.api.Test;

class WeaponTypesTest {

    @Test
    void catalogAcceptsBothMountTypesUnderOneCapability() {
        ComponentTypeCatalog catalog = WeaponTypes.catalog();
        assertTrue(catalog.contains(WeaponTypes.BEAM_MOUNT));
        assertTrue(catalog.contains(WeaponTypes.SPINAL_MOUNT));
        assertEquals(
                catalog.find(WeaponTypes.BEAM_MOUNT).orElseThrow().capabilities(),
                catalog.find(WeaponTypes.SPINAL_MOUNT).orElseThrow().capabilities());
        assertTrue(catalog.find(WeaponTypes.BEAM_MOUNT).orElseThrow().capabilities()
                .contains(WeaponTypes.WEAPON_MOUNT));
    }

    @Test
    void bothTypesRequireAnExtension() {
        ComponentTypeCatalog catalog = WeaponTypes.catalog();
        assertTrue(catalog.find(WeaponTypes.BEAM_MOUNT).orElseThrow().extensionRequired());
        assertTrue(catalog.find(WeaponTypes.SPINAL_MOUNT).orElseThrow().extensionRequired());
    }
}
