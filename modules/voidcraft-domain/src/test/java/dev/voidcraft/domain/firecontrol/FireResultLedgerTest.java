package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.domain.projectile.ProjectileWorldDudEvent;
import dev.voidcraft.domain.station.BankFireObserver;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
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
    @DisplayName("a stage 5 to 9 refusal is answered in a gunner's words; a stage 10 answer is not repeated")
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
    @DisplayName("a world-block shot ends at terrain without waiting for ship damage or naming a ship")
    void worldBlockShotSettlesAtTerrain() {
        ledger.onWeaponFireCommand(SEAT, 3L, SHIP, new ComponentKey(9L), Optional.empty(), NOW);
        ledger.onShotResolved(shot(3L, WeaponShotObserver.End.WORLD_BLOCK));

        FireResult result = ledger.resultsOf(SEAT).get(0);
        assertEquals(FireOutcome.HIT_WORLD_BLOCK, result.outcome());
        assertEquals(dev.voidcraft.model.firecontrol.FireTargetRelation.NONE, result.relation());
        assertTrue(result.contact().isEmpty());
        assertEquals(0, ledger.pending());
    }

    @Test
    @DisplayName("an armed round at terrain settles as a world hit, while an unarmed round is a dud")
    void roundsAtTerrainHaveDistinctOutcomes() {
        DimensionKey dimension = new DimensionKey("minecraft", "overworld");
        WorldPoint impact = new WorldPoint(2, 3, 4);
        launchRound(4L, 40L);
        ledger.onImpact(new ProjectileImpactEvent(new ProjectileKey(40L), dimension, impact, NOW, true));
        assertEquals(FireOutcome.HIT_WORLD_BLOCK, ledger.resultsOf(SEAT).get(0).outcome());
        assertEquals(0, ledger.pending());

        launchRound(5L, 50L);
        ledger.onWorldDud(new ProjectileWorldDudEvent(new ProjectileKey(50L), dimension, impact, NOW));
        assertEquals(FireOutcome.DUD, ledger.resultsOf(SEAT).get(1).outcome());
        assertEquals(0, ledger.pending());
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

    @Test
    @DisplayName("Issue #272: an interlocked shot held at resolution is answered REFUSED OWN HULL IN LINE")
    void anInterlockedShotIsRefused() {
        ledger.onWeaponFireCommand(SEAT, 1L, SHIP, new ComponentKey(9L), Optional.empty(), NOW);
        ledger.onShotResolved(shot(1L, WeaponShotObserver.End.INTERLOCKED));
        ledger.onWeaponFireCommand(SEAT, 2L, SHIP, new ComponentKey(9L),
                Optional.of(new WeaponFault(WeaponFaultCode.OWN_HULL_IN_LINE, "OWN_HULL")), NOW);
        List<FireResult> results = ledger.resultsOf(SEAT);
        assertEquals(Optional.of(FireRefusal.OWN_HULL_IN_LINE), results.get(0).refusal());
        assertEquals(Optional.of(FireRefusal.OWN_HULL_IN_LINE), results.get(1).refusal());
    }

    @Test
    @DisplayName("Issue #272: a bank fire is one salvo counted per bank, and never floods the four-result history")
    void aBankFireIsOneSalvo() {
        WeaponBank bowPhasers = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        WeaponBank portPhasers = new WeaponBank(BankFamily.PHASER, BankSector.PORT);
        ledger.onBankFirePlanned(SEAT, 7L, SHIP, BankSelector.ALL_BEARING, List.of(
                new BankFireObserver.Planned(new ComponentKey(20L), FireMount.WEAPON, portPhasers,
                        FireRefusal.NOT_BEARING),
                new BankFireObserver.Planned(new ComponentKey(21L), FireMount.WEAPON, bowPhasers,
                        FireRefusal.OWN_HULL_IN_LINE)), NOW);
        for (long mount = 10L; mount < 16L; mount++) {
            ledger.onBankWeaponShot(SEAT, 7L, SHIP, new ComponentKey(mount), bowPhasers, Optional.empty(), NOW);
        }
        ledger.onBankWeaponShot(SEAT, 7L, SHIP, new ComponentKey(16L), bowPhasers,
                Optional.of(new WeaponFault(WeaponFaultCode.ON_COOLDOWN, "")), NOW);
        // Each shot is correlated by its own mount, though all six share one command sequence.
        ledger.onShotResolved(shotFrom(10L, 7L, WeaponShotObserver.End.MISS));
        ledger.onShotResolved(shotFrom(11L, 7L, WeaponShotObserver.End.INTERLOCKED));

        SalvoResult salvo = ledger.salvoOf(SEAT).orElseThrow();
        assertEquals(7L, salvo.sequence());
        assertEquals(Optional.of(BankSelector.ALL_BEARING), salvo.selector());
        SalvoResult.Bank bow = salvo.bank(bowPhasers).orElseThrow();
        assertEquals(5, bow.count(SalvoCount.FIRED), "six fired, one then held by the resolution-time interlock");
        assertEquals(2, bow.count(SalvoCount.OWN_HULL));
        assertEquals(1, bow.count(SalvoCount.COOLING));
        assertEquals(1, salvo.bank(portPhasers).orElseThrow().count(SalvoCount.NOT_BEARING));
        assertTrue(ledger.resultsOf(SEAT).isEmpty(), "no single-press result was pushed off the history");
        assertEquals(4, ledger.pending(), "four shots are still in flight to P7");
    }

    @Test
    @DisplayName("Issue #272: a bank fire the drain refused before planning is a salvo refused as a whole")
    void aRefusedBankFire() {
        ledger.observeDrain(List.of(new CommandAcknowledgement(SEAT, 3L, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE,
                CommandStatus.REJECTED, Optional.of(StationFaultCode.NO_CONTROL_LEASE), NOW.tick(), 0L)), NOW);
        SalvoResult salvo = ledger.salvoOf(SEAT).orElseThrow();
        assertEquals(Optional.of(FireRefusal.NOT_AT_CONSOLE), salvo.refused());
        assertTrue(salvo.banks().isEmpty());

        // A planned salvo keeps its counts whatever the drain then says about the whole command.
        ledger.onBankFirePlanned(SEAT, 4L, SHIP, BankSelector.ALL_BEARING, List.of(new BankFireObserver.Planned(
                new ComponentKey(1L), FireMount.WEAPON, new WeaponBank(BankFamily.BEAM, BankSector.AFT),
                FireRefusal.NO_DESIGNATION)), NOW);
        ledger.observeDrain(List.of(new CommandAcknowledgement(SEAT, 4L, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE,
                CommandStatus.REJECTED, Optional.of(StationFaultCode.COMPONENT_UNAVAILABLE), NOW.tick(), 0L)), NOW);
        assertEquals(1, ledger.salvoOf(SEAT).orElseThrow().total(SalvoCount.NO_TARGET));
        assertTrue(ledger.salvoOf(SEAT).orElseThrow().refused().isEmpty());
    }

    @Test
    @DisplayName("a flak shot is a round in flight; an airburst that met nothing, or a ground burst, settles it")
    void flakShotsSettleFromTheirBurst() {
        DimensionKey dimension = new DimensionKey("minecraft", "overworld");
        ComponentKey mount = new ComponentKey(9L);
        Optional<DamageProvenance> seat = Optional.of(DamageProvenance.station(new ActorKey(1L), SHIP, SEAT));
        ledger.onWeaponFireCommand(SEAT, 7L, SHIP, mount, Optional.empty(), NOW);
        ledger.onFlakShot(new dev.voidcraft.domain.projectile.FlakShotEvent(new ProjectileKey(70L), SHIP, mount,
                dev.voidcraft.model.component.ComponentGrade.STANDARD, dimension, new WorldPoint(0, 0, 0),
                new WorldVector(1, 0, 0), 100, 0, false, NOW, 7L, seat));
        assertEquals(FireOutcome.LAUNCHED, ledger.resultsOf(SEAT).get(0).outcome());
        ledger.onMiss(new dev.voidcraft.domain.projectile.ProjectileMissEvent(new ProjectileKey(70L), dimension,
                new WorldPoint(9, 0, 0), NOW));
        assertEquals(FireOutcome.EXPIRED, ledger.resultsOf(SEAT).get(0).outcome(), "an airburst that met nothing");

        ledger.onWeaponFireCommand(SEAT, 8L, SHIP, mount, Optional.empty(), NOW);
        ledger.onFlakShot(new dev.voidcraft.domain.projectile.FlakShotEvent(new ProjectileKey(80L), SHIP, mount,
                dev.voidcraft.model.component.ComponentGrade.STANDARD, dimension, new WorldPoint(0, 0, 0),
                new WorldVector(1, 0, 0), 100, 0, false, NOW, 8L, seat));
        ledger.onImpact(new ProjectileImpactEvent(new ProjectileKey(80L), dimension, new WorldPoint(9, 0, 0), NOW,
                true));
        assertEquals(FireOutcome.HIT_WORLD_BLOCK, ledger.resultsOf(SEAT).get(1).outcome());
        assertEquals(0, ledger.pending());
    }

    @Test
    void collisionSecondaryCannotConsumeAGunnerResultWithTheSameTargetSequence() {
        var target = new ShipHandle(new ShipKey(4), ShipEpoch.INITIAL);
        var point = WorldPoint.ORIGIN;
        var position = ModelPoint.ORIGIN;
        var gunner = Optional.of(DamageProvenance.station(new ActorKey(1), SHIP, SEAT));
        var beam = new DamageRequest(target, 1, point, point, Optional.empty(), 10, 10, DamageKind.RAY,
                DamageIngress.PRIMARY, 0, 1, "weapon:shot", 1, gunner);
        var shot = new QueuedDamage(1, beam, position, position, Optional.empty(), Optional.empty(), 100, 0);
        ledger.onShotResolved(new WeaponShotObserver.Shot(SHIP, new ComponentKey(9), 1, gunner,
                WeaponShotObserver.End.FOREIGN_HULL, Optional.of(target.ship()), Optional.of(DamageResult.of(shot)),
                Optional.empty(), Optional.empty(), 128, NOW));
        assertEquals(FireOutcome.FIRED, ledger.resultsOf(SEAT).get(0).outcome());

        var source = ContactSource.terrain(new DimensionKey("minecraft", "overworld"), position.containingCell());
        var reactive = new DamageRequest(target, 1, point, point, Optional.empty(), 40, 10, DamageKind.SECONDARY_BLAST,
                DamageIngress.INTERNAL_SECONDARY, 1, 0, "collision:ce-1-1:1:secondary", 1,
                Optional.of(DamageProvenance.collision(source)));
        var secondary = new QueuedDamage(2, reactive, position, position, Optional.empty(),
                Optional.of(position.containingCell()), 100, 0);
        ledger.onDamageOutcome(refusedDamage(secondary));
        assertEquals(1, ledger.pending());
        assertEquals(FireOutcome.FIRED, ledger.resultsOf(SEAT).get(0).outcome());

        ledger.onDamageOutcome(refusedDamage(shot));
        assertEquals(0, ledger.pending());
        assertEquals(FireOutcome.NOT_AUTHORISED, ledger.resultsOf(SEAT).get(0).outcome());
    }

    private static DamageOutcome refusedDamage(QueuedDamage queued) {
        return new DamageOutcome(queued, Optional.empty(), Optional.empty(), Optional.of(DamageFaultCode.PROTECTED),
                NOW);
    }

    private static WeaponShotObserver.Shot shotFrom(long mount, long sequence, WeaponShotObserver.End end) {
        return new WeaponShotObserver.Shot(SHIP, new ComponentKey(mount), sequence,
                Optional.of(DamageProvenance.station(new ActorKey(1L), SHIP, SEAT)), end, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), 128, NOW);
    }

    private void launchRound(long sequence, long projectileKey) {
        ComponentKey launcher = new ComponentKey(7L);
        ledger.onLaunchCommand(SEAT, sequence, SHIP, launcher, Optional.empty(), Optional.empty(), NOW);
        ProjectileState round = new ProjectileState(new ProjectileKey(projectileKey), SHIP, launcher,
                ProjectileTuning.missileDefaults(), Optional.empty(), new WorldPoint(0, 0, 0),
                new WorldVector(1, 0, 0), 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT, NOW, sequence,
                Optional.of(DamageProvenance.station(new ActorKey(1L), SHIP, SEAT)));
        ledger.launched(List.of(ProjectileRegistryResult.of(round)), NOW);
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
