package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponFault;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FireResultLedgerTest {

    private static final ShipKey SHIP = new ShipKey(3L);
    private static final SessionKey SEAT = new SessionKey(11L, 1);
    private static final TickStamp NOW = new TickStamp(100L);

    private final FireResultLedger ledger = new FireResultLedger(
            new ComponentRegistry(new ComponentTypeCatalog()), SeatContacts.NONE, FireResultLedger.PowerProbe.NONE);

    @Test
    @DisplayName("a refusal at stages 5 to 9 is answered in a gunner's words; one stage 10 already answered is not repeated")
    void drainRefusalsAreAnsweredOnce() {
        ledger.onWeaponFireCommand(SEAT, 5L, SHIP, new ComponentKey(9L),
                Optional.of(new WeaponFault(WeaponFaultCode.OVERHEATED, "")), NOW);
        ledger.observeDrain(List.of(
                ack(5L, StationFaultCode.INSUFFICIENT_RESOURCE),
                ack(6L, StationFaultCode.NO_CONTROL_LEASE)), NOW);
        List<FireResult> results = ledger.resultsOf(SEAT);
        assertEquals(2, results.size(), results.toString());
        assertEquals(Optional.of(FireRefusal.OVERHEATED), results.get(0).refusal(),
                "the weapon system's own reason, not the pipeline's flattened one");
        assertEquals(Optional.of(FireRefusal.NOT_AT_CONSOLE), results.get(1).refusal());
    }

    @Test
    @DisplayName("an empty capacitor with no power reaching it says NO POWER, not NO CHARGE")
    void emptyCapacitorSaysWhetherPowerReachesIt() {
        FireResultLedger unfed = new FireResultLedger(new ComponentRegistry(new ComponentTypeCatalog()),
                SeatContacts.NONE, (ship, mount) -> true);
        unfed.onWeaponFireCommand(SEAT, 1L, SHIP, new ComponentKey(9L),
                Optional.of(new WeaponFault(WeaponFaultCode.INSUFFICIENT_CHARGE, "")), NOW);
        assertEquals(Optional.of(FireRefusal.NO_POWER), unfed.resultsOf(SEAT).get(0).refusal());
        ledger.onWeaponFireCommand(SEAT, 1L, SHIP, new ComponentKey(9L),
                Optional.of(new WeaponFault(WeaponFaultCode.INSUFFICIENT_CHARGE, "")), NOW);
        assertEquals(Optional.of(FireRefusal.NO_CHARGE), ledger.resultsOf(SEAT).get(0).refusal());
    }

    @Test
    @DisplayName("a shot P7 never resolves, and a hit the damage pipeline never answers, end UNRESOLVED")
    void overdueAnswersEndUnresolved() {
        ledger.onWeaponFireCommand(SEAT, 1L, SHIP, new ComponentKey(9L), Optional.empty(), NOW);
        assertTrue(ledger.resultsOf(SEAT).isEmpty(), "nothing is shown before the shot is resolved");
        ledger.endTick(new TickStamp(NOW.tick() + FireResultLedger.RESOLVE_TIMEOUT_TICKS + 1));
        assertEquals(FireOutcome.UNRESOLVED, ledger.resultsOf(SEAT).get(0).outcome());
        assertEquals(0, ledger.pending());
    }

    @Test
    @DisplayName("a lost shot, a miss and an own-hull hit with no submission are each answered")
    void shotEndsAreAnswered() {
        ledger.onWeaponFireCommand(SEAT, 1L, SHIP, new ComponentKey(9L), Optional.empty(), NOW);
        ledger.onShotResolved(shot(1L, WeaponShotObserver.End.MISS));
        ledger.onWeaponFireCommand(SEAT, 2L, SHIP, new ComponentKey(9L), Optional.empty(), NOW);
        ledger.onShotResolved(shot(2L, WeaponShotObserver.End.LOST));
        List<FireResult> results = ledger.resultsOf(SEAT);
        assertEquals(FireOutcome.MISS, results.get(0).outcome());
        assertEquals(FireOutcome.UNRESOLVED, results.get(1).outcome());
    }

    @Test
    @DisplayName("each seat keeps its newest four results, and a closed seat's history is forgotten")
    void boundedAndForgotten() {
        for (int press = 0; press < 10; press++) {
            ledger.pressRefused(SEAT, SHIP, FireMount.LAUNCHER, FireRefusal.NO_DESIGNATION, NOW);
        }
        assertEquals(FireResultLedger.RESULTS_PER_SEAT, ledger.resultsOf(SEAT).size());
        ledger.retainOnly(Set.of());
        assertTrue(ledger.resultsOf(SEAT).isEmpty());
    }

    @Test
    @DisplayName("a mount's facing is named by the shield face whose outward axis it is closest to")
    void facingFollowsTheShieldFaces() {
        assertEquals(ShieldRegion.FORWARD, FireResultLedger.facingOf(new ModelVector(0, 0, 1)));
        assertEquals(ShieldRegion.PORT, FireResultLedger.facingOf(new ModelVector(1, 0, 0)));
        assertEquals(ShieldRegion.AFT, FireResultLedger.facingOf(new ModelVector(0, 0, -1)));
    }

    private static WeaponShotObserver.Shot shot(long sequence, WeaponShotObserver.End end) {
        return new WeaponShotObserver.Shot(SHIP, new ComponentKey(9L), sequence,
                Optional.of(DamageProvenance.station(new ActorKey(1L), SHIP, SEAT)), end, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), 128, NOW);
    }

    private static CommandAcknowledgement ack(long sequence, StationFaultCode code) {
        return new CommandAcknowledgement(SEAT, sequence, StationCommandKinds.WEAPON_REQUEST_FIRE,
                CommandStatus.REJECTED, Optional.of(code), NOW.tick(), 0L);
    }
}
