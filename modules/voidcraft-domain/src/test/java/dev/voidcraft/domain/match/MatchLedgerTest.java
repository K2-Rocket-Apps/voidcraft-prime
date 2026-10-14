package dev.voidcraft.domain.match;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.combat.*;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.*;
import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.*;
import dev.voidcraft.model.ship.*;
import dev.voidcraft.model.space.*;
import dev.voidcraft.model.time.TickStamp;
import java.util.*;
import org.junit.jupiter.api.Test;

class MatchLedgerTest {
    private static final ShipKey BLUE = new ShipKey(1);
    private static final ShipKey RED = new ShipKey(2);
    private static final ActorKey ALICE = new ActorKey(11);
    private static final ActorKey BOB = new ActorKey(12);
    private static final ActorKey NPC = new ActorKey(13);

    private MatchLedger rig() {
        MatchLedger ledger = new MatchLedger();
        ledger.begin(UUID.randomUUID(), List.of(), 0);
        ledger.watchShip(BLUE, "Blue", 0);
        ledger.watchShip(RED, "Red", 1);
        ledger.registerActor(ALICE, Optional.of(UUID.randomUUID()), "Alice", false, BLUE);
        ledger.registerActor(BOB, Optional.of(UUID.randomUUID()), "Bob", false, RED);
        ledger.registerActor(NPC, Optional.empty(), "Lt. Vance (AI)", true, BLUE);
        ledger.live(10);
        return ledger;
    }

    @Test
    void committedDamageConservesExactShipActorAndSideEnergy() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "alice", 100, 30, 40, 20));
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "npc", 101, 7, 9, 0));
        var result = ledger.snapshot("fleet", "DRAW", "timer", -1, 110,
                new MatchResults.Timings(10, 100, 0), emptyTicks());
        assertEquals(37, result.ships().get(0).totals().shieldDealt());
        assertEquals(49, result.ships().get(0).totals().hullDealt());
        assertEquals(37, result.ships().get(1).totals().shieldTaken());
        assertEquals(49, result.ships().get(1).totals().hullTaken());
        assertEquals(40, result.actors().get(0).totals().hullDealt());
        assertEquals(9, result.actors().get(2).totals().hullDealt());
        assertEquals(49, result.sides().get(0).totals().hullDealt());
        ledger.clear();
        assertEquals(0, ledger.actorCount());
        assertEquals(49, result.ships().get(1).totals().hullTaken(), "snapshot is owned, not a mutable view");
    }

    @Test
    void firstKillSixtySecondAssistRepeatedDisableAndDestructionAreDistinct() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "assist", 100, 1, 1, 0));
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "kill", 1_300, 0, 10, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "kill", 1_300, EquipmentLoss.DESTROYED));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.MISSION_KILLED, ShipCombatStatus.OPERATIONAL,
                "", 1_301, EquipmentLoss.DESTROYED));
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "again", 1_302, 0, 3, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "again", 1_302, EquipmentLoss.DESTROYED));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.MISSION_KILLED, ShipCombatStatus.DESTROYED,
                "again", 1_303, EquipmentLoss.DESTROYED, 1_302));
        var totals = ledger.resultTotals(ALICE);
        assertEquals(1, totals.kills());
        assertEquals(1, ledger.resultTotals(NPC).assists());
        assertEquals(0, ledger.resultTotals(NPC).kills());
        assertEquals(1, ledger.resultTotals(ALICE).disables());
        assertEquals(1, ledger.resultTotals(NPC).disables());
        assertEquals(1, ledger.resultTotals(NPC).destructions());
    }

    @Test
    void refusedFriendlyAndUnrelatedPowerFailuresEarnNoKill() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(BOB, RED, RED, "friendly", 100, 0, 10, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "friendly", 100, EquipmentLoss.DESTROYED));
        assertEquals(0, ledger.resultTotals(BOB).kills());
        ledger.onCombatStatusChanged(change(ShipCombatStatus.MISSION_KILLED, ShipCombatStatus.OPERATIONAL,
                "", 101, EquipmentLoss.DESTROYED));
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "unrelated", 102, 8, 0, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "unrelated", 103, EquipmentLoss.UNPOWERED));
        assertEquals(0, ledger.resultTotals(ALICE).kills());
        var accepted = hit(ALICE, BLUE, RED, "refused", 104, 0, 50, 0);
        ledger.onDamageOutcome(new DamageOutcome(accepted.queued(), Optional.empty(), Optional.empty(),
                Optional.of(DamageFaultCode.PROTECTED), new TickStamp(104)));
        assertEquals(0, ledger.resultTotals(ALICE).hullDealt());
    }

    @Test
    void expiredAssistAndFrozenEventsAreNotCounted() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "old", 99, 1, 1, 0));
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "kill", 1_300, 0, 10, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "kill", 1_300, EquipmentLoss.DESTROYED));
        assertEquals(0, ledger.resultTotals(NPC).assists());
        ledger.freeze(1_301);
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "late", 1_302, 0, 90, 0));
        assertEquals(10, ledger.resultTotals(ALICE).hullDealt());
    }

    @Test
    void actorLivesAreAccumulatedAcrossDeathAndRespawn() {
        MatchLedger ledger = rig();
        ledger.alive(ALICE, false, 50);
        ledger.alive(ALICE, true, 70);
        ledger.freeze(100);
        assertEquals(70, ledger.resultTotals(ALICE).aliveTicks());
    }

    @Test
    void roleHandoverAndMultipleTargetsNeverDuplicateAWeaponHit() {
        MatchLedger ledger = rig();
        var station = new dev.voidcraft.model.station.StationId(1);
        var human = new dev.voidcraft.model.station.ControlLease(1, BLUE, station,
                dev.voidcraft.model.station.StationRoles.HELM, new dev.voidcraft.model.station.SessionKey(1, 1),
                ALICE, dev.voidcraft.model.station.ControlSharing.EXCLUSIVE, 10, 200);
        var ai = new dev.voidcraft.model.station.ControlLease(2, BLUE, station,
                dev.voidcraft.model.station.StationRoles.HELM, new dev.voidcraft.model.station.SessionKey(2, 1),
                NPC, dev.voidcraft.model.station.ControlSharing.EXCLUSIVE, 50, 200);
        var ship = new ShipHandle(BLUE, ShipEpoch.INITIAL);
        ledger.onLeaseGranted(human, ship, new TickStamp(10));
        ledger.onLeaseEnded(human, dev.voidcraft.model.station.LeaseEndReason.RELEASED, ship, new TickStamp(50));
        ledger.onLeaseGranted(ai, ship, new TickStamp(50));
        var provenance = DamageProvenance.automation(ALICE, BLUE);
        ledger.paidShot(provenance, MatchResults.Family.BEAM, "beam", 60);
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "beam", 61, 1, 1, 0));
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "beam", 62, 1, 1, 0));
        var result = ledger.snapshot("fleet", "DRAW", "timer", -1, 100,
                new MatchResults.Timings(10, 90, 0), emptyTicks());
        assertEquals(40L, result.actors().get(0).roleTicks().get(MatchResults.Role.HELM));
        assertEquals(50L, result.actors().get(2).roleTicks().get(MatchResults.Role.HELM));
        var weapon = result.actors().get(0).totals().weapons().get(MatchResults.Family.BEAM.ordinal());
        assertEquals(1, weapon.shots());
        assertEquals(1, weapon.hits());
    }

    @Test
    void aReusedMountCauseCannotStealTheEarlierActorsKill() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "weapon:1", 100, 0, 10, 0));
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "weapon:1", 101, 5, 0, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "weapon:1", 102, EquipmentLoss.DESTROYED, 100));
        assertEquals(1, ledger.resultTotals(ALICE).kills());
        assertEquals(0, ledger.resultTotals(NPC).kills());
        assertEquals(1, ledger.resultTotals(NPC).assists());
    }

    @Test
    void earlierDestroyedWeaponDoesNotCreditLaterUnrelatedStarvation() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "old-gun", 100, 0, 10, 0));
        var old = change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED, "old-gun", 500,
                EquipmentLoss.DESTROYED, 100);
        var equipment = new ArrayList<>(old.after().cause().equipment());
        equipment.add(new LostEquipment(new ComponentKey(2), new ComponentTypeId("voidcraft", "beam_mount"),
                new BlockCell(1, 0, 0), CombatCapability.WEAPONS, EquipmentLoss.UNPOWERED, Optional.empty()));
        var cause = new CombatStatusCause(Set.of(CombatCapability.WEAPONS), Optional.empty(), -1, -1, equipment, 0);
        ledger.onCombatStatusChanged(new ShipCombatStatusChange(old.before(),
                new ShipCombatRecord(RED, ShipCombatStatus.MISSION_KILLED, 500, cause,
                        Set.of(CombatCapability.WEAPONS), 0, -1), 500));
        assertEquals(0, ledger.resultTotals(ALICE).kills());
        assertEquals(0, ledger.resultTotals(ALICE).disables());
    }

    static MatchResults.TickStats emptyTicks() {
        return new MatchResults.TickStats(0, 0, 0, 0, 0);
    }

    @Test
    void structuralDestructionUsesItsCommittedFinisherAfterDelayedRecount() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "disabled-gun", 100, 0, 10, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "disabled-gun", 100, EquipmentLoss.DESTROYED));
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "hull-finish", 110, 0, 50, 0));
        var old = change(ShipCombatStatus.MISSION_KILLED, ShipCombatStatus.DESTROYED,
                "disabled-gun", 140, EquipmentLoss.DESTROYED, 100);
        var structural = new CombatStatusCause(old.after().cause().lost(), Optional.of(DestructionKind.STRUCTURAL),
                100, 200, old.after().cause().equipment(), 0);
        var after = new ShipCombatRecord(RED, ShipCombatStatus.DESTROYED, 140, structural,
                old.after().fielded(), old.after().generatorsFielded(), 200);
        ledger.onCombatStatusChanged(new ShipCombatStatusChange(old.before(), after, 140,
                Optional.of(StrikeProvenance.of(Optional.of(BLUE), "hull-finish", 110))));
        assertEquals(1, ledger.resultTotals(ALICE).kills());
        assertEquals(0, ledger.resultTotals(ALICE).destructions());
        assertEquals(1, ledger.resultTotals(NPC).destructions());
        assertEquals(0, ledger.resultTotals(NPC).kills(), "destruction must not duplicate the official kill");
    }

    @Test
    void aLazyAiIdentityIsPublicCrewTextWithoutTheServerActorKey() {
        MatchLedger ledger = rig();
        ActorKey actor = new ActorKey(987654321);
        ledger.onDamageOutcome(hit(actor, BLUE, RED, "ai-shot", 20, 1, 1, 0));
        var lease = new dev.voidcraft.model.station.ControlLease(9, BLUE,
                new dev.voidcraft.model.station.StationId(1), dev.voidcraft.model.station.StationRoles.HELM,
                new dev.voidcraft.model.station.SessionKey(9, 1), actor,
                dev.voidcraft.model.station.ControlSharing.EXCLUSIVE, 21, 200);
        ledger.onLeaseGranted(lease, new ShipHandle(BLUE, ShipEpoch.INITIAL), new TickStamp(21));
        var result = ledger.snapshot("fleet", "DRAW", "timer", -1, 30,
                new MatchResults.Timings(10, 20, 0), emptyTicks());
        var row = result.actors().get(3);
        assertTrue(row.ai());
        assertFalse(row.name().contains("987654321"));
        assertTrue(row.name().toLowerCase(Locale.ROOT).contains("helm"));
        assertTrue(row.name().contains("Blue"));
    }

    @Test
    void coreDestructionIgnoresLaterUnrelatedWeaponDamage() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "generator", 100, 0, 10, 0));
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "weapon", 101, 0, 30, 0));
        var core = change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.DESTROYED,
                "generator", 102, EquipmentLoss.DESTROYED, 100);
        var gun = change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "weapon", 102, EquipmentLoss.DESTROYED, 101);
        var rows = new ArrayList<>(core.after().cause().equipment());
        rows.addAll(gun.after().cause().equipment());
        var cause = new CombatStatusCause(Set.of(CombatCapability.POWER, CombatCapability.WEAPONS),
                Optional.of(DestructionKind.CORE_LOSS), -1, -1, rows, 0);
        var after = new ShipCombatRecord(RED, ShipCombatStatus.DESTROYED, 102, cause,
                Set.of(CombatCapability.POWER, CombatCapability.WEAPONS), 1, -1);
        ledger.onCombatStatusChanged(new ShipCombatStatusChange(core.before(), after, 102));
        assertEquals(1, ledger.resultTotals(NPC).destructions());
        assertEquals(1, ledger.resultTotals(NPC).kills());
        assertEquals(0, ledger.resultTotals(ALICE).destructions());
    }

    @Test
    void combatAndCompletedRepairAwardsKeepHumansAndAiSeparate() {
        MatchLedger ledger = rig();
        ledger.onDamageOutcome(hit(BOB, RED, BLUE, "high-damage", 100, 0, 1_000, 0));
        ledger.onDamageOutcome(hit(NPC, BLUE, RED, "assist", 101, 2, 0, 0));
        ledger.onDamageOutcome(hit(ALICE, BLUE, RED, "kill", 102, 0, 1, 0));
        ledger.onCombatStatusChanged(change(ShipCombatStatus.OPERATIONAL, ShipCombatStatus.MISSION_KILLED,
                "kill", 102, EquipmentLoss.DESTROYED));
        BlockTypeId plate = new BlockTypeId("voidcraft", "hull_plating");
        RepairRecipe recipe = new RepairRecipe(RepairKind.HULL_SEAL,
                new RepairToolId("voidcraft", "hull_seal_kit"), new RepairMaterial(plate, 1), 1, plate);
        RepairTask task = new RepairTask(new RepairTaskId(1), new ShipHandle(RED, ShipEpoch.INITIAL),
                RepairKind.HULL_SEAL, new RepairTarget.Block(new BlockCell(0, 0, 0)), recipe, plate, "kill");
        ledger.repaired(new RepairActionKey(BOB, 1), task, new TickStamp(103));
        ledger.repaired(new RepairActionKey(BOB, 2), task, new TickStamp(104));
        RepairTask blue = new RepairTask(new RepairTaskId(2), new ShipHandle(BLUE, ShipEpoch.INITIAL),
                RepairKind.HULL_SEAL, task.target(), recipe, plate, "high-damage");
        ledger.repaired(new RepairActionKey(NPC, 1), blue, new TickStamp(105));
        var result = ledger.snapshot("fleet", "DRAW", "timer", -1, 110,
                new MatchResults.Timings(10, 100, 0), emptyTicks());
        assertEquals(Set.of(new MatchResults.Award("Human Combat MVP", 0),
                new MatchResults.Award("Human Engineering MVP", 1),
                new MatchResults.Award("AI Combat MVP", 2), new MatchResults.Award("AI Engineering MVP", 2)),
                Set.copyOf(result.awards()));
        assertEquals(2, result.ships().get(1).totals().repairs());
        assertEquals(1, result.sides().get(0).totals().repairs());
    }

    private DamageOutcome hit(ActorKey actor, ShipKey source, ShipKey target, String cause, long tick,
            int shield, int hull, int exit) {
        ShipHandle handle = new ShipHandle(target, ShipEpoch.INITIAL);
        int incoming = shield + hull + exit;
        DamageRequest request = new DamageRequest(handle, 1, new WorldPoint(0, 0, 0),
                new WorldPoint(0, 0, -1), Optional.of(new WorldVector(0, 0, 1)), incoming, 10,
                DamageKind.RAY, DamageIngress.LEGACY_EXTERNAL, 0, 1, cause, tick,
                Optional.of(DamageProvenance.automation(actor, source)));
        QueuedDamage queued = new QueuedDamage(tick, request, new ModelPoint(0, 0, 0),
                new ModelPoint(0, 0, -1), Optional.empty(), Optional.empty(), tick, 0);
        DamagePlan plan = new DamagePlan(2, handle, tick, tick, DamageKind.RAY, cause, List.of(), List.of(),
                new EnergyAccount(incoming, shield, 0, hull + exit, 0, hull, exit, 0),
                new SplitObservation(PartitionVerdict.INCONCLUSIVE, 0, 1), List.of(), List.of(), false);
        return new DamageOutcome(queued, Optional.of(plan), Optional.empty(), Optional.empty(), new TickStamp(tick));
    }

    private ShipCombatStatusChange change(ShipCombatStatus before, ShipCombatStatus after, String cause,
            long tick, EquipmentLoss loss) {
        return change(before, after, cause, tick, loss, tick);
    }

    private ShipCombatStatusChange change(ShipCombatStatus before, ShipCombatStatus after, String cause,
            long tick, EquipmentLoss loss, long strikeTick) {
        CombatStatusCause why = after == ShipCombatStatus.OPERATIONAL ? CombatStatusCause.NONE
                : new CombatStatusCause(Set.of(CombatCapability.WEAPONS),
                        after == ShipCombatStatus.DESTROYED ? Optional.of(DestructionKind.CORE_LOSS) : Optional.empty(),
                        -1, -1, List.of(new LostEquipment(new ComponentKey(1),
                                new ComponentTypeId("voidcraft", after == ShipCombatStatus.DESTROYED
                                        ? "power/generator" : "weapon/beam_mount"), new BlockCell(0, 0, 0),
                                after == ShipCombatStatus.DESTROYED ? CombatCapability.POWER
                                        : CombatCapability.WEAPONS, loss,
                                Optional.of(StrikeProvenance.of(Optional.of(BLUE), cause, strikeTick)))), 0);
        CombatStatusCause was = before == ShipCombatStatus.OPERATIONAL ? CombatStatusCause.NONE
                : new CombatStatusCause(Set.of(CombatCapability.WEAPONS), Optional.empty(), -1, -1, List.of(), 0);
        return new ShipCombatStatusChange(new ShipCombatRecord(RED, before, 0, was,
                Set.of(CombatCapability.WEAPONS), 0, -1),
                new ShipCombatRecord(RED, after, tick, why, Set.of(CombatCapability.WEAPONS), 0, -1), tick);
    }
}
