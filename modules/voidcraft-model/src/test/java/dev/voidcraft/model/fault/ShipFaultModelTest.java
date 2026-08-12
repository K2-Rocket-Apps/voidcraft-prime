package dev.voidcraft.model.fault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumSet;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipFaultModelTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(11), ShipEpoch.INITIAL);

    @Test
    @DisplayName("ADR-0002 D4 refuses an error kind with no declared class, so every code declares one")
    void everyCodeDeclaresAClass() {
        for (FaultCode code : FaultCode.values()) {
            assertTrue(EnumSet.allOf(FaultClass.class).contains(code.faultClass()), code.name());
        }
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
    @DisplayName("the fatal-for-ship set is exactly the one ADR-0006 publishes")
    void fatalSetIsPinned() {
        Set<FaultCode> fatal = Stream.of(FaultCode.values())
                .filter(code -> code.faultClass() == FaultClass.FATAL_FOR_SHIP)
                .collect(Collectors.toUnmodifiableSet());
        assertEquals(
                Set.of(FaultCode.UNSUPPORTED_SHIP_SCALE,
                        FaultCode.IDENTITY_COLLISION,
                        FaultCode.ADAPTER_CONTRACT_BROKEN),
                fatal);
    }

    @Test
    @DisplayName("a transient fault says it is worth retrying and a fatal one does not")
    void retryability() {
        assertTrue(FaultClass.TRANSIENT.isRetryable());
        assertFalse(FaultClass.DEGRADED.isRetryable());
        assertFalse(FaultClass.FATAL_FOR_SHIP.isRetryable());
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
        ShipFault fault = ShipFault.of(FaultCode.CAPABILITY_UNAVAILABLE);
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
    @DisplayName("a contract violation is thrown, not returned, because no caller can recover from it")
    void contractViolationIsAnException() {
        ShipApiContractViolation thrown = assertThrows(ShipApiContractViolation.class, () -> {
            throw new ShipApiContractViolation("kinematics read on the physics thread");
        });
        assertTrue(thrown.getMessage().contains("physics thread"));
    }
}
