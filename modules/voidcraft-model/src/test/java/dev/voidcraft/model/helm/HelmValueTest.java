package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.physics.PhysicsResultRejection;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Helm value types validate their invariants at construction. */
class HelmValueTest {

    @Test
    @DisplayName("every Helm fault code is reachable as a constructed fault")
    void everyFaultCodeIsConstructible() {
        EnumSet<HelmFaultCode> seen = EnumSet.noneOf(HelmFaultCode.class);
        for (HelmFaultCode code : HelmFaultCode.values()) {
            HelmFault fault = HelmFault.of(code);
            assertEquals(code, fault.code());
            assertEquals(code.faultClass(), fault.faultClass());
            seen.add(code);
        }
        assertEquals(EnumSet.allOf(HelmFaultCode.class), seen);
    }

    @Test
    @DisplayName("stick axes, throttle, and heading targets are refused outside their ranges")
    void intentValidation() {
        assertThrows(IllegalArgumentException.class, () -> new HelmIntent(
                new ModelVector(1.1, 0, 0), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.NONE, false));
        assertThrows(IllegalArgumentException.class, () -> new HelmIntent(
                ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.5, AssistFlags.NONE, false));
        assertThrows(IllegalArgumentException.class, () -> new HelmIntent(
                ModelVector.ZERO, ModelVector.ZERO,
                Optional.of(new WorldVector(2, 0, 0)), Optional.empty(),
                0.0, AssistFlags.NONE, false));
        assertEquals(HelmFaultCode.INVALID_INTENT, HelmIntent.parse(
                new ModelVector(2, 0, 0), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.NONE, false).fault().orElseThrow().code());
        assertTrue(HelmIntent.parse(
                ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.5, AssistFlags.DAMPING, false).isAvailable());
        assertEquals(HelmFaultCode.INVALID_INTENT, HelmIntent.parse(
                ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                Optional.of(new WorldVector(HelmIntent.MAX_VELOCITY_METRES_PER_SECOND + 1.0, 0, 0)),
                0.0, AssistFlags.NONE, false).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("ingest summaries add delivered, dropped, and per-reason counts")
    void ingestSummaryPlus() {
        PhysicsIngestSummary first = new PhysicsIngestSummary(
                1, 2, Map.of(PhysicsResultRejection.OUT_OF_ORDER, 3));
        PhysicsIngestSummary second = new PhysicsIngestSummary(
                4, 5, Map.of(
                        PhysicsResultRejection.OUT_OF_ORDER, 1,
                        PhysicsResultRejection.SHIP_NOT_ACTIVE, 2));
        PhysicsIngestSummary total = first.plus(second);
        assertEquals(5, total.delivered());
        assertEquals(7, total.droppedBySupersession());
        assertEquals(4, total.rejected(PhysicsResultRejection.OUT_OF_ORDER));
        assertEquals(2, total.rejected(PhysicsResultRejection.SHIP_NOT_ACTIVE));
        assertEquals(0, total.rejected(PhysicsResultRejection.ACTUATOR_GENERATION_STALE));
    }

    @Test
    @DisplayName("a token refuses a non-positive id; gains refuse NaN")
    void tokenAndGains() {
        assertThrows(IllegalArgumentException.class, () -> new ControlToken(
                0L, new ShipKey(1), new ActorKey(1), new TickStamp(1)));
        assertThrows(IllegalArgumentException.class, () -> new AssistGains(
                Double.NaN, 0.4, 0.8, 1.2, 1.5, 0.6, 0.5));
        assertFalse(AssistFlags.NONE.any());
        assertTrue(AssistFlags.DAMPING.any());
    }

    @Test
    @DisplayName("a control authority snapshot's exclusion tally must total its excludedCount exactly")
    void snapshotExclusionTallyMustMatchExcludedCount() {
        assertThrows(IllegalArgumentException.class, () -> snapshot(2, ActuatorExclusionSummary.EMPTY));
        assertThrows(IllegalArgumentException.class,
                () -> snapshot(1, new ActuatorExclusionSummary(0, 0, 0, 0, 0, 2)));
        // exact match is accepted
        snapshot(2, new ActuatorExclusionSummary(1, 0, 0, 0, 0, 1));
    }

    private static ControlAuthoritySnapshot snapshot(int excludedCount, ActuatorExclusionSummary exclusions) {
        return new ControlAuthoritySnapshot(
                new ShipKey(1), new TickStamp(1), 1, HelmStatus.IDLE, Optional.empty(), Optional.empty(),
                Wrench.ZERO, Wrench.ZERO, Wrench.ZERO, false, 0, excludedCount, exclusions,
                AssistFlags.NONE, Optional.empty());
    }
}
