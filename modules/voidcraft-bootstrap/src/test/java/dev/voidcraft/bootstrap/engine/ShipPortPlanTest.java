package dev.voidcraft.bootstrap.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Every operation at either boundary needs an explicit decision before callers can use it. */
final class ShipPortPlanTest {

    private static String signature(Method method) {
        String args = Arrays.stream(method.getParameterTypes()).map(Class::getSimpleName)
                .collect(Collectors.joining(", "));
        return method.getDeclaringClass().getSimpleName() + "." + method.getName() + "(" + args + ")";
    }

    private static Set<String> operations() {
        Set<Class<?>> ports = new LinkedHashSet<>();
        ports.addAll(List.of(ShipEngine.class, ShipWorld.class, ShipPlates.class, ClientShipEngine.class,
                ShipConstructionPort.class, ShipLoad.class, CrewHold.class));
        for (Method method : ShipApi.class.getMethods()) {
            if (method.getReturnType().isInterface()) {
                ports.add(method.getReturnType());
            }
        }
        Set<String> expected = new TreeSet<>();
        for (Class<?> port : ports) {
            for (Method method : port.getMethods()) {
                if (!Modifier.isStatic(method.getModifiers()) && !method.isSynthetic()) {
                    assertTrue(expected.add(signature(method)), method::toString);
                }
            }
        }
        return expected;
    }

    @Test
    void everyShipOperationHasExactlyOneDecision() throws IOException {
        Set<String> planned = new TreeSet<>();
        Path plan = Path.of("docs/ship-engine-inventory/port-methods.md");
        for (String line : Files.readAllLines(plan)) {
            if (!line.startsWith("| `")) {
                continue;
            }
            String[] columns = line.split("\\|", -1);
            assertEquals(5, columns.length, line);
            assertTrue(planned.add(columns[1].trim().replace("`", "")), line);
            assertTrue(List.of("Real", "Refuses", "Not built").contains(columns[2].trim()), line);
            assertFalse(columns[3].isBlank(), line);
        }
        assertEquals(operations(), planned);
    }
}
