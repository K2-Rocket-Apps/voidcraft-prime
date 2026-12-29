package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.transporter.InhibitorMode;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan section 5.8's transport inhibitor (ADR-0152 Amendment 15): rooms by the published topology, never a sphere;
 * reach by class; the three modes; its watts; its mode written in P8 and kept; and its crew told when it fails.
 */
class InhibitorFieldsTest {

    private static final ShipKey SHIP = new ShipKey(3);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(1));
    private static final TickStamp TICK = new TickStamp(1L);
    /** Five rooms in a row along x, five cells each, each joined to the next by a door. */
    private static final int ROOMS = 5;

    private final ComponentRegistry registry;
    private final Map<ComponentKey, Integer> reserved = new HashMap<>();
    private final Map<ComponentKey, Double> served = new HashMap<>();
    private final TransporterSystem system;
    private final List<ComponentKey> offline = new ArrayList<>();
    private long version = 1;
    /** Whether the rooms are numbered from the other end of the row. */
    private boolean numberedAfresh;

    InhibitorFieldsTest() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        TransporterTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        system = new TransporterSystem(registry, new TransporterSystem.PowerPort() {
            @Override
            public void reserve(ShipHandle ship, ComponentKey component, int watts) {
                reserved.merge(component, watts, Integer::sum);
            }

            @Override
            public OptionalDouble served(ShipKey ship, ComponentKey component) {
                Double watts = served.get(component);
                return watts == null ? OptionalDouble.empty() : OptionalDouble.of(watts);
            }
        });
        system.inhibitors().useTopology(ship -> Optional.of(topology()));
        system.inhibitors().onOffline((ship, inhibitor) -> offline.add(inhibitor));
    }

    private CompartmentPublishedView topology() {
        Map<CompartmentId, CompartmentAggregates> rooms = new LinkedHashMap<>();
        Map<ConnectionId, CompartmentConnection> doors = new LinkedHashMap<>();
        for (int room = 1; room <= ROOMS; room++) {
            rooms.put(number(room), new CompartmentAggregates(25, 20, false,
                    new BlockCell((room - 1) * 5, 1, 0)));
            if (room > 1) {
                ConnectionId door = new ConnectionId(room);
                doors.put(door, new CompartmentConnection(door, ConnectionKind.DOOR, true, 1,
                        List.of(new BlockCell((room - 1) * 5, 1, 9)), false,
                        List.of(number(room - 1), number(room)), false));
            }
        }
        return new CompartmentPublishedView(SHIP, version, true, false, rooms, doors,
                cell -> cell.y() >= 1 && cell.y() <= 3 && cell.x() >= 0 && cell.x() < ROOMS * 5 && cell.z() >= 0
                        && cell.z() < 5 ? Optional.of(number(cell.x() / 5 + 1)) : Optional.empty());
    }

    /** The number the topology gives the nth room of the row. */
    private CompartmentId number(int room) {
        return new CompartmentId(numberedAfresh ? ROOMS + 1 - room : room);
    }

    /** An inhibitor on the wall at z = -1 of the room holding x, looking north into it (+z). */
    private ComponentRecord inhibitor(ComponentGrade grade, int x) {
        return registry.registerGraded(SHIP, TransporterTypes.INHIBITOR, grade,
                new ComponentPlacement(new BlockCell(x, 2, -1), new ModelVector(0, 0, 1)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, Optional.empty(), ComponentCause.EXPLICIT_MUTATION, TICK)
                .orElseThrow();
    }

    private void powerAll() {
        system.declareDemand(HANDLE);
        reserved.forEach((key, watts) -> served.put(key, (double) watts));
        system.step(SHIP);
    }

    private static ModelPoint in(int room) {
        return new ModelPoint((room - 1) * 5 + 2.5, 1.0, 2.5);
    }

    @Test
    @DisplayName("a LIGHT inhibitor protects its room, a STANDARD one room beyond, a CAPITAL two:"
            + " rooms, never a sphere")
    void reachByClass() {
        inhibitor(ComponentGrade.LIGHT, 2);
        powerAll();
        assertTrue(system.inhibited(SHIP, in(1)));
        assertFalse(system.inhibited(SHIP, in(2)), "LIGHT: its own room only");
        assertFalse(system.inhibited(SHIP, new ModelPoint(2.5, 1.0, -3.0)), "no room, nothing covered");
        inhibitor(ComponentGrade.STANDARD, 12);
        powerAll();
        assertTrue(system.inhibited(SHIP, in(2)));
        assertTrue(system.inhibited(SHIP, in(3)));
        assertTrue(system.inhibited(SHIP, in(4)));
        assertFalse(system.inhibited(SHIP, in(5)), "STANDARD: one room beyond its own");
        ComponentRecord capital = inhibitor(ComponentGrade.CAPITAL, 2);
        powerAll();
        assertEquals(3, system.inhibitors().roomsOf(SHIP, capital.key()).size(), "its room and two beyond");
    }

    @Test
    @DisplayName("its watts are 60, 150 and 400 by class, reserved only while it is not OFF and served before it works")
    void watts() {
        ComponentRecord light = inhibitor(ComponentGrade.LIGHT, 2);
        ComponentRecord standard = inhibitor(ComponentGrade.STANDARD, 7);
        ComponentRecord capital = inhibitor(ComponentGrade.CAPITAL, 12);
        system.declareDemand(HANDLE);
        assertEquals(60, reserved.get(light.key()));
        assertEquals(150, reserved.get(standard.key()));
        assertEquals(400, reserved.get(capital.key()));
        system.step(SHIP);
        assertFalse(system.inhibited(SHIP, in(1)), "not served yet");
        served.put(light.key(), 59.0);
        assertFalse(system.inhibited(SHIP, in(1)), "short of its watts");
        served.put(light.key(), 60.0);
        assertTrue(system.inhibited(SHIP, in(1)));
    }

    @Test
    @DisplayName("HOSTILE_ONLY refuses a hostile transport, LOCKDOWN everyone, OFF nobody; the mode is written in P8")
    void modes() {
        ComponentRecord inhibitor = inhibitor(ComponentGrade.STANDARD, 7);
        powerAll();
        assertEquals(InhibitorMode.HOSTILE_ONLY, InhibitorFields.modeOf(inhibitor), "no extension: the default");
        assertTrue(system.inhibited(SHIP, in(2), false));
        assertFalse(system.inhibited(SHIP, in(2), true), "the ship's own transports pass HOSTILE_ONLY");
        assertEquals(Optional.empty(), system.inhibitors().request(SHIP, inhibitor.key(), InhibitorMode.LOCKDOWN));
        assertFalse(system.inhibited(SHIP, in(2), true), "asked in P3, not yet written");
        assertEquals(Optional.of(InhibitorMode.HOSTILE_ONLY), system.inhibitors().activeIn(SHIP, new CompartmentId(2)),
                "Amendment 18: the ripple's mode over its room");
        assertEquals(Optional.empty(), system.inhibitors().activeIn(SHIP, new CompartmentId(9)), "not its room");
        system.inhibitors().commit(SHIP, TICK);
        ComponentRecord locked = registry.get(inhibitor.key(), SHIP).orElseThrow();
        assertEquals(InhibitorMode.LOCKDOWN, InhibitorFields.modeOf(locked));
        assertEquals(Optional.of(InhibitorMode.LOCKDOWN), system.inhibitors().activeIn(SHIP, new CompartmentId(2)));
        assertTrue(system.inhibited(SHIP, in(2), true), "LOCKDOWN refuses her own crew too");
        system.inhibitors().request(SHIP, inhibitor.key(), InhibitorMode.OFF);
        system.inhibitors().commit(SHIP, TICK);
        reserved.clear();
        system.declareDemand(HANDLE);
        assertFalse(reserved.containsKey(inhibitor.key()), "OFF draws nothing");
        assertFalse(system.inhibited(SHIP, in(2), false), "OFF refuses nobody");
        assertEquals(Optional.empty(), system.inhibitors().activeIn(SHIP, new CompartmentId(2)), "OFF: no ripple");
        assertEquals(Optional.of(TransportFaultCode.NO_INHIBITOR),
                system.inhibitors().request(SHIP, new ComponentKey(999), InhibitorMode.OFF));
    }

    @Test
    @DisplayName("an inhibitor that was working and fails tells its crew once; one switched OFF does not")
    void offline() {
        ComponentRecord inhibitor = inhibitor(ComponentGrade.STANDARD, 7);
        powerAll();
        assertTrue(offline.isEmpty());
        served.put(inhibitor.key(), 0.0);
        system.step(SHIP);
        assertEquals(List.of(inhibitor.key()), offline);
        system.step(SHIP);
        assertEquals(1, offline.size(), "told once, not every tick");
        powerAll();
        system.inhibitors().request(SHIP, inhibitor.key(), InhibitorMode.OFF);
        system.inhibitors().commit(SHIP, TICK);
        system.step(SHIP);
        assertEquals(1, offline.size(), "switching it off is not a failure");
    }

    @Test
    @DisplayName("its coverage follows the topology when its version moves")
    void followsTopology() {
        inhibitor(ComponentGrade.LIGHT, 2);
        powerAll();
        assertTrue(system.inhibited(SHIP, in(1)));
        version = 2;
        system.inhibitors().useTopology(ship -> Optional.empty());
        assertFalse(system.inhibited(SHIP, in(1)), "no published topology, no room protected");
    }

    @Test
    @DisplayName("Issue #473: its coverage follows rooms numbered afresh at the same topology version")
    void followsRoomsNumberedAfresh() {
        ComponentRecord inhibitor = inhibitor(ComponentGrade.STANDARD, 2);
        powerAll();
        assertEquals(Set.of(number(1), number(2)), Set.copyOf(system.inhibitors().roomsOf(SHIP, inhibitor.key())));
        numberedAfresh = true;
        assertEquals(Set.of(new CompartmentId(5), new CompartmentId(4)),
                Set.copyOf(system.inhibitors().roomsOf(SHIP, inhibitor.key())), "the same two rooms, by their new ids");
        assertEquals(Optional.of(InhibitorMode.HOSTILE_ONLY), system.inhibitors().activeIn(SHIP, number(1)),
                "the ripple is drawn in her room");
        assertEquals(Optional.empty(), system.inhibitors().activeIn(SHIP, number(5)),
                "and not in the room that has her old number");
        assertTrue(system.inhibited(SHIP, in(2)));
        assertFalse(system.inhibited(SHIP, in(4)));
    }

    @Test
    @DisplayName("the extension round-trips its one byte, and an unknown byte is refused")
    void codec() {
        InhibitorExtensionCodec codec = new InhibitorExtensionCodec();
        for (InhibitorMode mode : InhibitorMode.values()) {
            assertEquals(new InhibitorExtension(mode),
                    codec.decode(codec.encode(new InhibitorExtension(mode)), InhibitorExtension.SCHEMA_VERSION));
        }
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[] {9},
                InhibitorExtension.SCHEMA_VERSION));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[] {0}, 2));
    }
}
