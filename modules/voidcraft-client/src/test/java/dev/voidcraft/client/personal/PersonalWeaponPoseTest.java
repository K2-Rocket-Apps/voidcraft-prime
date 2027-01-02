package dev.voidcraft.client.personal;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import org.junit.jupiter.api.Test;

class PersonalWeaponPoseTest {

    @Test
    void beamsScaleWithOutputAndStayBelowAShipArray() {
        WeaponTracerStyle array = WeaponTracerStyle.phaserDefaults();
        double previous = 0.0;
        for (PersonalFireSetting setting : new PersonalFireSetting[] {PersonalFireSetting.LOW,
                PersonalFireSetting.STANDARD, PersonalFireSetting.MAXIMUM}) {
            WeaponTracerStyle style = PersonalBeamStyles.of(PersonalWeaponFamily.RIFLE, setting);
            assertTrue(style.glowHalfWidthMetres() > previous, setting + " is wider than the setting below it");
            assertTrue(style.glowHalfWidthMetres() < array.glowHalfWidthMetres() / 2.0,
                    setting + " is a person's beam");
            previous = style.glowHalfWidthMetres();
        }
        assertTrue(PersonalBeamStyles.of(PersonalWeaponFamily.RIFLE, PersonalFireSetting.STANDARD)
                .glowHalfWidthMetres() > PersonalBeamStyles.of(PersonalWeaponFamily.PISTOL,
                        PersonalFireSetting.STANDARD).glowHalfWidthMetres());
    }
}
