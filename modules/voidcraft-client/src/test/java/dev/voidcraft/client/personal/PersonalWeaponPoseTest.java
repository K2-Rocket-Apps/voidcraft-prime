package dev.voidcraft.client.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import org.junit.jupiter.api.Test;

class PersonalWeaponPoseTest {

    private static PersonalWeaponPose.Inputs at(PersonalWeaponFamily family, double sinceEquip, double aim,
            double sinceShot, double energy) {
        return new PersonalWeaponPose.Inputs(family, sinceEquip, aim, sinceShot, energy, 0.0, 0.0, 0.0, 0.0, 0.0,
                0.0, 1000.0, 1000.0, 0.0);
    }

    @Test
    void theWeaponRisesSmoothlyWhenDrawnAndRestsWhenUp() {
        double previous = PersonalWeaponPose.firstPerson(at(PersonalWeaponFamily.PISTOL, 0, 0, 1000, 0)).y();
        for (int tick = 1; tick <= 8; tick++) {
            double y = PersonalWeaponPose.firstPerson(at(PersonalWeaponFamily.PISTOL, tick, 0, 1000, 0)).y();
            assertTrue(y >= previous, "rising at tick " + tick);
            assertTrue(y - previous < 0.25, "no snap at tick " + tick);
            previous = y;
        }
        assertEquals(0.0, previous, 1.0e-9);
    }

    @Test
    void aimingBringsTheWeaponToTheCentreLine() {
        PersonalWeaponPose.Offset hip = PersonalWeaponPose.firstPerson(at(PersonalWeaponFamily.RIFLE, 100, 0, 1000, 0));
        PersonalWeaponPose.Offset aimed = PersonalWeaponPose.firstPerson(at(PersonalWeaponFamily.RIFLE, 100, 1, 1000,
                0));
        assertTrue(aimed.x() < hip.x() - 0.3, "aiming moves the weapon toward the centre");
        assertTrue(aimed.y() > hip.y(), "and up to the eye");
    }

    @Test
    void recoilScalesWithTheShotsEnergyAndSettles() {
        double weak = PersonalWeaponPose.firstPerson(at(PersonalWeaponFamily.PISTOL, 100, 0, 1, 3)).z();
        double strong = PersonalWeaponPose.firstPerson(at(PersonalWeaponFamily.PISTOL, 100, 0, 1, 12)).z();
        assertTrue(strong > weak, "a heavier shot kicks harder");
        assertEquals(0.0, PersonalWeaponPose.recoil(25), 0.0);
        assertEquals(0.0, PersonalWeaponPose.recoil(-1), 0.0);
    }

    @Test
    void aRifleIsHeldInBothHandsAndAPistolInOne() {
        PersonalWeaponPose.Arms rifle = PersonalWeaponPose.thirdPerson(at(PersonalWeaponFamily.RIFLE, 100, 0, 1000,
                0), 0.0, 0.0);
        PersonalWeaponPose.Arms pistol = PersonalWeaponPose.thirdPerson(at(PersonalWeaponFamily.PISTOL, 100, 0, 1000,
                0), 0.0, 0.0);
        assertTrue(rifle.leftX() < -0.5, "the support hand is up on the rifle");
        assertEquals(0.0, pistol.leftX(), 1.0e-9, "the free hand hangs at the hip");
        PersonalWeaponPose.Arms aimed = PersonalWeaponPose.thirdPerson(at(PersonalWeaponFamily.PISTOL, 100, 1, 1000,
                0), 0.0, 0.0);
        assertEquals(-Math.PI / 2.0, aimed.rightX(), 1.0e-6, "aimed down the look");
    }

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
