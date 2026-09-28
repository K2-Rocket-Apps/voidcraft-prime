package dev.voidcraft.model.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #272 (ADR-0071): banks are (family, sector), and a sector is a mount's dominant axis. */
class WeaponBankTest {

    @Test
    @DisplayName("a sector is the dominant ship-local axis, in ADR-0062's convention: bow +Z, port +X, dorsal +Y")
    void sectorsFollowTheShipsConvention() {
        assertEquals(BankSector.BOW, BankSector.of(new ModelVector(0, 0, 1)));
        assertEquals(BankSector.AFT, BankSector.of(new ModelVector(0, 0, -1)));
        assertEquals(BankSector.PORT, BankSector.of(new ModelVector(1, 0, 0)));
        assertEquals(BankSector.STARBOARD, BankSector.of(new ModelVector(-1, 0, 0)));
        assertEquals(BankSector.DORSAL, BankSector.of(new ModelVector(0, 1, 0)));
        assertEquals(BankSector.VENTRAL, BankSector.of(new ModelVector(0, -1, 0)));
        // Dominant, not exact: a mount angled mostly out of the port side is a port mount.
        assertEquals(BankSector.PORT, BankSector.of(new ModelVector(0.8, 0.3, -0.5)));
        assertEquals(BankSector.VENTRAL, BankSector.of(new ModelVector(0.1, -0.9, 0.2)));
    }

    @Test
    @DisplayName("every sector is exactly one shield face's outward axis, so the port bank is behind the port shields")
    void aSectorIsAShieldFace() {
        Set<ShieldRegion> faces = new HashSet<>();
        for (BankSector sector : BankSector.values()) {
            assertEquals(sector, BankSector.of(sector.axis()));
            assertEquals(sector.face().outwardAxis(), sector.axis());
            faces.add(sector.face());
        }
        assertEquals(Set.of(ShieldRegion.values()), faces);
    }

    @Test
    @DisplayName("a forward between two axes goes to the shields' own tie order: Z, then X, then Y, positive first")
    void tiesBreakLikeTheShields() {
        assertEquals(BankSector.BOW, BankSector.of(new ModelVector(1, 0, 1)));
        assertEquals(BankSector.AFT, BankSector.of(new ModelVector(-1, 1, -1)));
        assertEquals(BankSector.PORT, BankSector.of(new ModelVector(1, 1, 0)));
        assertEquals(BankSector.STARBOARD, BankSector.of(new ModelVector(-1, -1, 0)));
        assertThrows(IllegalArgumentException.class, () -> BankSector.of(ModelVector.ZERO));
    }

    @Test
    @DisplayName("there are 24 banks, each with a fixed index that round-trips")
    void bankIndexesRoundTrip() {
        assertEquals(24, WeaponBank.COUNT);
        List<WeaponBank> all = WeaponBank.all();
        assertEquals(24, all.size());
        for (int index = 0; index < WeaponBank.COUNT; index++) {
            assertEquals(index, all.get(index).index());
            assertEquals(all.get(index), WeaponBank.ofIndex(index));
        }
        assertEquals(new WeaponBank(BankFamily.PHASER, BankSector.BOW), WeaponBank.ofIndex(0));
        assertThrows(IllegalArgumentException.class, () -> WeaponBank.ofIndex(24));
        assertThrows(IllegalArgumentException.class, () -> WeaponBank.ofIndex(-1));
    }

    @Test
    @DisplayName("every energy-weapon kind has a family, and a family knows which numbering it is slotted in")
    void familiesMapKinds() {
        assertEquals(BankFamily.PHASER, BankFamily.of(WeaponKind.PHASER_ARRAY));
        assertEquals(BankFamily.BEAM, BankFamily.of(WeaponKind.BEAM));
        assertEquals(BankFamily.SPINAL, BankFamily.of(WeaponKind.SPINAL));
        for (WeaponKind kind : WeaponKind.values()) {
            assertEquals(FireMount.WEAPON, BankFamily.of(kind).mount());
        }
        assertEquals(FireMount.LAUNCHER, BankFamily.LAUNCHER.mount());
    }

    @Test
    @DisplayName("a salvo's rows stay in bank order, never count more hits than shots, and saturate at a byte")
    void salvoInvariants() {
        WeaponBank bowPhasers = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        SalvoResult.Bank row = SalvoResult.Bank.empty(bowPhasers).plus(SalvoCount.FIRED).plus(SalvoCount.HIT)
                .plus(SalvoCount.NOT_BEARING);
        assertEquals(1, row.count(SalvoCount.FIRED));
        assertEquals(1, row.count(SalvoCount.HIT));
        assertEquals(2, row.considered(), "a hit is a fired shot's outcome, not another mount");
        assertThrows(IllegalArgumentException.class, () -> SalvoResult.Bank.empty(bowPhasers).plus(SalvoCount.HIT));
        SalvoResult.Bank saturated = SalvoResult.Bank.empty(bowPhasers);
        for (int shot = 0; shot < 300; shot++) {
            saturated = saturated.plus(SalvoCount.COOLING);
        }
        assertEquals(SalvoResult.Bank.MAXIMUM_COUNT, saturated.count(SalvoCount.COOLING));
        WeaponBank aftTubes = new WeaponBank(BankFamily.LAUNCHER, BankSector.AFT);
        assertThrows(IllegalArgumentException.class, () -> new SalvoResult(1L, Optional.empty(), Optional.empty(),
                List.of(SalvoResult.Bank.empty(aftTubes), SalvoResult.Bank.empty(bowPhasers))));
        assertThrows(IllegalArgumentException.class, () -> new SalvoResult(1L, Optional.empty(),
                Optional.of(FireRefusal.NO_DESIGNATION), List.of(row)));
        SalvoResult salvo = new SalvoResult(9L, Optional.of(BankSelector.ALL_BEARING), Optional.empty(),
                List.of(row, SalvoResult.Bank.empty(aftTubes).plus(SalvoCount.RELOADING)));
        assertEquals(1, salvo.total(SalvoCount.FIRED));
        assertEquals(1, salvo.total(SalvoCount.RELOADING));
        assertTrue(salvo.bank(aftTubes).isPresent());
    }

    @Test
    @DisplayName("every refusal is counted under a gunner's word, and none is counted as a shot")
    void everyRefusalHasACounter() {
        for (FireRefusal refusal : FireRefusal.values()) {
            SalvoCount count = SalvoCount.of(refusal);
            assertTrue(count != SalvoCount.FIRED && count != SalvoCount.HIT, refusal.name());
        }
        assertEquals(SalvoCount.OWN_HULL, SalvoCount.of(FireRefusal.OWN_HULL_IN_LINE));
        assertEquals(SalvoCount.NOT_BEARING, SalvoCount.of(FireRefusal.NOT_BEARING));
        assertEquals(SalvoCount.COOLING, SalvoCount.of(FireRefusal.COOLDOWN));
        assertEquals(SalvoCount.RELOADING, SalvoCount.of(FireRefusal.MAGAZINE_EMPTY));
        assertEquals(SalvoCount.NO_POWER, SalvoCount.of(FireRefusal.NO_POWER));
    }
}
