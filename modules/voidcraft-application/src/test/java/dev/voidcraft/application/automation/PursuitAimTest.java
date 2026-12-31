package dev.voidcraft.application.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SubsystemIdentity;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetGroup;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PursuitAimTest {
    private static final ShipKey HULL = new ShipKey(3L);
    private static final ShipKey OWN = new ShipKey(7L);
    private static final TickStamp TICK = new TickStamp(12L);
    private final KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
    private final DiscoveredSubsystems parts = new DiscoveredSubsystems(4);
    private final TargetSolutionService solutions =
            new TargetSolutionService(ledger, parts, TargetSolutionTuning.DEFAULT);
    private final PursuitAim.Transfer transfer = new PursuitAim.Transfer(parts, solutions);

    @Test
    void losingAddressabilityDoesNotConfirmAHullKill() {
        for (ShipLifecycleState state : ShipLifecycleState.values()) {
            assertEquals(state == ShipLifecycleState.RETIRED,
                    EngageAllAutomation.hullGone(Optional.of(state), true), state.name());
        }
        assertTrue(EngageAllAutomation.hullGone(Optional.empty(), true), "previously held, tombstone purged");
        assertTrue(!EngageAllAutomation.hullGone(Optional.empty(), false), "unknown order");
    }

    private ObserverKnowledge seat(long id, ShipKey target, int... keys) {
        ObserverContext observer = ObserverContext.seated(new ObserverId(id), new ActorKey(id), OWN,
                StationRoles.TACTICAL, 0L, StationPermissions.standard(), SharePolicy.CREW);
        ObserverKnowledge knowledge = ledger.register(observer);
        List<SubsystemIdentity> identities = new ArrayList<>();
        List<BelievedField> cells = new ArrayList<>();
        for (int key : keys) {
            identities.add(new SubsystemIdentity(identities.size(), new ComponentKey(key), new ComponentRevision(1),
                    SubsystemClass.WEAPON, new BlockCell(key, 0, 3), true, false));
            cells.add(new BelievedField(KnowledgeField.SUBSYSTEM_CELLS, new DisclosedValue.Vector(key, 0, 3, 1),
                    DisclosurePrecision.EXACT));
        }
        ledger.observe(observer.id(), Observation.genuine(target, ScanTier.DEEP, Confidence.FULL,
                new ContactEstimate(new WorldPoint(200, 0, 0), WorldVector.ZERO, 0, 0, 30),
                Provenance.OWN_SENSORS, cells, TICK));
        parts.record(observer.id(), target, identities, TICK);
        return knowledge;
    }

    private PursuitAim capture(ObserverKnowledge source, AimSpec aim) {
        ContactRecord contact = source.of(HULL).orElseThrow();
        return transfer.capture(source, TargetDesignation.of(contact.token(), aim, TICK), HULL, TICK).orElseThrow();
    }

    @Test
    void remapsByIdentityAfterThePressingSeatCloses() {
        ObserverKnowledge source = seat(1L, HULL, 77, 21);
        PursuitAim order = capture(source, new AimSpec.Subsystem(0));
        ledger.unregister(source.context().id());
        parts.forgetObserver(source.context().id());
        ObserverKnowledge receiver = seat(2L, HULL, 21, 77);
        assertEquals(Optional.of(new AimSpec.Subsystem(1)), transfer.resolve(order, receiver, HULL, TICK));
        assertTrue(transfer.resolve(order, seat(3L, HULL, 21), HULL, TICK).isEmpty());
        assertTrue(transfer.resolve(order, receiver, new ShipKey(42L), TICK).isEmpty());
    }

    @Test
    void mixedSalvoTransfersEveryPartOrHoldsFireAndDoesNotCopyTheMask() {
        ObserverKnowledge source = seat(1L, HULL, 77, 21, 57);
        int policy = AimSpec.Salvo.DESTROY | AimSpec.Salvo.SPREAD | TargetGroup.SENSORS.bit();
        PursuitAim order = capture(source, new AimSpec.Salvo(policy | 5));
        assertEquals(Optional.of(new AimSpec.Salvo(policy | 6)),
                transfer.resolve(order, seat(2L, HULL, 21, 57, 77), HULL, TICK));
        assertTrue(transfer.resolve(order, seat(3L, HULL, 21, 57), HULL, TICK).isEmpty());
    }

    @Test
    void anAreaKeepsItsMeaningAcrossDifferentTokens() {
        AimSpec aim = new AimSpec.Area(HullArea.BOW_LOWER);
        PursuitAim order = capture(seat(1L, HULL, 77), aim);
        assertEquals(Optional.of(aim), transfer.resolve(order, seat(2L, HULL, 21), HULL, TICK));
    }
}
