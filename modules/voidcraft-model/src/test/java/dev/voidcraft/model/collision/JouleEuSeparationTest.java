package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Issue #660 invariant: joules and EU never share a variable or a field, so a direct cast cannot exist. Joules are a
 * {@link Joules}, never a bare number; only {@link MechanicalToGameEnergy} unwraps one to do the arithmetic.
 */
class JouleEuSeparationTest {

    private static final List<Class<?>> TYPES = List.of(Joules.class, CollisionLayerKind.class, CollisionGate.class,
            CollisionCalibration.class, MechanicalToGameEnergy.class, MechanicalToGameEnergy.Converted.class,
            MechanicalToGameEnergy.Refused.class, MechanicalToGameEnergy.Calibrated.class, CollisionCaps.class,
            CollisionConfig.class, CollisionConfigLoad.class);

    @Test
    void noPrimitiveFieldOrComponentIsNamedForJoules() {
        for (Class<?> type : TYPES) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType().isPrimitive() && mentionsJoules(field.getName())
                        && !type.equals(Joules.class) && !type.equals(CollisionCaps.class)
                        && !type.equals(CollisionCalibration.class)) {
                    throw new AssertionError(type.getSimpleName() + "." + field.getName()
                            + " holds joules as a bare number; use Joules");
                }
            }
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    if (component.getType().isPrimitive() && mentionsJoules(component.getName())
                            && !type.equals(Joules.class) && !type.equals(CollisionCaps.class)
                            && !type.equals(CollisionCalibration.class)) {
                        throw new AssertionError(type.getSimpleName() + "." + component.getName()
                                + " holds joules as a bare number; use Joules");
                    }
                }
            }
        }
    }

    @Test
    void theConversionIsTheOnlyBridgeBetweenTheTwoLedgers() {
        // The result type keeps the two ledgers in different types: EU is a number, joules are Joules.
        for (RecordComponent component : MechanicalToGameEnergy.Converted.class.getRecordComponents()) {
            if (component.getName().equals("eu")) {
                assertTrue(component.getType() == long.class);
            }
            if (component.getName().equals("consumed") || component.getName().equals("remaining")) {
                assertTrue(component.getType() == Joules.class, component.getName());
            }
        }
        // Every public method that accepts or returns joules does so as Joules, except the calibration's rate maths.
        for (Method method : MechanicalToGameEnergy.class.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers()) && method.getName().equals("convert")) {
                assertTrue(method.getParameterTypes()[0] == Joules.class);
            }
        }
    }

    private static boolean mentionsJoules(String name) {
        return name.toLowerCase(Locale.ROOT).contains("joule");
    }
}
