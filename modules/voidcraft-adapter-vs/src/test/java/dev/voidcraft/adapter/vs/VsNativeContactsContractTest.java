package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.VsBeta;
import org.valkyrienskies.core.api.VsCoreApi;
import org.valkyrienskies.core.api.event.ListenableEvent;
import org.valkyrienskies.core.api.events.CollisionEvent;
import org.valkyrienskies.core.api.physics.ContactPoint;

/**
 * Issue #644 (ADR-0165): pins the pinned engine's contact API to the shape ADR-0165's capability matrix describes.
 * If Valkyrien Skies adds an impulse, a penetration depth or a step stamp, or removes an event, this test fails
 * and ADR-0165's verdict is re-opened rather than silently outdated.
 */
class VsNativeContactsContractTest {

    @Test
    void theCoreApiHasExactlyThreeCollisionEvents() throws Exception {
        Set<String> collision = Arrays.stream(VsCoreApi.class.getMethods()).map(Method::getName)
                .filter(name -> !name.contains("$"))
                .filter(name -> name.toLowerCase(java.util.Locale.ROOT).contains("collision"))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of("getCollisionEndEvent", "getCollisionPersistEvent", "getCollisionStartEvent"), collision);
        for (String name : collision) {
            assertEquals(ListenableEvent.class, VsCoreApi.class.getMethod(name).getReturnType(), name);
            // Kotlin keeps a property's annotations on a synthetic "$annotations" method: still beta, still unstable.
            assertTrue(VsCoreApi.class.getMethod(name + "$annotations").isAnnotationPresent(VsBeta.class), name);
        }
    }

    @Test
    void anEventNamesTwoBodiesADimensionAndItsPoints() {
        assertEquals(Set.of("getDimensionId:String", "getPhysLevel:PhysLevel", "getShipIdA:long",
                "getShipIdB:long", "getContactPoints:Collection"), shape(CollisionEvent.class));
    }

    @Test
    void aPointHasPositionNormalSeparationAndRelativeVelocityAndNoImpulse() {
        // No impulse, no force, no penetration depth beyond separation, no step or time stamp, no body velocities.
        assertEquals(Set.of("getPosition:Vector3dc", "getNormal:Vector3dc", "getSeparation:float",
                "getVelocity:Vector3dc"), shape(ContactPoint.class));
    }

    @Test
    void theRecorderKeepsOnlyTheRecordedBodiesAndCopiesTheVectors() {
        AtomicLong step = new AtomicLong(41);
        VsNativeContacts contacts = new VsNativeContacts(4, step::get);
        contacts.choose(Set.of(7L));
        Vector3d position = new Vector3d(1, 2, 3);
        contacts.accept("start", event(7, 9, List.of(point(position, new Vector3d(0, 0, -1), -0.02f,
                new Vector3d(0, 0, 10)))));
        contacts.accept("persist", event(8, 9, List.of()));
        position.set(99, 99, 99); // The engine may reuse its vectors; the copy must not follow.
        var drained = contacts.drain();
        assertEquals(1, drained.size());
        var raw = drained.get(0);
        assertEquals("start", raw.phase());
        assertEquals(41, raw.globalStep());
        assertEquals(1, raw.pointCount());
        assertEquals(3.0, raw.points().get(0).position().z());
        assertEquals(-0.02f, (float) raw.points().get(0).separation());
        assertEquals(1, contacts.unselected());
    }

    @Test
    void theRecorderIsBoundedAndCountsWhatItRefused() {
        VsNativeContacts contacts = new VsNativeContacts(2, () -> 0);
        contacts.choose(Set.of(1L));
        List<ContactPoint> many = java.util.stream.IntStream.range(0, 40)
                .mapToObj(i -> point(new Vector3d(i, 0, 0), new Vector3d(0, 1, 0), 0f, new Vector3d()))
                .collect(Collectors.toList());
        for (int i = 0; i < 5; i++) { contacts.accept("persist", event(1, 2, many)); }
        var drained = contacts.drain();
        assertEquals(2, drained.size());
        assertEquals(3, contacts.dropped());
        assertEquals(40, drained.get(0).pointCount());
        assertEquals(VsNativeContacts.MAX_POINTS, drained.get(0).points().size());
        contacts.choose(Set.of());
        contacts.accept("start", event(1, 2, many));
        assertTrue(contacts.drain().isEmpty());
        assertEquals(0, contacts.dropped());
    }

    private static Set<String> shape(Class<?> type) {
        return Arrays.stream(type.getMethods())
                .filter(m -> !m.isDefault() && !m.isSynthetic() && !m.getName().contains("$")
                        && m.getDeclaringClass() == type)
                .map(m -> m.getName() + ":" + m.getReturnType().getSimpleName()).collect(Collectors.toSet());
    }

    // Proxies, not classes: a declared public override returning an engine type would put it in a public
    // signature, which ADR-0002's gate refuses even in tests.
    private static CollisionEvent event(long a, long b, Collection<ContactPoint> points) {
        Map<String, Object> answers = Map.of("getDimensionId", "minecraft:dimension:voidcraft:space",
                "getShipIdA", a, "getShipIdB", b, "getContactPoints", points);
        return proxy(CollisionEvent.class, answers);
    }

    private static ContactPoint point(Vector3dc position, Vector3dc normal, float separation, Vector3dc velocity) {
        return proxy(ContactPoint.class, Map.of("getPosition", position, "getNormal", normal,
                "getSeparation", separation, "getVelocity", velocity));
    }

    private static <T> T proxy(Class<T> type, Map<String, Object> answers) {
        InvocationHandler handler = (self, method, args) -> {
            if (!answers.containsKey(method.getName())) {
                throw new UnsupportedOperationException(method.getName());
            }
            return answers.get(method.getName());
        };
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
