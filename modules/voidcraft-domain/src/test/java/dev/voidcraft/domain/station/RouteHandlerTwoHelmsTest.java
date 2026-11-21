package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationFixtures;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #42's two-Helm case through the real station pipeline (ADR-0169 D6): two officers at two Helm consoles of
 * one ship both plan and compare, but only the one holding the Helm's lease confirms the route; a Tactical seat
 * cannot; and a reviewed route the server would no longer plan is SUPERSEDED.
 */
class RouteHandlerTwoHelmsTest {

    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey RELIEF = new ActorKey(8);
    private static final ActorKey GUNNER = new ActorKey(9);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey RELIEF_SESSION = new SessionKey(200, 1);
    private static final SessionKey GUNNER_SESSION = new SessionKey(300, 1);

    private final ShipKey ship = NavigationFixtures.SHIP;
    private final ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL.next());
    private final NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationDescriptor helm;
    private StationDescriptor secondHelm;
    private StationDescriptor tactical;
    private long tick = 1L;
    private long sequence;

    @BeforeEach
    void setUp() {
        StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
        StationRegistry stations = new StationRegistry();
        protocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new RouteHandler(rig.service));
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.NAV_SET_ROUTE)) {
                bus.register(StationTestSupport.unexercised(kind));
            }
        }
        bus.start();
        protocol.observe(handle);
        helm = stations.bind(ship, StationRoles.HELM, StationTestSupport.BRIDGE, ControlSharing.EXCLUSIVE, stamp());
        secondHelm = stations.bind(ship, StationRoles.HELM, new BlockCell(4, 0, 0), ControlSharing.EXCLUSIVE,
                stamp());
        tactical = stations.bind(ship, StationRoles.TACTICAL, new BlockCell(2, 0, 0), ControlSharing.SHARED, stamp());
        crew.place(PILOT, StationTestSupport.BRIDGE);
        crew.place(RELIEF, new BlockCell(4, 0, 0));
        crew.place(GUNNER, new BlockCell(2, 0, 0));
        rig.placeNear(ship, NavigationFixtures.EARTH, 0);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station, boolean lease) {
        protocol.openSession(key, actor, handle, station.id(), StationAccessMode.PHYSICAL, stamp()).orElseThrow();
        if (lease) {
            protocol.acquire(key, stamp()).orElseThrow();
        }
    }

    private CommandAcknowledgement send(SessionKey session, StationDescriptor station, CommandPayload payload) {
        TickStamp now = stamp();
        CommandAcknowledgement submitted = bus.submit(new CommandEnvelope(session, ++sequence,
                StationCommandKinds.NAV_SET_ROUTE, handle, station.id(), CommandTarget.NONE, payload), now);
        if (submitted.status() != CommandStatus.ACCEPTED) {
            return submitted;
        }
        List<CommandAcknowledgement> drained = bus.drain(now);
        return drained.get(drained.size() - 1);
    }

    private CommandPayload.RoutePayload reviewed(CelestialKey destination, RoutePreference preference) {
        RoutePlan plan = rig.service.plan(ship, destination, preference).plan().orElseThrow();
        return new CommandPayload.RoutePayload(Optional.of(destination), preference,
                rig.service.catalog().revision(), plan.digest());
    }

    @Test
    @DisplayName("both Helms compare the same routes; only the leaseholder's confirmation sets the ship's plan")
    void onlyTheLeaseholderConfirms() {
        seat(PILOT_SESSION, PILOT, helm, true);
        seat(RELIEF_SESSION, RELIEF, secondHelm, false);
        CommandPayload.RoutePayload safest = reviewed(NavigationFixtures.BARNARD, RoutePreference.SAFEST);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE, send(RELIEF_SESSION, secondHelm, safest).reason()
                .orElseThrow(), "the relief at the second Helm may look but not confirm");
        assertTrue(rig.service.plans().of(ship).isEmpty());
        assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helm, safest).status());
        assertEquals(safest.routeDigest(), rig.service.plans().of(ship).orElseThrow().plan().digest(),
                "the plan the server keeps is the route the pilot reviewed");
        seat(GUNNER_SESSION, GUNNER, tactical, true);
        assertEquals(StationFaultCode.NO_PERMISSION, send(GUNNER_SESSION, tactical,
                CommandPayload.RoutePayload.clear()).reason().orElseThrow(), "Tactical does not hold NAVIGATION");
        assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helm, CommandPayload.RoutePayload.clear()).status());
        assertTrue(rig.service.plans().of(ship).isEmpty());
    }

    @Test
    @DisplayName("a stale revision, a different route, and an uncharted or invented place are each refused")
    void refusals() {
        seat(PILOT_SESSION, PILOT, helm, true);
        CommandPayload.RoutePayload fastest = reviewed(NavigationFixtures.BARNARD, RoutePreference.FASTEST);
        assertEquals(StationFaultCode.SUPERSEDED, send(PILOT_SESSION, helm, new CommandPayload.RoutePayload(
                fastest.destination(), fastest.preference(), fastest.catalogRevision() + 1,
                fastest.routeDigest())).reason().orElseThrow(), "the charts changed since it was reviewed");
        assertEquals(StationFaultCode.SUPERSEDED, send(PILOT_SESSION, helm, new CommandPayload.RoutePayload(
                fastest.destination(), RoutePreference.SAFEST, fastest.catalogRevision(),
                fastest.routeDigest())).reason().orElseThrow(), "the safest route is not the reviewed one");
        for (CelestialKey nowhere : List.of(NavigationFixtures.TESSALY, NavigationFixtures.key("invented"))) {
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE, send(PILOT_SESSION, helm,
                    new CommandPayload.RoutePayload(Optional.of(nowhere), RoutePreference.FASTEST,
                            rig.service.catalog().revision(), 0L)).reason().orElseThrow(),
                    "one merged code: a refusal never says whether an uncharted place exists");
        }
        assertTrue(rig.service.plans().of(ship).isEmpty(), "nothing was confirmed");
    }
}
