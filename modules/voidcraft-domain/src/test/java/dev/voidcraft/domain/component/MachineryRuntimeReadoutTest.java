package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.ewar.EwarEmitterRuntime;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MachineryRuntimeReadoutTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final ComponentKey KEY = new ComponentKey(11);

    @Test
    void readingSensorAppearanceCannotSeedOrRemodeTheSimulation() {
        SensorArrayRuntime runtime = new SensorArrayRuntime();
        assertTrue(peek(runtime).isEmpty());
        assertEquals(0, runtime.size());
        SensorArrayState hot = new SensorArrayState(SensorMode.ACTIVE, 1000, 2);
        runtime.put(SHIP, KEY, hot);
        assertEquals(Optional.of(hot), peek(runtime));
        assertEquals(1, runtime.size());
    }

    @Test
    void readingEwarAppearanceCannotSeedOrRemodeTheSimulation() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        assertTrue(peek(runtime).isEmpty());
        assertEquals(0, runtime.size());
        var state = EwarEmitterRuntime.EmitterState.idle(EwarMode.STANDBY).withHeat(1000);
        runtime.put(SHIP, KEY, state);
        assertEquals(Optional.of(state), peek(runtime));
        assertEquals(1, runtime.size());
    }

    @Test
    void sensorHeatLimitAndMissingRuntimeFailOfflineWithoutTreatingCadenceAsOffline() {
        assertFalse(sensorAvailable(null, 100));
        assertFalse(sensorAvailable(new SensorArrayState(SensorMode.ACTIVE, 100, 0), 100));
        assertTrue(sensorAvailable(new SensorArrayState(SensorMode.ACTIVE, 99, 10), 100));
    }

    @Test
    void ewarThermalRefusalAndStandbyFollowTheLiveReadOnlyState() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        SensorArrayRuntime sensors = new SensorArrayRuntime();
        ComponentRecord record = record(new EwarExtension(EwarTypes.JAMMER_ARRAY, EwarMode.BARRAGE));
        assertFalse(MachineryAvailability.runtimeAvailable(record, sensors, runtime));
        int limit = EwarTypes.tuningOf(record).orElseThrow().heatLimit();
        runtime.put(SHIP, KEY, EwarEmitterRuntime.EmitterState.idle(EwarMode.BARRAGE).withHeat(limit));
        assertFalse(MachineryAvailability.runtimeAvailable(record, sensors, runtime));
        runtime.put(SHIP, KEY, EwarEmitterRuntime.EmitterState.idle(EwarMode.BARRAGE).withHeat(limit - 1));
        assertTrue(MachineryAvailability.runtimeAvailable(record, sensors, runtime));
        runtime.put(SHIP, KEY, EwarEmitterRuntime.EmitterState.idle(EwarMode.STANDBY));
        assertFalse(MachineryAvailability.runtimeAvailable(record, sensors, runtime));
        assertEquals(1, runtime.size());
    }

    private static ComponentRecord record(ComponentExtension extension) {
        return new ComponentRecord(KEY, SHIP, extension.typeId(), ComponentOrigin.EXPLICIT,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 0, -1)),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                new ComponentRevision(1), Optional.of(extension), new TickStamp(0), ComponentCause.FIXTURE);
    }

    private static boolean sensorAvailable(SensorArrayState state, int limit) {
        return (boolean) assertDoesNotThrow(() -> MachineryAvailability.class
                .getMethod("sensorAvailable", SensorArrayState.class, int.class).invoke(null, state, limit));
    }

    private static Optional<?> peek(Object runtime) {
        return assertDoesNotThrow(() -> (Optional<?>) runtime.getClass()
                .getMethod("peek", ShipKey.class, ComponentKey.class).invoke(runtime, SHIP, KEY));
    }
}
