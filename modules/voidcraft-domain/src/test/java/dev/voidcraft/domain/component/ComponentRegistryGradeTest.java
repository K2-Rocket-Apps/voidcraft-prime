package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271: a component's class is chosen once, at registration, and no later mutation can
 * change or drop it. Every path that builds a new record from an old one is exercised, and every
 * record any of them publishes is checked, because a single path that rebuilt a record with the
 * default class would silently turn a capital mount standard the first time it charged.
 */
class ComponentRegistryGradeTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final ShipKey SUCCESSOR = new ShipKey(2L);
    private static final TickStamp TICK = new TickStamp(5L);

    private static ComponentTypeCatalog gradedCatalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        catalog.register(ProbeTypes.probeDescriptor().withSupportedGrades(ComponentGrade.all()));
        catalog.register(ProbeTypes.markerDescriptor());
        return catalog;
    }

    private static ComponentPlacement at(int x) {
        return new ComponentPlacement(new BlockCell(x, 0, 0), new ModelVector(1, 0, 0));
    }

    private static ComponentResult<ComponentRecord> registerProbe(
            ComponentRegistry registry, ComponentGrade grade, int x) {
        return registry.registerGraded(SHIP, ProbeTypes.PROBE, grade, at(x), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, Optional.of(new ProbeExtension(x)), ComponentCause.FIXTURE, TICK);
    }

    @Test
    @DisplayName("a descriptor admits STANDARD by default and must always admit it")
    void descriptorGrades() {
        assertEquals(Set.of(ComponentGrade.STANDARD), ProbeTypes.probeDescriptor().supportedGrades());
        assertTrue(ProbeTypes.probeDescriptor().supports(ComponentGrade.STANDARD));
        assertFalse(ProbeTypes.probeDescriptor().supports(ComponentGrade.CAPITAL));
        assertEquals(ComponentGrade.all(),
                ProbeTypes.probeDescriptor().withSupportedGrades(ComponentGrade.all()).supportedGrades());
        assertThrows(IllegalArgumentException.class,
                () -> ProbeTypes.probeDescriptor().withSupportedGrades(Set.of(ComponentGrade.CAPITAL)));
        assertThrows(IllegalArgumentException.class,
                () -> ProbeTypes.probeDescriptor().withSupportedGrades(Set.of()));
    }

    @Test
    @DisplayName("an unsupported class is refused by name, mints nothing, and publishes nothing")
    void unsupportedGradeIsRefused() {
        ComponentRegistry registry = new ComponentRegistry(gradedCatalog());
        List<ComponentEvent> events = new ArrayList<>();
        registry.addListener(events::add);
        long before = registry.nextKeyValue();

        ComponentResult<ComponentRecord> refused = registry.registerGraded(SHIP, ProbeTypes.MARKER,
                ComponentGrade.LIGHT, at(0), new ComponentHealth(60, 60), ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.FIXTURE, TICK);

        assertFalse(refused.isAvailable());
        assertEquals(ComponentFaultCode.UNSUPPORTED_GRADE, refused.fault().orElseThrow().code());
        assertEquals(before, registry.nextKeyValue(), "a refused class mints no key");
        assertEquals(0, registry.size());
        assertTrue(events.isEmpty());
        assertFalse(registry.dirtyShips().contains(SHIP));

        ComponentCommands commands = new ComponentCommands(registry);
        assertEquals(ComponentFaultCode.UNSUPPORTED_GRADE, commands.registerGraded(ComponentCommandOrigin.SERVER,
                SHIP, ProbeTypes.MARKER, ComponentGrade.CAPITAL, at(0), new ComponentHealth(1, 1),
                ComponentOperatingState.OPERATIONAL, Optional.empty(), ComponentCause.FIXTURE, TICK)
                .fault().orElseThrow().code());
        assertEquals(ComponentFaultCode.UNAUTHORIZED_ORIGIN, commands.registerGraded(ComponentCommandOrigin.CLIENT,
                SHIP, ProbeTypes.PROBE, ComponentGrade.CAPITAL, at(0), new ComponentHealth(1, 1),
                ComponentOperatingState.OPERATIONAL, Optional.of(new ProbeExtension(1)), ComponentCause.FIXTURE, TICK)
                .fault().orElseThrow().code(), "a client cannot choose a class any more than a component");
    }

    @Test
    @DisplayName("the class-less register is STANDARD, exactly as it was")
    void classLessRegisterIsStandard() {
        ComponentRegistry registry = new ComponentRegistry(gradedCatalog());
        ComponentRecord record = registry.register(SHIP, ProbeTypes.PROBE, at(0), new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL, Optional.of(new ProbeExtension(1)), ComponentCause.FIXTURE,
                TICK).orElseThrow();
        assertEquals(ComponentGrade.STANDARD, record.grade());
        ComponentRecord viaCommands = new ComponentCommands(registry).register(ComponentCommandOrigin.SERVER, SHIP,
                ProbeTypes.MARKER, at(1), new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.FIXTURE, TICK).orElseThrow();
        assertEquals(ComponentGrade.STANDARD, viaCommands.grade());
    }

    @Test
    @DisplayName("no update path resets a class: update, relocate, transfer, remove, restore, and every event")
    void everyUpdatePathPreservesTheClass() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            ComponentRegistry registry = new ComponentRegistry(gradedCatalog());
            List<ComponentEvent> events = new ArrayList<>();
            registry.addListener(events::add);
            registry.addCommitListener(events::add);
            ComponentRecord registered = registerProbe(registry, grade, 3).orElseThrow();
            assertEquals(grade, registered.grade());

            ComponentRecord updated = registry.update(registered.key(), SHIP, registered.revision(),
                    registered.health().withCurrent(1), ComponentOperatingState.DEGRADED,
                    Optional.of(new ProbeExtension(99)), ComponentCause.DAMAGE, TICK).orElseThrow();
            assertEquals(grade, updated.grade(), "update");
            assertEquals(grade, registry.get(registered.key()).orElseThrow().grade());

            ComponentRecord relocated = registry.relocate(updated.key(), SHIP, updated.revision(), at(7),
                    ComponentCause.EXPLICIT_MUTATION, TICK).orElseThrow();
            assertEquals(grade, relocated.grade(), "relocate");

            ComponentRecord transferred = registry.transferOwnership(relocated.key(), SHIP, relocated.revision(),
                    SUCCESSOR, ComponentCause.OWNERSHIP_RECONCILIATION, TICK).orElseThrow();
            assertEquals(grade, transferred.grade(), "transferOwnership");
            ComponentRecord remapped = registry.transferOwnership(transferred.key(), SUCCESSOR,
                    transferred.revision(), SHIP, at(9), ComponentCause.OWNERSHIP_RECONCILIATION, TICK).orElseThrow();
            assertEquals(grade, remapped.grade(), "transferOwnership with a placement");
            assertEquals(grade, registry.byCapability(SHIP, ProbeTypes.INSPECTABLE).get(0).grade(), "byCapability");
            assertEquals(grade, registry.recordsOf(SHIP).get(0).grade(), "recordsOf");
            assertEquals(grade, registry.snapshotRecordsAfter(SHIP, Optional.empty(), 8).matches().get(0).grade(),
                    "persistence snapshot");

            List<ComponentRecord> dropped = registry.dropLiveState(SHIP);
            assertEquals(grade, dropped.get(0).grade(), "dropLiveState");
            ComponentRecord restored = registry.restoreShip(SHIP, dropped).orElseThrow().get(0);
            assertEquals(grade, restored.grade(), "restoreShip");

            ComponentRecord removed = registry.remove(restored.key(), SHIP, restored.revision(),
                    ComponentCause.DISCOVERY, TICK).orElseThrow();
            assertEquals(grade, removed.grade(), "remove");

            for (ComponentEvent event : events) {
                if (event instanceof ComponentEvent.Registered registeredEvent) {
                    assertEquals(grade, registeredEvent.record().grade());
                } else if (event instanceof ComponentEvent.Updated updatedEvent) {
                    assertEquals(grade, updatedEvent.before().grade());
                    assertEquals(grade, updatedEvent.after().grade());
                } else if (event instanceof ComponentEvent.OwnershipTransferred transferredEvent) {
                    assertEquals(grade, transferredEvent.before().grade());
                    assertEquals(grade, transferredEvent.after().grade());
                } else if (event instanceof ComponentEvent.Removed removedEvent) {
                    assertEquals(grade, removedEvent.record().grade());
                }
            }
        }
    }

    @Test
    @DisplayName("a restore naming a class the catalog does not support is refused whole, by name")
    void restoreRefusesAnUnsupportedClass() {
        ComponentRegistry graded = new ComponentRegistry(gradedCatalog());
        ComponentRecord capital = registerProbe(graded, ComponentGrade.CAPITAL, 0).orElseThrow();
        ComponentRecord standard = registerProbe(graded, ComponentGrade.STANDARD, 1).orElseThrow();

        ComponentRegistry standardOnly = new ComponentRegistry(ProbeTypes.catalog());
        ComponentResult<List<ComponentRecord>> refused = standardOnly.restoreShip(SHIP, List.of(standard, capital));

        assertEquals(ComponentFaultCode.UNSUPPORTED_GRADE, refused.fault().orElseThrow().code());
        assertEquals(capital.key(), refused.fault().orElseThrow().component().orElseThrow());
        assertEquals(0, standardOnly.size(), "restore is atomic");
    }
}
