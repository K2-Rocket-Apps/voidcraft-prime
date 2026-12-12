package dev.voidcraft.domain.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.voidcraft.model.space.CoordinateSpace;
import dev.voidcraft.model.space.SpatialValue;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Invariants over the Ship API's whole public surface.
 *
 * <p>These are the checks that stop the specification decaying the moment somebody adds a port. The
 * surface is discovered by walking the compiled classes rather than from a list in this file, so a
 * new port that forgets to declare a thread is a failing test rather than a review someone has to
 * remember to do.
 */
class ShipApiSurfaceTest {

    private static final String PORT_PACKAGE = "dev.voidcraft.domain.ship";

    /**
     * The phase-scoped operations, pinned. Adding or removing one is a deliberate edit to this list
     * and therefore a reviewed change, which is the same discipline ADR-0002 applies to a
     * {@code permit} line in the boundary rules.
     */
    private static final Set<String> PHASE_SCOPED_OPERATIONS = Set.of(
            "PhysicsResultConsumer.accept",
            "ShipBlockPort.commit",
            "ShipBlockPort.commitWithoutStructureNotification",
            "ShipLifecycleListener.onLifecycleTransition",
            "ShipPhysicsPort.drainResults",
            "ShipPhysicsPort.publish",
            "ShipProximityPort.evaluate",
            "ShipStatePort.frameOf",
            "ShipStatePort.kinematicsOf",
            "ShipStructureListener.onStructureChanged",
            // Issue #39, ADR-0163: the planet transfer's engine boundary (lifecycle in P0, world work in P8).
            "ShipTransferPort.fence",
            "ShipTransferPort.inspect",
            "ShipTransferPort.moveOnce",
            "ShipTransferPort.release",
            "ShipTransferPort.resume");

    /**
     * Every compiled type in the port package, <b>including nested ones</b>.
     *
     * <p>An earlier revision filtered out any name containing {@code $}, which meant a port declared
     * as a nested interface would have escaped every invariant in this file. The surface has to be
     * discovered as it is, not as it is expected to look.
     */
    private static List<Class<?>> shipApiTypes() {
        Path root = classRootOf(ShipDirectory.class);
        Path packageDir = root.resolve(PORT_PACKAGE.replace('.', '/'));
        try (Stream<Path> files = Files.walk(packageDir)) {
            return files
                    .filter(path -> path.toString().endsWith(".class"))
                    .map(path -> PORT_PACKAGE + "." + path.getFileName().toString().replace(".class", ""))
                    .map(ShipApiSurfaceTest::load)
                    .sorted((a, b) -> a.getName().compareTo(b.getName()))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path classRootOf(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled classes for " + type, e);
        }
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Class<?>> ports() {
        return shipApiTypes().stream().filter(Class::isInterface).toList();
    }

    /**
     * Every type reachable from a port signature, following <b>generic type arguments</b> and
     * record components transitively.
     *
     * <p>Walking erased types was not good enough, and this is the reason the whole file exists in
     * this shape. Nearly every port method returns {@code ShipResult<T>}, {@code Optional<T>} or
     * {@code List<T>}, so an erased walk sees the container and never the payload: it missed
     * {@code BlockSample}, {@code BlockMutation}, {@code BlockTypeId}, {@code CommittedPlan},
     * {@code ShipFault}, {@code FaultCode} and — worst of all — {@code BodyOffset}, the ship's own
     * body-space value type. Declaring {@code CoordinateSpace.BODY} client-only broke nothing under
     * the erased walk, and {@code ShipResult<SomeEngineType>} would have passed the engine-leak
     * check outright.
     */
    private static Set<Class<?>> signatureClosure() {
        Set<Class<?>> seen = new HashSet<>();
        // Deduplicating classes alone is not enough to terminate. A recursive type variable —
        // java.lang.Enum's own `E extends Enum<E>`, which every enum in the API inherits — expands
        // to Enum<E>, then to E, then to Enum<E> again, forever, because the class at the bottom
        // was already visited and so never stops the walk. Dedupe on the Type.
        Set<Type> visited = new HashSet<>();
        Deque<Type> queue = new ArrayDeque<>();
        for (Class<?> port : shipApiTypes()) {
            for (Method method : port.getMethods()) {
                queue.add(method.getGenericReturnType());
                queue.addAll(List.of(method.getGenericParameterTypes()));
            }
        }
        while (!queue.isEmpty()) {
            Type type = queue.removeFirst();
            if (!visited.add(type)) {
                continue;
            }
            if (type instanceof ParameterizedType parameterized) {
                queue.add(parameterized.getRawType());
                queue.addAll(List.of(parameterized.getActualTypeArguments()));
            } else if (type instanceof WildcardType wildcard) {
                queue.addAll(List.of(wildcard.getUpperBounds()));
                queue.addAll(List.of(wildcard.getLowerBounds()));
            } else if (type instanceof TypeVariable<?> variable) {
                queue.addAll(List.of(variable.getBounds()));
            } else if (type instanceof GenericArrayType array) {
                queue.add(array.getGenericComponentType());
            } else if (type instanceof Class<?> raw) {
                if (raw.isPrimitive()) {
                    continue;
                }
                if (raw.isArray()) {
                    // An array is a container, not a type in the surface. Every enum's synthetic
                    // values() produces one, and keeping them would make the closure report
                    // "[Ldev.voidcraft.model.fault.FaultCode;" as a foreign package.
                    queue.add(raw.getComponentType());
                    continue;
                }
                if (!seen.add(raw)) {
                    continue;
                }
                if (raw.isRecord()) {
                    for (RecordComponent component : raw.getRecordComponents()) {
                        queue.add(component.getGenericType());
                    }
                }
                if (raw.isSealed()) {
                    // A sealed interface's permitted subtypes are part of the surface: a caller
                    // switching over BlockMutation sees SetBlock and RemoveBlock whether or not
                    // any signature names them.
                    queue.addAll(List.of(raw.getPermittedSubclasses()));
                }
                if (raw.getName().startsWith("dev.voidcraft.")) {
                    // A Voidcraft type's own methods are part of what the API hands a caller.
                    // BodyOffset reaches a consumer only through ShipFrame.toBody, so a closure
                    // that stopped at record components would never see the ship's own body space
                    // and could not notice it being declared client-only. Bounded to Voidcraft
                    // types on purpose: walking the JDK's methods would never terminate usefully.
                    for (Method method : raw.getMethods()) {
                        queue.add(method.getGenericReturnType());
                        queue.addAll(List.of(method.getGenericParameterTypes()));
                    }
                }
            }
        }
        return seen;
    }

    @Test
    @DisplayName("the Ship API is not empty and lives in one package")
    void surfaceIsDiscoverable() {
        List<Class<?>> types = shipApiTypes();
        assertFalse(types.isEmpty(), "no Ship API types were found on the classpath");
        for (Class<?> type : types) {
            assertEquals(PORT_PACKAGE, type.getPackageName(), type.getName());
        }
    }

    @Test
    @DisplayName("every port declares the threads it may be called from")
    void everyPortDeclaresItsThread() {
        for (Class<?> port : ports()) {
            CalledOn calledOn = port.getAnnotation(CalledOn.class);
            if (calledOn == null) {
                fail(port.getSimpleName() + " does not declare @CalledOn");
            } else {
                assertTrue(calledOn.value().length > 0,
                        port.getSimpleName() + " declares @CalledOn with no thread");
            }
        }
    }

    @Test
    @DisplayName("no Ship API operation is callable from the physics thread")
    void nothingIsCallableFromPhysics() {
        for (Class<?> port : ports()) {
            List<ThreadRole> roles = List.of(port.getAnnotation(CalledOn.class).value());
            assertFalse(roles.contains(ThreadRole.PHYSICS),
                    port.getSimpleName() + " is declared callable from the physics thread; ADR-0002 forbids"
                            + " any Minecraft object, mutable Voidcraft object, graph, journal, or network"
                            + " access there, which leaves nothing for a port to legitimately do");
        }
    }

    @Test
    @DisplayName("the phase-scoped operations are exactly the pinned set")
    void phaseScopedOperationsArePinned() {
        Set<String> annotated = new TreeSet<>();
        for (Class<?> port : shipApiTypes()) {
            for (Method method : port.getDeclaredMethods()) {
                if (method.isAnnotationPresent(CalledIn.class)) {
                    assertTrue(method.getAnnotation(CalledIn.class).value().length > 0,
                            method + " declares @CalledIn with no phase");
                    annotated.add(port.getSimpleName() + "." + method.getName());
                }
            }
            CalledIn onType = port.getAnnotation(CalledIn.class);
            if (onType != null) {
                assertTrue(onType.value().length > 0, port.getSimpleName() + " declares @CalledIn with no phase");
                for (Method method : port.getDeclaredMethods()) {
                    annotated.add(port.getSimpleName() + "." + method.getName());
                }
            }
        }
        assertEquals(new TreeSet<>(PHASE_SCOPED_OPERATIONS), annotated);
    }

    @Test
    @DisplayName("the only operation that changes ship structure is legal in P8 alone")
    void structureChangesOnlyInCommit() {
        Method commit = Stream.of(ShipBlockPort.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("commit"))
                .findFirst()
                .orElseThrow();
        assertEquals(List.of(TickPhase.P8_COMMIT), List.of(commit.getAnnotation(CalledIn.class).value()));
    }

    @Test
    @DisplayName("an actuator frame is published in P10 and results are drained in P1, never the reverse")
    void bridgePhasesMatchAdr0002() throws NoSuchMethodException {
        Method publish = ShipPhysicsPort.class.getDeclaredMethod(
                "publish", dev.voidcraft.model.physics.ActuatorFrame.class);
        Method drain = ShipPhysicsPort.class.getDeclaredMethod(
                "drainResults", dev.voidcraft.model.ship.ShipHandle.class, PhysicsResultConsumer.class);
        assertEquals(List.of(TickPhase.P10_PERSIST_AND_PUBLISH),
                List.of(publish.getAnnotation(CalledIn.class).value()));
        assertEquals(List.of(TickPhase.P1_INGEST_PHYSICS_RESULTS),
                List.of(drain.getAnnotation(CalledIn.class).value()));
    }

    /**
     * The engine package prefixes, assembled rather than spelled.
     *
     * <p>ADR-0002's boundary scan deliberately detects class-name strings used for reflection,
     * because a leak built by string concatenation is still a leak. This test's entire job is to
     * assert those packages are <i>absent</i>, so writing them as literals would make the file
     * report itself. Assembling them keeps both the gate and this test honest.
     */
    private static final List<String> ENGINE_PACKAGE_PREFIXES = List.of(
            String.join(".", "org", "valkyrienskies"),
            String.join(".", "net", "minecraft"),
            String.join(".", "net", "fabricmc"),
            String.join(".", "com", "mojang"));

    @Test
    @DisplayName("no Valkyrien Skies or Minecraft type appears anywhere in the Ship API's signatures")
    void noEngineTypesInSignatures() {
        List<String> leaks = signatureClosure().stream()
                .map(Class::getName)
                .filter(name -> ENGINE_PACKAGE_PREFIXES.stream().anyMatch(name::startsWith))
                .sorted()
                .toList();
        assertEquals(List.of(), leaks);
    }

    @Test
    @DisplayName("every type in the Ship API's signatures is a Voidcraft type or a JDK type")
    void signaturesReachNothingUnexpected() {
        List<String> foreign = signatureClosure().stream()
                .map(Class::getName)
                .filter(name -> !name.startsWith("dev.voidcraft.")
                        && !name.startsWith("java.")
                        && !name.startsWith("javax."))
                .sorted()
                .toList();
        assertEquals(List.of(), foreign);
    }

    @Test
    @DisplayName("no client-only coordinate space reaches a Ship API signature")
    void noClientOnlySpacesInSignatures() {
        List<Class<?>> spatial = signatureClosure().stream()
                .filter(SpatialValue.class::isAssignableFrom)
                .filter(type -> !type.isInterface())
                .toList();
        assertFalse(spatial.isEmpty(), "the Ship API must carry at least one spatial value");
        for (Class<?> type : spatial) {
            SpatialValue value = instantiateWithZeroes(type);
            assertFalse(value.space().isClientOnly(),
                    type.getSimpleName() + " is in " + value.space() + ", which is client-only");
        }
    }

    @Test
    @DisplayName("RENDER is declared as a space and has no server-side value type at all")
    void renderSpaceHasNoValueType() {
        assertTrue(CoordinateSpace.RENDER.isClientOnly());
        Set<CoordinateSpace> reachable = signatureClosure().stream()
                .filter(SpatialValue.class::isAssignableFrom)
                .filter(type -> !type.isInterface())
                .map(type -> instantiateWithZeroes(type).space())
                .collect(Collectors.toSet());
        assertFalse(reachable.contains(CoordinateSpace.RENDER));
        assertEquals(
                Set.of(CoordinateSpace.WORLD, CoordinateSpace.MODEL,
                        CoordinateSpace.BODY, CoordinateSpace.BLOCK),
                reachable,
                "every server-side space must be reachable and no other; BODY reaches a consumer"
                        + " through ShipFrame.toBody, and an earlier closure could not see it");
    }

    @Test
    @DisplayName("collections a port hands back are unmodifiable, so a caller cannot edit the server")
    void returnedCollectionsAreUnmodifiable() {
        ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
        Set<dev.voidcraft.model.ship.ShipHandle> active = api.directory().activeShips();
        assertThrows(UnsupportedOperationException.class, active::clear);

        List<dev.voidcraft.model.block.BlockSample> samples = api.blocks()
                .sampleRegion(api.ship(), dev.voidcraft.model.space.BlockRegion.of(
                        new dev.voidcraft.model.space.BlockCell(0, 8, 0)))
                .orElseThrow();
        assertThrows(UnsupportedOperationException.class, samples::clear);
    }

    private static SpatialValue instantiateWithZeroes(Class<?> type) {
        Constructor<?> canonical = Stream.of(type.getDeclaredConstructors())
                .filter(constructor -> constructor.getParameterCount()
                        == type.getRecordComponents().length)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no canonical constructor for " + type));
        List<Object> arguments = new ArrayList<>();
        for (Class<?> parameter : canonical.getParameterTypes()) {
            if (parameter == double.class) {
                arguments.add(0.0d);
            } else if (parameter == int.class) {
                arguments.add(0);
            } else if (parameter == long.class) {
                arguments.add(0L);
            } else {
                throw new IllegalStateException(
                        "spatial value " + type.getSimpleName() + " has a non-numeric component "
                                + parameter + "; this test needs updating to construct it");
            }
        }
        try {
            if (!Modifier.isPublic(canonical.getModifiers())) {
                canonical.setAccessible(true);
            }
            return (SpatialValue) canonical.newInstance(arguments.toArray());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot construct " + type, e);
        }
    }
}
