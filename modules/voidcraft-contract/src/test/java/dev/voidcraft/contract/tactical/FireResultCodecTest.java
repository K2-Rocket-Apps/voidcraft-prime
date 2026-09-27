package dev.voidcraft.contract.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.shield.ShieldRegion;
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
        FireResultProjection other = new FireResultProjection(List.of(hull()));
        assertEquals(other, codec.decode(codec.encode(other)));
    }

    @Test
    @DisplayName("each result costs its documented fixed width, so a full projection is bounded")
    void widthIsFixed() {
        assertEquals(4 + 1, codec.encode(new FireResultProjection(List.of())).length);
        assertEquals(4 + 1 + 4 * FireResultCodec.RESULT_BYTES, codec.encode(new FireResultProjection(
                List.of(shieldHit(), miss(), hull(), shieldHit()))).length);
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
