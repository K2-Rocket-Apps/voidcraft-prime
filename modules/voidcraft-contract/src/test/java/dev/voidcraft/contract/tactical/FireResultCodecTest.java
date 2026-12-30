package dev.voidcraft.contract.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FireResultCodecTest {

    private final FireResultCodec codec = new FireResultCodec();

    static FireResult shieldHit() {
        return new FireResult(41L, FireMount.WEAPON, 2, FireOutcome.HIT_SHIELD, Optional.empty(), 0,
                FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(7L)), Optional.of(ShieldRegion.AFT),
                250, true, 0, 0, 0, Optional.empty(), -1, -1, 128);
    }

    static FireResult miss() {
        return new FireResult(42L, FireMount.WEAPON, 1, FireOutcome.MISS, Optional.empty(), 0,
                FireTargetRelation.NONE, Optional.empty(), Optional.empty(), 0, false, 0, 0, 0,
                Optional.of(ShieldRegion.PORT), 37, 260, 128);
    }

    static FireResult hull() {
        return new FireResult(43L, FireMount.LAUNCHER, 1, FireOutcome.HIT_HULL, Optional.empty(), 0,
                FireTargetRelation.OTHER_CONTACT, Optional.of(new ContactToken(3L)), Optional.empty(), 0, false,
                4, 9, 2, Optional.empty(), -1, -1, 0);
    }

    @Test
    @DisplayName("every field of every outcome survives the wire, newest last")
    void roundTrips() {
        FireResultProjection projection = new FireResultProjection(List.of(
                FireResult.refused(1L << 62, FireMount.LAUNCHER, 1, FireRefusal.NO_DESIGNATION, 0),
                FireResult.refused(40L, FireMount.WEAPON, 1, FireRefusal.COOLDOWN, 3),
                shieldHit(), miss()));
        assertEquals(projection, codec.decode(codec.encode(projection)));
        FireResultProjection other = new FireResultProjection(List.of(hull(),
                FireResult.plain(44L, FireMount.WEAPON, 1, FireOutcome.HIT_WORLD_BLOCK,
                        FireTargetRelation.NONE, Optional.empty(), 128)));
        assertEquals(other, codec.decode(codec.encode(other)));
    }

    @Test
    @DisplayName("each result costs its documented fixed width, so a full projection is bounded")
    void widthIsFixed() {
        assertEquals(4 + 1 + 1, codec.encode(new FireResultProjection(List.of())).length);
        assertEquals(4 + 1 + 4 * FireResultCodec.RESULT_BYTES + 1, codec.encode(new FireResultProjection(
                List.of(shieldHit(), miss(), hull(), shieldHit()))).length);
        // The widest salvo a seat can be owed names all 24 banks: it stays a few hundred bytes.
        List<SalvoResult.Bank> rows = new ArrayList<>();
        for (WeaponBank bank : WeaponBank.all()) {
            rows.add(SalvoResult.Bank.empty(bank).plus(SalvoCount.FIRED));
        }
        SalvoResult widest = new SalvoResult(9L, Optional.of(BankSelector.ALL_BEARING), Optional.empty(), rows);
        assertThrows(IllegalArgumentException.class, () -> new FireResultProjection(
                List.of(shieldHit(), miss(), hull(), shieldHit()), Optional.of(widest), Optional.of(shieldHit())));
        int bytes = codec.encode(new FireResultProjection(List.of(shieldHit(), miss(), hull(), shieldHit()),
                Optional.of(widest))).length;
        assertEquals(4 + 1 + 4 * FireResultCodec.RESULT_BYTES + 1 + FireResultCodec.SALVO_HEADER_BYTES
                + WeaponBank.COUNT * FireResultCodec.SALVO_ROW_BYTES, bytes);
        assertTrue(bytes < 512, "the widest fire-result delivery stays under half a kilobyte: " + bytes);
    }

    @Test
    void aLateBankStrikeKeepsItsOwnContactWithoutReplacingAnySingleShots() {
        var history = List.of(miss(), hull(), miss(), hull());
        var bank = Optional.of(salvo(BankSelector.ALL_BEARING));
        var withHit = new FireResultProjection(history, bank, Optional.of(shieldHit()));
        byte[] bytes = codec.encode(withHit);
        assertEquals(withHit, codec.decode(bytes));
        assertEquals(history, codec.decode(bytes).results());
        assertEquals(codec.encode(new FireResultProjection(history, bank)).length
                + FireResultCodec.RESULT_BYTES, bytes.length);
        assertThrows(MalformedFireResultException.class, () -> codec.decode(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(IllegalArgumentException.class, () ->
                new FireResultProjection(history, bank, Optional.of(miss())));
        assertThrows(IllegalArgumentException.class, () ->
                new FireResultProjection(history, Optional.empty(), Optional.of(shieldHit())));
    }

    static SalvoResult salvo(BankSelector selector) {
        WeaponBank port = new WeaponBank(BankFamily.PHASER, BankSector.PORT);
        WeaponBank bow = new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW);
        SalvoResult.Bank phasers = SalvoResult.Bank.empty(port).plus(SalvoCount.FIRED).plus(SalvoCount.FIRED)
                .plus(SalvoCount.HIT).plus(SalvoCount.OWN_HULL).plus(SalvoCount.COOLING);
        SalvoResult.Bank tubes = SalvoResult.Bank.empty(bow).plus(SalvoCount.RELOADING).plus(SalvoCount.NOT_BEARING);
        List<SalvoResult.Bank> rows = port.index() < bow.index() ? List.of(phasers, tubes) : List.of(tubes, phasers);
        return new SalvoResult(77L, Optional.of(selector), Optional.empty(), rows);
    }

    @Test
    @DisplayName("a seat's last bank fire survives the wire under every selector, and a refused one too")
    void salvoRoundTrips() {
        List<BankSelector> selectors = List.of(
                BankSelector.ALL_BEARING,
                new BankSelector.Family(BankFamily.LAUNCHER),
                new BankSelector.Bank(new WeaponBank(BankFamily.SPINAL, BankSector.VENTRAL)),
                new BankSelector.Mount(FireMount.LAUNCHER, 16),
                new BankSelector.Mount(FireMount.WEAPON, 255));
        for (BankSelector selector : selectors) {
            FireResultProjection projection = new FireResultProjection(List.of(miss()), Optional.of(salvo(selector)));
            assertEquals(projection, codec.decode(codec.encode(projection)), selector.toString());
        }
        FireResultProjection refused = new FireResultProjection(List.of(), Optional.of(
                SalvoResult.refused(5L, Optional.empty(), FireRefusal.NOT_AT_CONSOLE)));
        assertEquals(refused, codec.decode(codec.encode(refused)));
        FireResultProjection noTarget = new FireResultProjection(List.of(), Optional.of(SalvoResult.refused(
                6L, Optional.of(BankSelector.ALL_BEARING), FireRefusal.NO_DESIGNATION)));
        assertEquals(noTarget, codec.decode(codec.encode(noTarget)));
    }

    @Test
    @DisplayName("a salvo with an unknown selector, an impossible count or banks out of order is refused")
    void malformedSalvoIsRefused() {
        byte[] good = codec.encode(new FireResultProjection(List.of(), Optional.of(salvo(BankSelector.ALL_BEARING))));
        int salvoAt = 4 + 1 + 1;
        byte[] kind = good.clone();
        kind[salvoAt + 8] = 9;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(kind));

        byte[] argument = good.clone();
        argument[salvoAt + 8 + 2] = 1;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(argument), "all-bearing takes none");

        byte[] rowCount = good.clone();
        rowCount[salvoAt + 12] = (byte) (WeaponBank.COUNT + 1);
        assertThrows(MalformedFireResultException.class, () -> codec.decode(rowCount));

        int firstRow = salvoAt + FireResultCodec.SALVO_HEADER_BYTES;
        byte[] order = good.clone();
        order[firstRow + FireResultCodec.SALVO_ROW_BYTES] = order[firstRow];
        assertThrows(MalformedFireResultException.class, () -> codec.decode(order), "duplicate bank");

        byte[] hits = good.clone();
        hits[firstRow + 1 + SalvoCount.HIT.ordinal()] = (byte) 200;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(hits), "more hits than shots");

        byte[] bankIndex = good.clone();
        bankIndex[firstRow] = (byte) WeaponBank.COUNT;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(bankIndex));

        byte[] flag = codec.encode(new FireResultProjection(List.of()));
        flag[flag.length - 1] = 2;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(flag));

        byte[] refusedWithRows = good.clone();
        refusedWithRows[salvoAt + 11] = (byte) (FireRefusal.NO_DESIGNATION.ordinal() + 1);
        assertThrows(MalformedFireResultException.class, () -> codec.decode(refusedWithRows),
                "a refused salvo considered no mount");
    }

    @Test
    @DisplayName("trailing bytes, an oversized count, an unknown ordinal and an impossible record are refused")
    void malformedInputIsRefused() {
        byte[] good = codec.encode(new FireResultProjection(List.of(shieldHit())));
        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(MalformedFireResultException.class, () -> codec.decode(trailing));

        byte[] count = good.clone();
        count[4] = 5;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(count));

        byte[] outcome = good.clone();
        outcome[4 + 1 + 8 + 2] = (byte) 99;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(outcome));

        // A HIT_SHIELD result whose face byte says "none" is a shield hit with no face: refused by
        // the record, not trusted by the console.
        byte[] faceless = good.clone();
        faceless[4 + 1 + 8 + 1 + 1 + 1 + 1 + 2 + 1 + 8] = 0;
        assertThrows(MalformedFireResultException.class, () -> codec.decode(faceless));

        // Version 1, which carried no salvo, is refused rather than guessed at; so is a truncated tail.
        assertThrows(MalformedFireResultException.class, () -> codec.decode(new byte[] {0, 0, 0, 1, 0}));
        assertThrows(MalformedFireResultException.class, () -> codec.decode(new byte[] {0, 0, 0, 2, 0}));
    }

    @Test
    @DisplayName("a result carries only the detail its outcome describes")
    void recordsRefuseDetailTheirOutcomeCannotHave() {
        assertThrows(IllegalArgumentException.class, () -> new FireResult(1L, FireMount.WEAPON, 1,
                FireOutcome.MISS, Optional.of(FireRefusal.COOLDOWN), 0, FireTargetRelation.NONE, Optional.empty(),
                Optional.empty(), 0, false, 0, 0, 0, Optional.empty(), -1, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new FireResult(1L, FireMount.WEAPON, 1,
                FireOutcome.MISS, Optional.empty(), 0, FireTargetRelation.NONE, Optional.empty(),
                Optional.of(ShieldRegion.AFT), 10, false, 0, 0, 0, Optional.empty(), -1, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new FireResult(1L, FireMount.WEAPON, 1,
                FireOutcome.HIT_SHIELD, Optional.empty(), 0, FireTargetRelation.DESIGNATED, Optional.empty(),
                Optional.of(ShieldRegion.AFT), 10, false, 0, 0, 0, Optional.empty(), -1, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new FireResultProjection(
                List.of(miss(), miss(), miss(), miss(), miss())));
    }
}
