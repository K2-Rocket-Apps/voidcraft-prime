package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentPersistBatch;
import dev.voidcraft.domain.component.ComponentShipPersist;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentRecordChunk;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerGraphPersistState;
import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.domain.ship.ShipCheckpointPort;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.combat.CombatStatusCheckpointCodec;
import dev.voidcraft.persistence.component.ComponentCheckpointCodec;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.power.PowerCheckpointCodec;
import dev.voidcraft.persistence.power.ReactorCheckpointCodec;
import dev.voidcraft.persistence.shield.ShieldCheckpointCodec;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class PlanetCheckpointBundleTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(5));
    private static final String BINDING = "test-adapter/700";

    @Test
    void ownedBundleValidatesEverySupportedParticipantOnWorkerWithoutCaptureOrWrites() {
        var mutable = new ArrayList<>(complete());
        var bundle = new PlanetCheckpointBundle.Bundle(HANDLE, BINDING, mutable);
        mutable.clear();
        var validator = validator();
        var result = CompletableFuture.supplyAsync(() -> validator.validate(bundle)).join();
        assertEquals(Fault.NONE, result.fault());
        assertEquals("", result.participant());
        assertEquals(7, bundle.checkpoints().size());
    }

    @Test
    void refusesMissingDuplicateAndUnknownParticipantsBeforeAnyRestoration() {
        var missing = new ArrayList<>(complete()); missing.remove(3);
        assertRefused(missing, Fault.CONFLICT, "power-alloc");
        var duplicate = new ArrayList<>(complete()); duplicate.add(duplicate.get(2));
        assertRefused(duplicate, Fault.CONFLICT, "power");
        var unknown = new ArrayList<>(complete());
        unknown.add(new Checkpoint("damage", 3, "damage/39", new Bytes(new byte[0])));
        assertRefused(unknown, Fault.UNRESOLVED, "damage");
    }

    @Test
    void combinedByteLimitIsCheckedBeforeAttemptingToDecodeEitherLargePayload() {
        var values = new ArrayList<>(complete());
        values.set(1, new Checkpoint("components", 3, "components/39", new Bytes(new byte[600_000])));
        values.set(2, new Checkpoint("power", 3, "power/39", new Bytes(new byte[600_000])));
        assertRefused(values, Fault.CAPACITY, "bundle");
    }

    @Test
    void rejectsWrongGenerationsAndOuterOrInnerOwners() {
        for (int index = 0; index < complete().size(); index++) {
            var values = new ArrayList<>(complete()); var value = values.get(index);
            values.set(index, new Checkpoint(value.participant(), 6, value.provenance(), value.payload()));
            assertRefused(values, Fault.CONFLICT, value.participant());
        }
        var values = new ArrayList<>(complete());
        var other = components(new ShipKey(40));
        values.set(1, new Checkpoint("components", 3, "components/39", other.payload()));
        assertRefused(values, Fault.CONFLICT, "components");
        values = new ArrayList<>(complete()); var value = values.get(4);
        values.set(4, new Checkpoint("shields", 3, "shields/40", value.payload()));
        assertRefused(values, Fault.CONFLICT, "shields");
    }

    @Test
    void identifiesCorruptionInTheLastParticipantAndDoesNotIgnoreItsUnsupportedSchema() {
        var values = new ArrayList<>(complete());
        values.set(6, new Checkpoint("reactor", 3, "reactor/39", new Bytes(new byte[] {1, 2, 3})));
        assertRefused(values, Fault.CONFLICT, "reactor");
        byte[] newer = complete().get(6).payload().copy();
        ByteBuffer.wrap(newer).putInt(8, 2);
        var crc = new CRC32(); crc.update(newer, 8, newer.length - 8);
        ByteBuffer.wrap(newer).putLong(crc.getValue());
        values.set(6, new Checkpoint("reactor", 3, "reactor/39", new Bytes(newer)));
        assertRefused(values, Fault.UNSUPPORTED_SCHEMA, "reactor");
    }

    @Test
    void sessionScopedNetworkCountersAreRefusedEvenWhenEveryPayloadIsReadable() {
        var values = new ArrayList<>(complete());
        values.set(6, new ReactorCheckpointCodec().encode(
                new ReactorPersistState(SHIP, Map.of(), Map.of(), Map.of(7L, 2)), 3));
        assertRefused(values, Fault.UNRESOLVED, "reactor");
    }

    @Test
    void identityValidationCannotBeSkippedOrUsedToClaimLiveOwnership() {
        var values = new ArrayList<>(complete());
        values.set(0, new Checkpoint("identity", 3, BINDING, new Bytes(new byte[] {2})));
        assertRefused(values, Fault.CONFLICT, "identity");
        var validator = validator();
        var result = validator.validate(new PlanetCheckpointBundle.Bundle(HANDLE, "wrong-binding", complete()));
        assertEquals(Fault.CONFLICT, result.fault());
        assertEquals("identity", result.participant());
    }

    @Test
    void readableComponentsMustAlsoHaveRegisteredTypesRequiredExtensionsAndSupportedGrades() {
        var catalog = ProbeTypes.catalog();
        var registry = new ComponentRegistry(catalog);
        var marker = registry.register(SHIP, ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.FIXTURE, new TickStamp(1)).orElseThrow();
        var missing = new ComponentRecord(marker.key(), SHIP, ProbeTypes.PROBE, marker.origin(), marker.placement(),
                marker.health(), marker.operatingState(), marker.revision(), Optional.empty(), marker.changedAt(),
                marker.lastCause());
        var grade = new ComponentRecord(marker.key(), SHIP, marker.typeId(), marker.origin(), marker.placement(),
                marker.health(), marker.operatingState(), marker.revision(), Optional.empty(), marker.changedAt(),
                marker.lastCause(), ComponentGrade.CAPITAL);
        for (var record : List.of(marker, missing, grade)) {
            var values = new ArrayList<>(complete());
            var bytes = new ComponentCheckpointCodec(new ComponentCodec(catalog)).encode(
                    new ComponentPersistBatch(0, true, 2, List.of(new ComponentShipPersist(SHIP, 0, false,
                            List.of(new ComponentRecordChunk(List.of(record)))))));
            values.set(1, new Checkpoint("components", 3, "components/39", bytes));
            var validator = validator(record == marker ? new ComponentTypeCatalog() : catalog);
            var result = validator.validate(new PlanetCheckpointBundle.Bundle(HANDLE, BINDING, values));
            assertEquals(Fault.CONFLICT, result.fault());
            assertEquals("components", result.participant());
        }
    }

    private static List<Checkpoint> complete() {
        var power = new PowerCheckpointCodec();
        return List.of(new Checkpoint("identity", 3, BINDING, new Bytes(new byte[] {1})), components(SHIP),
                power.graph(new PowerGraphPersistState(SHIP, new PowerGraphSnapshot(1, List.of(), List.of()), 1, 1), 3),
                power.allocation(new PowerAllocationPersistState(SHIP, Map.of(), Map.of()), 3),
                new ShieldCheckpointCodec().encode(ShieldBankSnapshot.charged(SHIP, 100), 3),
                new CombatStatusCheckpointCodec().encode(ShipCombatRecord.fresh(SHIP, 128), 3),
                new ReactorCheckpointCodec().encode(new ReactorPersistState(SHIP, Map.of(new PowerNodeId(1),
                        new ReactorState(ReactorMode.SCRAMMED, 0, -1, 870, 340, 700, 6, 0)),
                        Map.of(new PowerNodeId(1), 833), Map.of()), 3));
    }
    private static Checkpoint components(ShipKey ship) {
        return new Checkpoint("components", 3, "components/" + ship.value(),
                new ComponentCheckpointCodec(new ComponentCodec(new ComponentTypeCatalog())).encode(
                        new ComponentPersistBatch(0, true, 1,
                                List.of(new ComponentShipPersist(ship, 0, false, List.of())))));
    }
    private static void assertRefused(List<Checkpoint> values, Fault fault, String participant) {
        var result = validator().validate(new PlanetCheckpointBundle.Bundle(HANDLE, BINDING, values));
        assertEquals(fault, result.fault()); assertEquals(participant, result.participant());
    }
    private static PlanetCheckpointBundle validator() {
        return validator(new ComponentTypeCatalog());
    }
    private static PlanetCheckpointBundle validator(ComponentTypeCatalog catalog) {
        // The native identity wire schema has its own real adapter tests. Every gameplay payload here is real.
        var identity = new ShipCheckpointPort() {
            public Capture capture(Id id, ShipHandle handle, Optional<Checkpoint> retained) {
                throw new AssertionError("bundle validation tried to capture or write identity");
            }
            public void release(Id id, ShipHandle handle) { throw new AssertionError("validation released ownership"); }
            public Fault validateRetained(Checkpoint checkpoint, ShipHandle scope, String binding) {
                assertTrue(checkpoint.participant().equals("identity"));
                assertEquals(HANDLE, scope);
                return binding.equals(BINDING) && checkpoint.payload().equals(new Bytes(new byte[] {1}))
                        ? Fault.NONE : Fault.CONFLICT;
            }
        };
        return new PlanetCheckpointBundle(catalog, identity);
    }
}
