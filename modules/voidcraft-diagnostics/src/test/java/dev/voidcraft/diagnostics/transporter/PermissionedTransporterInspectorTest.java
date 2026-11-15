package dev.voidcraft.diagnostics.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.Proxy;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code inspect transporter} is permissioned, rate-limited and audited like {@code inspect lock} (plan 13.5). */
class PermissionedTransporterInspectorTest {

    private static final ShipKey SHIP = new ShipKey(41);

    /** An interface whose every call fails: the gate must answer without reaching the world. */
    private static <T> T inert(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return method.getName().equals("equals") ? proxy == args[0]
                        : method.getName().equals("hashCode") ? System.identityHashCode(proxy) : "inert";
            }
            throw new AssertionError("the inspector reached " + method);
        }));
    }

    private static TransportOperations operations() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        TransporterTypes.registerInto(types);
        TransporterSystem system = new TransporterSystem(new ComponentRegistry(types),
                inert(TransporterSystem.PowerPort.class));
        return new TransportOperations(system, new TransportOperations.Ports(
                inert(dev.voidcraft.domain.ship.ShipStatePort.class),
                inert(dev.voidcraft.domain.ship.ShipBlockPort.class), Optional.empty(),
                inert(dev.voidcraft.domain.transporter.TransportPassengerPort.class),
                inert(dev.voidcraft.domain.transporter.TransportActorPort.class),
                inert(dev.voidcraft.domain.transporter.TransportJournalPort.class), Optional.empty(),
                (a, b) -> true));
    }

    @Test
    @DisplayName("an operator without the permission is refused before any rate state or lookup")
    void unauthorized() {
        PermissionedTransporterInspector inspector = new PermissionedTransporterInspector(operations(),
                principal -> false, 4, 2, 2, 8);
        assertEquals(Optional.of(InspectionRefusal.UNAUTHORIZED),
                inspector.inspect("mallory", SHIP, new TickStamp(5)).refusal());
        assertEquals(0, inspector.trackedPrincipals());
        assertTrue(inspector.audit().isEmpty());
    }

    @Test
    @DisplayName("reads are limited per tick, a replayed tick is refused, operators are bounded, reads are audited")
    void limitedAndAudited() {
        PermissionedTransporterInspector inspector = new PermissionedTransporterInspector(operations(),
                principal -> true, 4, 2, 1, 2);
        InspectionResponse<PermissionedTransporterInspector.Inspection> first =
                inspector.inspect("console", SHIP, new TickStamp(10));
        assertTrue(first.value().orElseThrow().operations().isEmpty(), "no transporter is an empty answer");
        assertTrue(inspector.inspect("console", SHIP, new TickStamp(10)).value().isPresent());
        assertEquals(Optional.of(InspectionRefusal.RATE_LIMITED),
                inspector.inspect("console", SHIP, new TickStamp(10)).refusal());
        assertEquals(Optional.of(InspectionRefusal.STALE_TICK),
                inspector.inspect("console", SHIP, new TickStamp(9)).refusal());
        assertEquals(Optional.of(InspectionRefusal.TOO_MANY_PRINCIPALS),
                inspector.inspect("other", SHIP, new TickStamp(11)).refusal());
        assertTrue(inspector.inspect("console", SHIP, new TickStamp(11)).value().isPresent(),
                "a new tick, a new window");
        assertEquals(2, inspector.audit().size(), "the ring drops the oldest");
        assertEquals(11, inspector.audit().get(1).tick());
    }
}
