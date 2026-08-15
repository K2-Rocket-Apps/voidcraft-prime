package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Round-trips, refusals, and the stable byte layout of the thruster extension codec. */
class ThrusterExtensionCodecTest {

    private final ThrusterExtensionCodec maneuvering =
            new ThrusterExtensionCodec(ThrusterTypes.MANEUVERING_THRUSTER);
    private final ThrusterExtensionCodec mainEngine =
            new ThrusterExtensionCodec(ThrusterTypes.MAIN_ENGINE);

    @Test
    @DisplayName("an unaligned extension round-trips exactly")
    void unalignedRoundTrip() {
        ThrusterExtension original = new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER,
                25_000.0,
                ActuatorControlState.ENABLED,
                0.75,
                0.125,
                Optional.empty());
        ComponentExtension decoded = maneuvering.decode(
                maneuvering.encode(original), ThrusterExtension.SCHEMA_VERSION);
        assertEquals(original, decoded);
    }

    @Test
    @DisplayName("an aligned main engine round-trips exactly, cone and all")
    void alignedRoundTrip() {
        ThrusterExtension original = new ThrusterExtension(
                ThrusterTypes.MAIN_ENGINE,
                400_000.0,
                ActuatorControlState.HEAT_LOCKED,
                1.0,
                0.0,
                Optional.of(AlignmentConstraint.along(
                        new ModelVector(0, 0, 1), Math.toRadians(10))));
        ComponentExtension decoded = mainEngine.decode(
                mainEngine.encode(original), ThrusterExtension.SCHEMA_VERSION);
        assertEquals(original, decoded);
    }

    @Test
    @DisplayName("every control state survives the trip; the codes are stable, not ordinals")
    void controlStatesRoundTrip() {
        for (ActuatorControlState state : ActuatorControlState.values()) {
            ThrusterExtension original = new ThrusterExtension(
                    ThrusterTypes.MANEUVERING_THRUSTER,
                    100.0, state, 1.0, 0.5, Optional.empty());
            assertEquals(original, maneuvering.decode(
                    maneuvering.encode(original), ThrusterExtension.SCHEMA_VERSION));
        }
    }

    @Test
    @DisplayName("an unknown schema version is refused rather than guessed")
    void unknownSchemaRefused() {
        byte[] payload = maneuvering.encode(new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> maneuvering.decode(payload, 2));
    }

    @Test
    @DisplayName("a truncated or padded payload is refused")
    void wrongLengthRefused() {
        byte[] payload = maneuvering.encode(new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> maneuvering.decode(
                Arrays.copyOf(payload, payload.length - 1), ThrusterExtension.SCHEMA_VERSION));
        assertThrows(IllegalArgumentException.class, () -> maneuvering.decode(
                Arrays.copyOf(payload, payload.length + 3), ThrusterExtension.SCHEMA_VERSION));
    }

    @Test
    @DisplayName("an unknown control-state code or alignment flag is refused")
    void unknownCodesRefused() {
        byte[] payload = maneuvering.encode(new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty()));
        byte[] badState = payload.clone();
        badState[Double.BYTES] = 9;
        assertThrows(IllegalArgumentException.class,
                () -> maneuvering.decode(badState, ThrusterExtension.SCHEMA_VERSION));
        byte[] badFlag = payload.clone();
        badFlag[payload.length - 1] = 7;
        assertThrows(IllegalArgumentException.class,
                () -> maneuvering.decode(badFlag, ThrusterExtension.SCHEMA_VERSION));
    }

    @Test
    @DisplayName("the codec refuses a non-actuator type at construction")
    void wrongTypeRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ThrusterExtensionCodec(
                new dev.voidcraft.model.component.ComponentTypeId("voidcraft", "shield/emitter")));
    }

    @Test
    @DisplayName("an extension refuses invalid ratings, fractions, and foreign types")
    void extensionValidation() {
        assertThrows(IllegalArgumentException.class, () -> new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, 0.0,
                ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                ActuatorControlState.ENABLED, 1.5, 0.0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                ActuatorControlState.ENABLED, 1.0, -0.1, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ThrusterExtension(
                new dev.voidcraft.model.component.ComponentTypeId("voidcraft", "test/probe"),
                100.0, ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty()));
    }
}
