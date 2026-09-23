package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DecompressionEntityCategory;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionEffectMathTest {

    private static final DecompressionTuning TUNING = DecompressionTuning.defaults();
    private static final DecompressionSource SOURCE = new DecompressionSource(
            new ConnectionId(1L),
            ConnectionKind.BREACH,
            new ModelPoint(0, 0, 0),
            new CompartmentId(1L),
            Optional.empty(),
            true,
            1,
            60_000.0,
            1.0);

    @Test
    @DisplayName("distance falloff and the radius boundary are exact")
    void distanceFalloff() {
        double near = speed(entity(-1, 0, 0, 80.0, false, DecompressionEntityCategory.PLAYER));
        double far = speed(entity(-7, 0, 0, 80.0, false, DecompressionEntityCategory.PLAYER));
        assertTrue(near > far);
        assertTrue(DecompressionEffectMath.velocityChange(
                SOURCE,
                entity(-8, 0, 0, 80.0, false, DecompressionEntityCategory.PLAYER),
                TUNING).isEmpty());
    }

    @Test
    @DisplayName("lighter items accelerate more than players but every source remains capped")
    void massAndCap() {
        double player = speed(entity(-2, 0, 0, 80.0, false, DecompressionEntityCategory.PLAYER));
        double item = speed(entity(-2, 0, 0, 0.25, false, DecompressionEntityCategory.ITEM));
        assertTrue(item > player);
        assertEquals(TUNING.maximumSourceVelocityChangeMetresPerSecond(), item, 1.0e-12);
    }

    @Test
    @DisplayName("obstruction and category configuration produce no effect")
    void obstructionAndCategory() {
        assertTrue(DecompressionEffectMath.velocityChange(
                SOURCE,
                entity(-1, 0, 0, 80.0, true, DecompressionEntityCategory.PLAYER),
                TUNING).isEmpty());
        assertTrue(DecompressionEffectMath.velocityChange(
                SOURCE,
                entity(-1, 0, 0, 1.0, false, DecompressionEntityCategory.OTHER),
                TUNING).isEmpty(), "uncategorized engine entities are opt-in, not a safe default");
        DecompressionTuning itemsOnly = new DecompressionTuning(
                TUNING.minimumPressureGradientPascals(),
                TUNING.fullSeverityGradientPascals(),
                TUNING.effectRadiusMetres(),
                TUNING.maximumSourceForceNewtons(),
                TUNING.maximumSourceVelocityChangeMetresPerSecond(),
                TUNING.maximumAggregateVelocityChangeMetresPerSecond(),
                TUNING.effectStepSeconds(),
                TUNING.maximumAreaScale(),
                TUNING.bulkheadTriggerGradientPascals(),
                TUNING.pressureInterlockThresholdPascals(),
                TUNING.bulkheadMotorWatts(),
                TUNING.maximumSourcesPerShip(),
                TUNING.maximumCandidatesPerSource(),
                TUNING.maximumEntityEffectsPerShip(),
                TUNING.maximumBulkheadActionsPerShip(),
                TUNING.maximumDamageControlTasksPerShip(),
                Set.of(DecompressionEntityCategory.ITEM));
        assertTrue(DecompressionEffectMath.velocityChange(
                SOURCE,
                entity(-1, 0, 0, 80.0, false, DecompressionEntityCategory.PLAYER),
                itemsOnly).isEmpty());
    }

    @Test
    @DisplayName("aggregate clamp preserves direction and enforces the ship cap")
    void aggregateClamp() {
        ModelVector clamped = DecompressionEffectMath.clamp(new ModelVector(3, 4, 0), 2.0);
        assertEquals(2.0, clamped.length(), 1.0e-12);
        assertEquals(0.75, clamped.x() / clamped.y(), 1.0e-12);
    }

    private static double speed(DecompressionEntitySnapshot entity) {
        return DecompressionEffectMath.velocityChange(SOURCE, entity, TUNING)
                .orElseThrow()
                .length();
    }

    private static DecompressionEntitySnapshot entity(
            double x,
            double y,
            double z,
            double mass,
            boolean obstructed,
            DecompressionEntityCategory category) {
        return new DecompressionEntitySnapshot(
                new DecompressionEntityKey(1L, Double.doubleToLongBits(x)),
                category,
                new ModelPoint(x, y, z),
                mass,
                obstructed);
    }
}
