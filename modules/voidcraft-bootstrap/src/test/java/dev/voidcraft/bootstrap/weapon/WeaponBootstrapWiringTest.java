package dev.voidcraft.bootstrap.weapon;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import org.junit.jupiter.api.Test;

/**
 * Weapon mount types must register alongside every other component type
 * {@code VoidcraftBootstrap.startRuntime} already registers, without a duplicate-type conflict.
 */
class WeaponBootstrapWiringTest {

    @Test
    void weaponTypesRegisterAlongsideEveryOtherComponentTypeWithoutConflict() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        assertDoesNotThrow(() -> {
            catalog.register(ShieldEmitterTypes.emitterDescriptor());
            ThrusterTypes.registerInto(catalog);
            PowerTypes.registerInto(catalog);
            WeaponTypes.registerInto(catalog);
        });
        assertTrue(catalog.contains(WeaponTypes.BEAM_MOUNT));
        assertTrue(catalog.contains(WeaponTypes.SPINAL_MOUNT));
    }
}
