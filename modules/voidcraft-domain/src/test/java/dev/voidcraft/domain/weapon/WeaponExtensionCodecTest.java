package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import org.junit.jupiter.api.Test;

class WeaponExtensionCodecTest {

    @Test
    void roundTripsThroughEncodeDecode() {
        WeaponExtensionCodec codec = new WeaponExtensionCodec(WeaponTypes.BEAM_MOUNT);
        WeaponExtension original = new WeaponExtension(
                WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, 250,
                new WeaponState(180, 42, 7, ThermalAlarmLevel.WARNING));
        byte[] encoded = codec.encode(original);
        WeaponExtension decoded = (WeaponExtension) codec.decode(encoded, codec.schemaVersion());
        assertEquals(original, decoded);
    }

    @Test
    void refusesUnknownSchemaVersion() {
        WeaponExtensionCodec codec = new WeaponExtensionCodec(WeaponTypes.BEAM_MOUNT);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0], 99));
    }

    @Test
    void constructorRejectsNonWeaponType() {
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponExtensionCodec(new ComponentTypeId("voidcraft", "not_a_weapon")));
    }
}
