package dev.voidcraft.domain.propulsion;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import dev.voidcraft.model.space.ModelVector;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.Optional;

/**
 * Codec for {@link ThrusterExtension}: schema 1 is fixed-width big-endian doubles, one control
 * byte, and one alignment flag byte. Any other schema version is refused rather than guessed.
 *
 * <p>One codec class serves both actuator types because the payload is identical; each type's
 * descriptor gets its own instance so {@link #typeId()} answers the type it was registered for,
 * and a payload decoded under the wrong type is refused by {@link ThrusterExtension}'s own
 * type check. Control states are written as explicit stable codes, not ordinals — reordering an
 * enum must never reinterpret a saved ship.
 */
public final class ThrusterExtensionCodec implements ComponentExtensionCodec {

    private static final byte STATE_ENABLED = 0;
    private static final byte STATE_DISABLED = 1;
    private static final byte STATE_HEAT_LOCKED = 2;

    private static final byte NO_ALIGNMENT = 0;
    private static final byte HAS_ALIGNMENT = 1;

    private static final int BASE_LENGTH = Double.BYTES * 3 + 2;
    private static final int ALIGNED_LENGTH = BASE_LENGTH + Double.BYTES * 4;

    private final ComponentTypeId typeId;

    /**
     * @param typeId the actuator type this instance is registered for
     */
    public ThrusterExtensionCodec(ComponentTypeId typeId) {
        this.typeId = Objects.requireNonNull(typeId, "typeId");
        if (!typeId.equals(ThrusterTypes.MANEUVERING_THRUSTER)
                && !typeId.equals(ThrusterTypes.MAIN_ENGINE)) {
            throw new IllegalArgumentException(typeId + " is not a propulsion actuator type");
        }
    }

    @Override
    public ComponentTypeId typeId() {
        return typeId;
    }

    @Override
    public int schemaVersion() {
        return ThrusterExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof ThrusterExtension thruster)) {
            throw new IllegalArgumentException(
                    "not a thruster extension: " + extension.getClass().getName());
        }
        boolean aligned = thruster.alignment().isPresent();
        ByteBuffer buffer = ByteBuffer.allocate(aligned ? ALIGNED_LENGTH : BASE_LENGTH);
        buffer.putDouble(thruster.maxThrustNewtons());
        buffer.put(stateCode(thruster.controlState()));
        buffer.putDouble(thruster.powerFraction());
        buffer.putDouble(thruster.demandThrottle());
        if (aligned) {
            AlignmentConstraint constraint = thruster.alignment().get();
            buffer.put(HAS_ALIGNMENT);
            buffer.putDouble(constraint.axis().x());
            buffer.putDouble(constraint.axis().y());
            buffer.putDouble(constraint.axis().z());
            buffer.putDouble(constraint.maxAngleRadians());
        } else {
            buffer.put(NO_ALIGNMENT);
        }
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != ThrusterExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported thruster extension schema " + schemaVersion
                            + "; this codec reads version " + ThrusterExtension.SCHEMA_VERSION);
        }
        if (payload.length != BASE_LENGTH && payload.length != ALIGNED_LENGTH) {
            throw new IllegalArgumentException(
                    "thruster extension payload must be " + BASE_LENGTH + " or " + ALIGNED_LENGTH
                            + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        double maxThrust = buffer.getDouble();
        ActuatorControlState state = stateFor(buffer.get());
        double powerFraction = buffer.getDouble();
        double demandThrottle = buffer.getDouble();
        byte alignmentFlag = buffer.get();
        Optional<AlignmentConstraint> alignment;
        if (alignmentFlag == HAS_ALIGNMENT) {
            if (payload.length != ALIGNED_LENGTH) {
                throw new IllegalArgumentException(
                        "aligned thruster extension payload must be " + ALIGNED_LENGTH
                                + " bytes, got " + payload.length);
            }
            ModelVector axis = new ModelVector(
                    buffer.getDouble(), buffer.getDouble(), buffer.getDouble());
            alignment = Optional.of(new AlignmentConstraint(axis, buffer.getDouble()));
        } else if (alignmentFlag == NO_ALIGNMENT) {
            if (payload.length != BASE_LENGTH) {
                throw new IllegalArgumentException(
                        "unaligned thruster extension payload must be " + BASE_LENGTH
                                + " bytes, got " + payload.length);
            }
            alignment = Optional.empty();
        } else {
            throw new IllegalArgumentException("unknown alignment flag " + alignmentFlag);
        }
        return new ThrusterExtension(
                typeId, maxThrust, state, powerFraction, demandThrottle, alignment);
    }

    private static byte stateCode(ActuatorControlState state) {
        return switch (state) {
            case ENABLED -> STATE_ENABLED;
            case DISABLED -> STATE_DISABLED;
            case HEAT_LOCKED -> STATE_HEAT_LOCKED;
        };
    }

    private static ActuatorControlState stateFor(byte code) {
        return switch (code) {
            case STATE_ENABLED -> ActuatorControlState.ENABLED;
            case STATE_DISABLED -> ActuatorControlState.DISABLED;
            case STATE_HEAT_LOCKED -> ActuatorControlState.HEAT_LOCKED;
            default -> throw new IllegalArgumentException("unknown control state code " + code);
        };
    }
}
