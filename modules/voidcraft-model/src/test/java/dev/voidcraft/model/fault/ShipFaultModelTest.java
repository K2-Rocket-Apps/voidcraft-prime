package dev.voidcraft.model.fault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.RecordComponent;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipFaultModelTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(11), ShipEpoch.INITIAL);

    /**
     * The whole taxonomy, pinned by class.
     *
     * <p>ADR-0006 requires every code to name the operations that produce it, so a code nothing can
     * return is a placeholder — and a class with no code is a rule nothing obeys. Pinning the full
     * map means adding, deleting, or reclassifying a code is a deliberate edit to this list and
     * therefore a reviewed change, which is the same discipline ADR-0002 applies to a {@code permit}
     * line in its boundary rules. A reviewer found three codes here that no operation could ever
     * produce; this test is what stops the fourth.
     */
    private static final Map<FaultCode, FaultClass> DECLARED_TAXONOMY = Map.ofEntries(
            Map.entry(FaultCode.SHIP_NOT_LOADED, FaultClass.TRANSIENT),
            Map.entry(FaultCode.LIFECYCLE_BUSY, FaultClass.TRANSIENT),
            Map.entry(FaultCode.EPOCH_SUPERSEDED, FaultClass.TRANSIENT),
            Map.entry(FaultCode.PHYSICS_VIEW_UNAVAILABLE, FaultClass.TRANSIENT),
            Map.entry(FaultCode.REGION_NOT_RESIDENT, FaultClass.TRANSIENT),
            Map.entry(FaultCode.SHIP_UNKNOWN, FaultClass.DEGRADED),
            Map.entry(FaultCode.SHIP_QUARANTINED, FaultClass.DEGRADED),
            Map.entry(FaultCode.REQUEST_TOO_LARGE, FaultClass.DEGRADED),
            Map.entry(FaultCode.UNSUPPORTED_SHIP_SCALE, FaultClass.FATAL_FOR_SHIP),
            Map.entry(FaultCode.IDENTITY_COLLISION, FaultClass.FATAL_FOR_SHIP),
            Map.entry(FaultCode.ADAPTER_CONTRACT_BROKEN, FaultClass.FATAL_FOR_SHIP));

    @Test
    @DisplayName("the fault taxonomy is exactly the one ADR-0006 publishes, code by code")
    void taxonomyIsPinned() {
        Map<FaultCode, FaultClass> actual = Stream.of(FaultCode.values())
                .collect(Collectors.toUnmodifiableMap(code -> code, FaultCode::faultClass));
        assertEquals(DECLARED_TAXONOMY, actual);
    }

    @Test
    @DisplayName("no fault class is declared without a code that uses it")
    void noDeadFaultClass() {
        Set<FaultClass> used = Stream.of(FaultCode.values())
                .map(FaultCode::faultClass)
                .collect(Collectors.toUnmodifiableSet());
        assertEquals(EnumSet.allOf(FaultClass.class), EnumSet.copyOf(used));
    }

    @Test
    @DisplayName("only a transient fault is worth retrying, so a quarantine is not retried forever")
    void onlyTransientIsRetryable() {
        for (FaultCode code : FaultCode.values()) {
            assertEquals(code.faultClass() == FaultClass.TRANSIENT, code.faultClass().isRetryable(),
                    code.name());
        }
    }

    @Test
    @DisplayName("an available result carries its value and no fault")
    void availableResult() {
        ShipResult<String> result = ShipResult.of("kinematics");
        assertTrue(result.isAvailable());
        assertEquals(Optional.of("kinematics"), result.value());
        assertEquals(Optional.empty(), result.fault());
        assertEquals("kinematics", result.orElseThrow());
    }

    @Test
    @DisplayName("an unavailable result carries its fault and refuses to produce a value")
    void unavailableResult() {
        ShipResult<String> result = ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, SHIP));
        assertFalse(result.isAvailable());
        assertEquals(Optional.empty(), result.value());
        assertEquals(FaultCode.SHIP_NOT_LOADED, result.fault().orElseThrow().code());
        assertThrows(NoSuchElementException.class, result::orElseThrow);
    }

    @Test
    @DisplayName("mapping an unavailable result keeps the fault instead of inventing a value")
    void mappingPreservesFault() {
        ShipFault fault = ShipFault.of(FaultCode.EPOCH_SUPERSEDED, SHIP);
        ShipResult<Integer> mapped = ShipResult.<String>unavailable(fault).map(String::length);
        assertFalse(mapped.isAvailable());
        assertSame(fault, mapped.fault().orElseThrow());
    }

    @Test
    @DisplayName("mapping an available result applies the function")
    void mappingAppliesFunction() {
        assertEquals(Optional.of(4), ShipResult.of("kilo").map(String::length).value());
    }

    @Test
    @DisplayName("a fault about no particular ship is expressible without a fake handle")
    void shiplessFault() {
        ShipFault fault = ShipFault.of(FaultCode.SHIP_UNKNOWN);
        assertEquals(Optional.empty(), fault.ship());
        assertEquals(FaultClass.DEGRADED, fault.faultClass());
    }

    @Test
    @DisplayName("a fault reports the class of its own code rather than storing a second copy")
    void faultClassComesFromTheCode() {
        assertEquals(FaultClass.TRANSIENT, ShipFault.of(FaultCode.SHIP_NOT_LOADED, SHIP).faultClass());
        assertEquals(FaultClass.FATAL_FOR_SHIP, ShipFault.of(FaultCode.UNSUPPORTED_SHIP_SCALE, SHIP).faultClass());
    }

    @Test
    @DisplayName("a contract violation is not a fault, so it cannot be carried by a ShipResult")
    void contractViolationIsNotAFault() {
        assertFalse(ShipApiContractViolation.class.isAssignableFrom(ShipFault.class));
        assertTrue(RuntimeException.class.isAssignableFrom(ShipApiContractViolation.class),
                "a contract violation must be unchecked: there is no correct handling to write");
        assertThrows(ShipApiContractViolation.class, () -> {
            throw new ShipApiContractViolation("frame version did not advance");
        });
    }

    @Test
    @DisplayName("a fault carries no free-text field, so it is not an allocation channel")
    void faultIsFixedShape() {
        assertEquals(List.of("code", "ship"),
                Stream.of(ShipFault.class.getRecordComponents()).map(RecordComponent::getName).toList());
    }
}
