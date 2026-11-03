package dev.voidcraft.model.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class PersonalEnergyMathTest {

    private static final PersonalWeaponTuning PISTOL = PersonalWeaponTuning.pistol();
    private static final PersonalWeaponTuning RIFLE = PersonalWeaponTuning.rifle();

    @Test
    void aShotTakesExactlyItsEnergyFromTheCapacitor() {
        PersonalWeaponState fresh = PersonalWeaponState.factoryFresh(PISTOL, 100L);
        PersonalEnergyMath.Fire fire = PersonalEnergyMath.fire(fresh, PISTOL, 100L);
        assertTrue(fire.fired());
        assertEquals(6, fire.shot().orElseThrow().energyEu());
        assertEquals(fresh.capacitorMilli() - 6_000L, fire.next().capacitorMilli());
        assertEquals(fresh.cellMilli(), fire.next().cellMilli());
        assertEquals(8, fire.next().heat());
        assertEquals(108L, fire.next().cooldownUntilTick());
    }

    @Test
    void theNextShotWaitsForTheCycle() {
        PersonalWeaponState fresh = PersonalWeaponState.factoryFresh(PISTOL, 0L);
        PersonalWeaponState after = PersonalEnergyMath.fire(fresh, PISTOL, 0L).next();
        assertEquals(Optional.of(PersonalEnergyMath.Refusal.CYCLING),
                PersonalEnergyMath.fire(after, PISTOL, 7L).refusal());
        assertTrue(PersonalEnergyMath.fire(after, PISTOL, 8L).fired());
    }

    @Test
    void theCapacitorRefillsOnlyFromTheCellAndConservesEnergy() {
        PersonalWeaponState drained = new PersonalWeaponState(true, 50_000L, 0L, 0, false, 0L, 0L,
                PersonalFireSetting.STANDARD);
        PersonalWeaponState later = PersonalEnergyMath.advance(drained, PISTOL, 60L);
        // 2 EU a second for 3 seconds.
        assertEquals(6_000L, later.capacitorMilli());
        assertEquals(44_000L, later.cellMilli());
        assertEquals(50_000L, later.cellMilli() + later.capacitorMilli());
    }

    @Test
    void anEmptyCellRefillsNothing() {
        PersonalWeaponState empty = new PersonalWeaponState(true, 0L, 2_000L, 0, false, 0L, 0L,
                PersonalFireSetting.STANDARD);
        PersonalWeaponState later = PersonalEnergyMath.advance(empty, PISTOL, 10_000L);
        assertEquals(2_000L, later.capacitorMilli());
        assertEquals(Optional.of(PersonalEnergyMath.Refusal.DEPLETED),
                PersonalEnergyMath.fire(empty, PISTOL, 10_000L).refusal());
    }

    @Test
    void withNoCellTheCapacitorStillFiresWhatItHolds() {
        PersonalWeaponState noCell = new PersonalWeaponState(false, 0L, 7_000L, 0, false, 0L, 0L,
                PersonalFireSetting.STANDARD);
        PersonalEnergyMath.Fire first = PersonalEnergyMath.fire(noCell, PISTOL, 0L);
        assertTrue(first.fired());
        assertEquals(Optional.of(PersonalEnergyMath.Refusal.NO_CELL),
                PersonalEnergyMath.fire(first.next(), PISTOL, 100L).refusal());
    }

    @Test
    void aCellThatCanStillPayIsCharging() {
        PersonalWeaponState low = new PersonalWeaponState(true, 50_000L, 1_000L, 0, false, 0L, 0L,
                PersonalFireSetting.STANDARD);
        assertEquals(Optional.of(PersonalEnergyMath.Refusal.CHARGING),
                PersonalEnergyMath.fire(low, PISTOL, 0L).refusal());
    }

    @Test
    void heatTripsAndRecoversOnlyBelowTheRecoveryLine() {
        PersonalWeaponState hot = new PersonalWeaponState(true, 120_000L, 24_000L, 70, false, 0L, 0L,
                PersonalFireSetting.MAXIMUM);
        PersonalEnergyMath.Fire fire = PersonalEnergyMath.fire(hot, PISTOL, 0L);
        assertTrue(fire.fired());
        assertTrue(fire.next().tripped());
        assertEquals(Optional.of(PersonalEnergyMath.Refusal.OVERHEATED),
                PersonalEnergyMath.fire(fire.next(), PISTOL, 40L).refusal());
        // 88 heat cools 1 a tick to the recovery line of 30 at tick 58.
        assertTrue(PersonalEnergyMath.advance(fire.next(), PISTOL, 57L).tripped());
        assertFalse(PersonalEnergyMath.advance(fire.next(), PISTOL, 58L).tripped());
    }

    @Test
    void cuttingIsOfferedByTheRifleOnly() {
        PersonalWeaponState pistol = PersonalWeaponState.factoryFresh(PISTOL, 0L)
                .withSetting(PersonalFireSetting.CUTTING);
        assertEquals(Optional.of(PersonalEnergyMath.Refusal.SETTING_UNAVAILABLE),
                PersonalEnergyMath.fire(pistol, PISTOL, 0L).refusal());
        PersonalWeaponState rifle = PersonalWeaponState.factoryFresh(RIFLE, 0L)
                .withSetting(PersonalFireSetting.CUTTING);
        assertTrue(PersonalEnergyMath.fire(rifle, RIFLE, 0L).fired());
    }

    @Test
    void chargingACellIsCappedAndReportsWhatItTook() {
        PersonalWeaponState half = new PersonalWeaponState(true, 100_000L, 24_000L, 0, false, 0L, 0L,
                PersonalFireSetting.STANDARD);
        PersonalWeaponState charged = PersonalEnergyMath.chargeCell(half, PISTOL, 50_000L, 0L);
        assertEquals(120_000L, charged.cellMilli());
        assertEquals(20_000L, PersonalEnergyMath.accepted(half, charged));
    }

    @Test
    void aCellComesOutWithItsChargeAndGoesBackIn() {
        PersonalWeaponState fresh = PersonalWeaponState.factoryFresh(RIFLE, 0L);
        PersonalWeaponState out = PersonalEnergyMath.removeCell(fresh, RIFLE, 0L);
        assertFalse(out.cellInstalled());
        assertEquals(0L, out.cellMilli());
        assertThrows(IllegalStateException.class, () -> PersonalEnergyMath.insertCell(fresh, RIFLE, 1L, 0L));
        PersonalWeaponState in = PersonalEnergyMath.insertCell(out, RIFLE, 300_000L, 0L);
        assertEquals(300_000L, in.cellMilli());
    }

    @Test
    void aClockThatRunsBackwardsPassesNoTime() {
        PersonalWeaponState drained = new PersonalWeaponState(true, 50_000L, 0L, 40, false, 5_000L, 1_000L,
                PersonalFireSetting.STANDARD);
        PersonalWeaponState back = PersonalEnergyMath.advance(drained, PISTOL, 10L);
        assertEquals(0L, back.capacitorMilli());
        assertEquals(40, back.heat());
        assertEquals(10L, back.lastTick());
        assertTrue(back.cooldownUntilTick() <= 1_000L + 200L);
    }

    @Test
    void everySettingFitsTheCapacitorAndSettingsCycleWithinTheFamily() {
        for (PersonalWeaponTuning tuning : new PersonalWeaponTuning[] {PISTOL, RIFLE}) {
            for (PersonalFireSetting setting : tuning.settings()) {
                assertTrue(tuning.shot(setting).orElseThrow().energyEu() <= tuning.capacitorCapacityEu());
                assertTrue(tuning.settings().contains(tuning.cycle(setting, 1)));
            }
        }
        assertEquals(PersonalFireSetting.STUN, PISTOL.cycle(PersonalFireSetting.MAXIMUM, 1));
        assertEquals(PersonalFireSetting.CUTTING, RIFLE.cycle(PersonalFireSetting.STUN, -1));
    }

    @Test
    void handheldShotsStayFarBelowTheLightestShipMount() {
        for (PersonalWeaponTuning tuning : new PersonalWeaponTuning[] {PISTOL, RIFLE}) {
            for (PersonalFireSetting setting : tuning.settings()) {
                assertTrue(tuning.shot(setting).orElseThrow().energyEu()
                        < dev.voidcraft.model.weapon.WeaponTuning.lightPhaserArray().shotEnergyCost() / 4);
            }
        }
    }
}
