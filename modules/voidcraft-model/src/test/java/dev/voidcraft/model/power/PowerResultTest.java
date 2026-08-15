package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Power results carry a value or a named fault, and the fault-code set is pinned. */
class PowerResultTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7), ShipEpoch.INITIAL);
    private static final ComponentKey BREAKER = new ComponentKey(3L);

    /**
     * The whole engineering-command refusal taxonomy, pinned by class.
     *
     * <p>Same discipline {@code ShipFaultModelTest} applies to {@code FaultCode}: a code no
     * operation can return is a placeholder, so adding, deleting, or reclassifying one is a
     * deliberate edit to this list and therefore a reviewed change.
     */
    private static final Map<PowerFaultCode, FaultClass> DECLARED_TAXONOMY = Map.ofEntries(
            Map.entry(PowerFaultCode.UNAUTHORIZED_ORIGIN, FaultClass.DEGRADED),
            Map.entry(PowerFaultCode.RATE_LIMITED, FaultClass.TRANSIENT),
            Map.entry(PowerFaultCode.STALE_SEQUENCE, FaultClass.TRANSIENT),
            Map.entry(PowerFaultCode.SHIP_UNKNOWN, FaultClass.DEGRADED),
            Map.entry(PowerFaultCode.EPOCH_SUPERSEDED, FaultClass.TRANSIENT),
            Map.entry(PowerFaultCode.COMPONENT_UNKNOWN, FaultClass.DEGRADED),
            Map.entry(PowerFaultCode.NOT_A_BREAKER, FaultClass.DEGRADED),
            Map.entry(PowerFaultCode.NOT_A_CONSUMER, FaultClass.DEGRADED),
            Map.entry(PowerFaultCode.NOT_A_REACTOR, FaultClass.DEGRADED),
            Map.entry(PowerFaultCode.RESTART_BLOCKED, FaultClass.TRANSIENT),
            Map.entry(PowerFaultCode.FLUSH_UNAVAILABLE, FaultClass.TRANSIENT),
            Map.entry(PowerFaultCode.INVALID_TARGET, FaultClass.DEGRADED));

    @Test
    @DisplayName("the power fault taxonomy is pinned code by code, so no code is a placeholder")
    void taxonomyIsPinned() {
        Map<PowerFaultCode, FaultClass> actual = Stream.of(PowerFaultCode.values())
                .collect(Collectors.toUnmodifiableMap(code -> code, PowerFaultCode::faultClass));
        assertEquals(DECLARED_TAXONOMY, actual);
    }

    @Test
    @DisplayName("an available result carries its value and no fault")
    void availableResult() {
        PowerResult<String> result = PowerResult.of("topology");
        assertTrue(result.isAvailable());
        assertEquals(Optional.of("topology"), result.value());
        assertEquals(Optional.empty(), result.fault());
        assertEquals("topology", result.orElseThrow());
    }

    @Test
    @DisplayName("an unavailable result carries its fault and refuses to produce a value")
    void unavailableResult() {
        PowerResult<String> result = PowerResult.unavailable(
                PowerFault.of(PowerFaultCode.SHIP_UNKNOWN, SHIP));
        assertFalse(result.isAvailable());
        assertEquals(Optional.empty(), result.value());
        assertEquals(PowerFaultCode.SHIP_UNKNOWN, result.fault().orElseThrow().code());
        NoSuchElementException thrown =
                assertThrows(NoSuchElementException.class, result::orElseThrow);
        assertTrue(thrown.getMessage().contains(PowerFaultCode.SHIP_UNKNOWN.name()),
                "the refusal names its code: " + thrown.getMessage());
    }

    @Test
    @DisplayName("mapping preserves a fault untouched and applies the function to a value")
    void mappingPreservesFault() {
        PowerFault fault = PowerFault.of(PowerFaultCode.EPOCH_SUPERSEDED, SHIP);
        PowerResult<Integer> mapped = PowerResult.<String>unavailable(fault).map(String::length);
        assertFalse(mapped.isAvailable());
        assertSame(fault, mapped.fault().orElseThrow());
        assertEquals(Optional.of(4), PowerResult.of("volt").map(String::length).value());
    }

    @Test
    @DisplayName("the code-only unavailable overload builds a fault about no particular ship")
    void codeOnlyUnavailable() {
        PowerResult<Integer> result = PowerResult.unavailable(PowerFaultCode.RATE_LIMITED);
        PowerFault fault = result.fault().orElseThrow();
        assertEquals(PowerFaultCode.RATE_LIMITED, fault.code());
        assertEquals(Optional.empty(), fault.ship());
        assertEquals(Optional.empty(), fault.component());
    }

    @Test
    @DisplayName("fault factories scope the fault to nothing, a ship, or a ship and component")
    void faultFactoryOverloads() {
        PowerFault bare = PowerFault.of(PowerFaultCode.UNAUTHORIZED_ORIGIN);
        assertEquals(Optional.empty(), bare.ship());
        assertEquals(Optional.empty(), bare.component());

        PowerFault shipScoped = PowerFault.of(PowerFaultCode.SHIP_UNKNOWN, SHIP);
        assertEquals(Optional.of(SHIP), shipScoped.ship());
        assertEquals(Optional.empty(), shipScoped.component());

        PowerFault componentScoped = PowerFault.of(PowerFaultCode.NOT_A_BREAKER, SHIP, BREAKER);
        assertEquals(Optional.of(SHIP), componentScoped.ship());
        assertEquals(Optional.of(BREAKER), componentScoped.component());
    }

    @Test
    @DisplayName("a fault reports the class of its own code rather than storing a second copy")
    void faultClassComesFromTheCode() {
        assertEquals(FaultClass.TRANSIENT,
                PowerFault.of(PowerFaultCode.STALE_SEQUENCE, SHIP).faultClass());
        assertEquals(FaultClass.DEGRADED,
                PowerFault.of(PowerFaultCode.COMPONENT_UNKNOWN, SHIP, BREAKER).faultClass());
    }

    @Test
    @DisplayName("a power-switch outcome refuses a negative edge count and a non-positive sequence")
    void powerSwitchOutcomeValidation() {
        assertThrows(IllegalArgumentException.class,
                () -> new CausalOutcome.PowerSwitch(true, -1, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> new CausalOutcome.PowerSwitch(true, 0, 0L));
        assertThrows(IllegalArgumentException.class,
                () -> new CausalOutcome.PowerSwitch(false, 2, -3L));
        CausalOutcome.PowerSwitch committed = new CausalOutcome.PowerSwitch(false, 2, 1L);
        assertFalse(committed.closed());
        assertEquals(2, committed.edgesToggled());
        assertEquals(1L, committed.sequence());
        assertEquals(CausalKind.POWER_SWITCH, CausalKind.valueOf("POWER_SWITCH"),
                "the journal kind the switch outcome is appended under exists");
    }

    @Test
    @DisplayName("a power-allocation outcome refuses negative counts and a non-positive sequence")
    void powerAllocationOutcomeValidation() {
        assertThrows(IllegalArgumentException.class,
                () -> new CausalOutcome.PowerAllocation(0, 0, -1, 0, false, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> new CausalOutcome.PowerAllocation(0, 0, 0, 0, false, 0L));
        CausalOutcome.PowerAllocation committed =
                new CausalOutcome.PowerAllocation(16, 8, 1, 4, true, 1L);
        assertEquals(16, committed.generation());
        assertEquals(8, committed.consumption());
        assertEquals(1, committed.shedCount());
        assertEquals(4, committed.isolatedDemand());
        assertTrue(committed.degraded());
        assertEquals(1L, committed.sequence());
        assertEquals(CausalKind.POWER_ALLOCATION, CausalKind.valueOf("POWER_ALLOCATION"),
                "the journal kind the allocation outcome is appended under exists");
    }
}
