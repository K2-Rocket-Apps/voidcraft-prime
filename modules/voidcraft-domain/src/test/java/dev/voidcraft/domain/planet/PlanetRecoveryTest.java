package dev.voidcraft.domain.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.planet.PlanetRecovery.Decision;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Ownership;
import dev.voidcraft.domain.planet.PlanetTransferPorts.OwnershipEvidence;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Usage;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PlanetRecoveryTest {
    private final Manifest manifest = PlanetTransferFixtures.manifest();
    private final ShipHandle currentFence = new ShipHandle(manifest.fenced().ship(), new ShipEpoch(20));
    private final TickStamp tick = new TickStamp(100);

    private OwnershipEvidence evidence(Ownership engine, Ownership stored, boolean complete) {
        return new OwnershipEvidence(manifest.request().id(), currentFence, manifest.request().adapterBinding(),
                engine, stored, tick.tick(), Map.of("components", 17L, "power", 11L),
                        true, true, complete, Usage.none());
    }

    @ParameterizedTest
    @EnumSource(value = Stage.class, mode = EnumSource.Mode.EXCLUDE, names = "QUARANTINED")
    void everyStageUsesIndependentEngineAndStorageEvidence(Stage stage) {
        Record record = new Record(manifest, stage, true, 0);
        assertEquals(Decision.SOURCE, PlanetRecovery.decide(record,
                evidence(Ownership.SOURCE, Ownership.SOURCE, true), currentFence, tick));
        assertEquals(Decision.DESTINATION, PlanetRecovery.decide(record,
                evidence(Ownership.DESTINATION, Ownership.DESTINATION, true), currentFence, tick));
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record,
                evidence(Ownership.SOURCE, Ownership.DESTINATION, true), currentFence, tick));
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record,
                evidence(Ownership.DESTINATION, Ownership.SOURCE, true), currentFence, tick));
    }

    @ParameterizedTest
    @EnumSource(value = Ownership.class, names = {"BOTH", "PARTIAL", "ABSENT"})
    void missingDuplicateOrPartialOwnershipNeverResumes(Ownership broken) {
        Record record = new Record(manifest, Stage.RECONCILING, true, 0);
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record,
                evidence(broken, Ownership.DESTINATION, true), currentFence, tick));
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record,
                evidence(Ownership.SOURCE, broken, true), currentFence, tick));
    }

    @Test
    void incompleteInspectionIsUnknownRatherThanProofOfAbsence() {
        Record record = new Record(manifest, Stage.RECONCILING, true, 0);
        assertEquals(Decision.WAIT, PlanetRecovery.decide(record,
                evidence(Ownership.UNKNOWN, Ownership.UNKNOWN, false), currentFence, tick));
        assertEquals(Decision.WAIT, PlanetRecovery.decide(record,
                evidence(Ownership.DESTINATION, Ownership.SOURCE, false), currentFence, tick));
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record,
                evidence(Ownership.UNKNOWN, Ownership.UNKNOWN, true), currentFence, tick));
    }

    @Test
    void aQuarantinedRecordCannotAutomaticallyReenterPlayEvenWhenNewEvidenceLooksClean() {
        Record record = new Record(manifest, Stage.QUARANTINED, true, 0);
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record,
                evidence(Ownership.SOURCE, Ownership.SOURCE, true), currentFence, tick));
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record,
                evidence(Ownership.DESTINATION, Ownership.DESTINATION, true), currentFence, tick));
    }

    @Test
    void aMatchingDimensionCannotStandInForCheckpointInventoryOrCrewProof() {
        Record record = new Record(manifest, Stage.TERMINAL, true, 0);
        OwnershipEvidence good = evidence(Ownership.DESTINATION, Ownership.DESTINATION, true);
        for (Map<String, Long> generations : java.util.List.of(Map.<String, Long>of(),
                Map.of("components", 16L, "power", 11L), Map.of("components", 17L, "power", 12L))) {
            OwnershipEvidence bad = new OwnershipEvidence(good.request(), good.handle(), good.adapterBinding(),
                    good.engine(), good.storage(), good.observedTick(), generations,
                            true, true, true, Usage.none());
            assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record, bad, currentFence, tick));
        }
        for (boolean cargo : new boolean[] {false, true}) {
            OwnershipEvidence bad = new OwnershipEvidence(good.request(), good.handle(), good.adapterBinding(),
                    good.engine(), good.storage(), good.observedTick(), good.checkpointGenerations(),
                    cargo, !cargo, true, Usage.none());
            assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record, bad, currentFence, tick));
        }
    }

    @Test
    void staleTickEpochOrDifferentIdentityDoesNotAuthorizeRecovery() {
        Record record = new Record(manifest, Stage.RECONCILING, true, 0);
        OwnershipEvidence good = evidence(Ownership.SOURCE, Ownership.SOURCE, true);
        for (ShipHandle wrong : java.util.List.of(manifest.fenced(),
                new ShipHandle(new ShipKey(99), currentFence.epoch()))) {
            OwnershipEvidence stale = new OwnershipEvidence(good.request(), wrong, good.adapterBinding(),
                    good.engine(), good.storage(), good.observedTick(), good.checkpointGenerations(),
                            true, true, true, Usage.none());
            assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record, stale, currentFence, tick));
        }
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record, good, currentFence, new TickStamp(101)));
        OwnershipEvidence other = new OwnershipEvidence(good.request(), good.handle(), "different-engine-binding",
                good.engine(), good.storage(), good.observedTick(), good.checkpointGenerations(),
                        true, true, true, Usage.none());
        assertEquals(Decision.QUARANTINE, PlanetRecovery.decide(record, other, currentFence, tick));
    }

    @Test
    void evidenceOwnsItsGenerationMap() {
        Map<String, Long> generations = new HashMap<>(Map.of("components", 17L, "power", 11L));
        OwnershipEvidence good = new OwnershipEvidence(manifest.request().id(), currentFence,
                manifest.request().adapterBinding(), Ownership.SOURCE, Ownership.SOURCE, 100,
                generations, true, true, true, Usage.none());
        generations.put("power", 999L);
        assertEquals(11, good.checkpointGenerations().get("power"));
        assertThrows(UnsupportedOperationException.class, () -> good.checkpointGenerations().clear());
    }
}
