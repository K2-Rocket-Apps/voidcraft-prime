package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.VesselBinding;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D11 through the service: a vessel is a tracked reference to a ship that exists. What each observer is told,
 * on the bytes, what the binding survives, and what a ship outside the envelope does.
 */
class SpaceSkyServiceVesselTest {

    private static final ActorKey NEAR = new ActorKey(21);
    private static final ActorKey FAR = new ActorKey(22);
    private static final ActorKey CREW = new ActorKey(23);
    private static final CelestialKey HARNESS = new CelestialKey("voidcraft", "harness");
    private static final CelestialKey GHOST = new CelestialKey("voidcraft", "ghost_vessel");
    private static final ShipKey SHIP = new ShipKey(5);
    private static final SpaceSkyService.ObjectsPin PIN = new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1,
            true);
    private static final SkyProjectionCodec CODEC = new SkyProjectionCodec();

    private SpaceSkyService service;
    private long tick;
    private final Map<ActorKey, ByteArrayOutputStream> wire = new HashMap<>();

    private static VesselPose pose(double x) {
        return new VesselPose(new WorldPoint(x, 128.5, 0.5), 6.0);
    }

    private static ContentContents pack(VesselDeclaration... vessels) {
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(), List.of(),
                List.of(), List.of(), List.of(), ContentTuning.none(), ContentLimits.standard(), List.of(vessels));
    }

    private static VesselDeclaration harness() {
        return new VesselDeclaration(HARNESS, SkyAppearance.VESSEL_HULL);
    }

    @BeforeEach
    void setUp() {
        service = SpaceSkyService.standard();
        service.boot(Optional.empty(), new TickStamp(0));
        service.applyContent(pack(harness()), PIN, List.of(), List.of(), List.of(), new TickStamp(0));
        tick = 1;
    }

    private Optional<SkyProjection> observe(ActorKey observer, WorldPoint at, Optional<ShipKey> aboard) {
        Optional<SkyProjection> sky = service.observe(observer, at, new TickStamp(tick), aboard);
        sky.ifPresent(sent -> wire.computeIfAbsent(observer, unused -> new ByteArrayOutputStream())
                .writeBytes(CODEC.encode(sent)));
        tick++;
        return sky;
    }

    private void observeFor(int ticks, ActorKey observer, WorldPoint at, Optional<ShipKey> aboard) {
        for (int i = 0; i < ticks; i++) {
            observe(observer, at, aboard);
        }
    }

    private boolean heard(ActorKey observer) {
        byte[] bytes = wire.getOrDefault(observer, new ByteArrayOutputStream()).toByteArray();
        byte[] needle = "harness".getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i + needle.length <= bytes.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (bytes[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean told(Optional<SkyProjection> sky) {
        return sky.orElseThrow().bodies().stream().anyMatch(body -> body.key().equals(HARNESS));
    }

    private Optional<SkyProjection> firstSkyAt(ActorKey observer, WorldPoint at) {
        service.leave(observer, new TickStamp(tick));
        return observe(observer, at, Optional.empty());
    }

    @Test
    @DisplayName("a bound ship that resolves is told to an observer within 20 km and not to one beyond")
    void nakedEyeRange() {
        assertEquals(VesselRegistry.Bind.BOUND, service.bindVessel(HARNESS, SHIP));
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        assertTrue(told(firstSkyAt(NEAR, new WorldPoint(19_999.5, 128.5, 0.5))));
        assertTrue(told(firstSkyAt(NEAR, new WorldPoint(20_000.5, 128.5, 0.5))));
        assertFalse(told(firstSkyAt(FAR, new WorldPoint(20_001.5, 128.5, 0.5))));
        assertFalse(told(firstSkyAt(FAR, new WorldPoint(-30_000.5, 128.5, 0.5))));
        assertFalse(heard(FAR), "the far observer's bytes never name the vessel");
    }

    @Test
    @DisplayName("the crew aboard a ship are never sent it, in 200 ticks of bytes, while another observer is")
    void crewNeverHearOfTheirOwnShip() {
        service.bindVessel(HARNESS, SHIP);
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        for (int i = 0; i < 200; i++) {
            observe(CREW, new WorldPoint(0.5 + (i % 7), 128.5, 0.5), Optional.of(SHIP));
            observe(NEAR, new WorldPoint(3_000.5, 128.5, 0.5), Optional.empty());
        }
        assertFalse(heard(CREW), "never, near or far, in any sky they were sent");
        assertTrue(heard(NEAR));
        assertTrue(wire.get(CREW).size() > 0, "the crew were sent skies, just not that entry");
    }

    @Test
    @DisplayName("stepping aboard drops the entry from the next sky within the resend gap, and stepping off "
            + "brings it back")
    void boardingAndLeaving() {
        service.bindVessel(HARNESS, SHIP);
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        observeFor(30, NEAR, new WorldPoint(500.5, 128.5, 0.5), Optional.empty());
        assertTrue(heard(NEAR));
        Optional<SkyProjection> aboard = Optional.empty();
        for (int i = 0; i < 12 && aboard.isEmpty(); i++) {
            aboard = observe(NEAR, new WorldPoint(500.5, 128.5, 0.5), Optional.of(SHIP));
        }
        assertFalse(told(aboard), "the first sky after boarding, within 12 ticks, does not have it");
        Optional<SkyProjection> off = Optional.empty();
        for (int i = 0; i < 12 && off.isEmpty(); i++) {
            off = observe(NEAR, new WorldPoint(500.5, 128.5, 0.5), Optional.empty());
        }
        assertTrue(told(off));
    }

    @Test
    @DisplayName("a pose outside the envelope untracks the ship and is counted, and it returns when it is inside")
    void outsideTheEnvelope() {
        service.bindVessel(HARNESS, SHIP);
        double beyond = SectorLayout.standard().envelopeMetres() + 10.0;
        service.trackVessels(Map.of(SHIP, new VesselPose(new WorldPoint(beyond, 128.5, 0.5), 6.0)),
                new TickStamp(tick));
        assertEquals(1, service.vesselsOutsideEnvelope());
        assertFalse(service.trackingVessels());
        assertFalse(told(firstSkyAt(NEAR, new WorldPoint(beyond - 500.0, 128.5, 0.5))));
        assertEquals(List.of(new VesselBinding(HARNESS, SHIP)), service.vesselBindingSnapshot(),
                "outside the envelope is not unbinding");
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        assertEquals(0, service.vesselsOutsideEnvelope());
        assertTrue(service.trackingVessels());
    }

    @Test
    @DisplayName("unbinding removes the entry from the next sky promptly, and rebinding brings it back")
    void unbindAndRebind() {
        service.bindVessel(HARNESS, SHIP);
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        observeFor(30, NEAR, new WorldPoint(3_000.5, 128.5, 0.5), Optional.empty());
        assertTrue(service.unbindVessel(HARNESS));
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        Optional<SkyProjection> gone = Optional.empty();
        for (int i = 0; i < 12 && gone.isEmpty(); i++) {
            gone = observe(NEAR, new WorldPoint(3_000.5, 128.5, 0.5), Optional.empty());
        }
        assertFalse(told(gone));
        assertEquals(List.of(), service.vesselBindingSnapshot());
        assertEquals(VesselRegistry.Bind.BOUND, service.bindVessel(HARNESS, SHIP));
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        Optional<SkyProjection> back = Optional.empty();
        for (int i = 0; i < 12 && back.isEmpty(); i++) {
            back = observe(NEAR, new WorldPoint(3_000.5, 128.5, 0.5), Optional.empty());
        }
        assertTrue(told(back));
    }

    @Test
    @DisplayName("a ship that stops resolving leaves the sky and keeps its binding, and nothing throws")
    void shipGoesAway() {
        service.bindVessel(HARNESS, SHIP);
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        observeFor(30, NEAR, new WorldPoint(3_000.5, 128.5, 0.5), Optional.empty());
        service.trackVessels(Map.of(), new TickStamp(tick));
        Optional<SkyProjection> gone = Optional.empty();
        for (int i = 0; i < 12 && gone.isEmpty(); i++) {
            gone = observe(NEAR, new WorldPoint(3_000.5, 128.5, 0.5), Optional.empty());
        }
        assertFalse(told(gone));
        assertEquals(Set.of(SHIP), service.boundVessels(), "the runtime keeps asking for it");
        assertEquals(List.of(new VesselBinding(HARNESS, SHIP)), service.vesselBindingSnapshot());
        service.trackVessels(Map.of(SHIP, pose(40.5)), new TickStamp(tick));
        Optional<SkyProjection> back = Optional.empty();
        for (int i = 0; i < 12 && back.isEmpty(); i++) {
            back = observe(NEAR, new WorldPoint(3_000.5, 128.5, 0.5), Optional.empty());
        }
        assertTrue(told(back));
    }

    @Test
    @DisplayName("a binding restored from a snapshot is tracked as soon as its pose arrives, and an undeclared "
            + "vessel's binding is kept and refused for rebinding")
    void restoredBindings() {
        SpaceSkyService restored = SpaceSkyService.standard();
        restored.boot(Optional.empty(), new TickStamp(0));
        restored.applyContent(pack(harness()), PIN, List.of(), List.of(),
                List.of(new VesselBinding(HARNESS, SHIP), new VesselBinding(GHOST, new ShipKey(9))),
                new TickStamp(0));
        assertEquals(Set.of(SHIP), restored.boundVessels(), "the undeclared one's ship is not read each pass");
        assertFalse(restored.trackingVessels(), "nothing resolved yet");
        restored.trackVessels(Map.of(SHIP, pose(0.5), new ShipKey(9), pose(9.5)), new TickStamp(tick));
        assertTrue(restored.trackingVessels());
        assertEquals(2, restored.vesselBindingSnapshot().size(), "the undeclared one is kept");
        assertEquals(VesselRegistry.Bind.UNDECLARED, restored.bindVessel(GHOST, new ShipKey(10)));
    }

    @Test
    @DisplayName("the version the runtime writes the file on moves with a bind and an unbind, and not with a pose")
    void stateVersionMovesWithABinding() {
        long start = service.stateVersion();
        service.bindVessel(HARNESS, SHIP);
        long bound = service.stateVersion();
        assertTrue(bound > start);
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        service.trackVessels(Map.of(SHIP, pose(90.5)), new TickStamp(tick));
        assertEquals(bound, service.stateVersion(), "a ship moving is not state");
        service.unbindVessel(HARNESS);
        assertTrue(service.stateVersion() > bound);
    }

    @Test
    @DisplayName("the vessel report names each declared vessel, its ship and whether it resolves")
    void report() {
        service.bindVessel(HARNESS, SHIP);
        assertEquals(1, service.vesselStatus().size());
        assertFalse(service.vesselStatus().get(0).resolved());
        service.trackVessels(Map.of(SHIP, pose(0.5)), new TickStamp(tick));
        assertTrue(service.vesselStatus().get(0).resolved());
        assertEquals(Optional.of(SHIP), service.vesselStatus().get(0).ship());
    }

    @Test
    @DisplayName("objects near lists a tracked vessel with its binding, told as the sky would tell it, and a hidden "
            + "anomaly as hidden")
    void inspection() {
        service.bindVessel(HARNESS, SHIP);
        service.trackVessels(Map.of(SHIP, pose(400.5)), new TickStamp(tick));
        SpaceSkyService.NearbyReport near = service.objectsNear(new WorldPoint(0.5, 128.5, 0.5), 1_000, 10, tick,
                Optional.empty(), Optional.empty());
        SpaceSkyService.NearbyObject vessel = near.objects().stream().filter(object -> object.key().equals(HARNESS))
                .findFirst().orElseThrow();
        assertEquals("vessel", vessel.kind());
        assertTrue(vessel.projected());
        assertTrue(vessel.note().contains(SHIP.toString()), vessel.note());
        List<String> lines = service.inspect(HARNESS, new WorldPoint(0.5, 128.5, 0.5), tick);
        assertTrue(lines.stream().anyMatch(line -> line.contains(SHIP.toString())), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("resolves")), lines.toString());
    }

    @Test
    @DisplayName("objects near, run by a player aboard the ship, does not call their own hull told, as the sky does "
            + "not (review minor 6)")
    void inspectionAsTheCrew() {
        service.bindVessel(HARNESS, SHIP);
        service.trackVessels(Map.of(SHIP, pose(400.5)), new TickStamp(tick));
        WorldPoint here = new WorldPoint(0.5, 128.5, 0.5);
        SpaceSkyService.NearbyObject asConsole = service.objectsNear(here, 1_000, 10, tick, Optional.empty(),
                Optional.empty()).objects().stream().filter(object -> object.key().equals(HARNESS)).findFirst()
                .orElseThrow();
        assertTrue(asConsole.projected());
        SpaceSkyService.NearbyObject asCrew = service.objectsNear(here, 1_000, 10, tick, Optional.of(CREW),
                Optional.of(SHIP)).objects().stream().filter(object -> object.key().equals(HARNESS)).findFirst()
                .orElseThrow();
        assertFalse(asCrew.projected(), "the real sky leaves it out for them");
        assertTrue(asCrew.note().contains("aboard"), asCrew.note());
        assertFalse(service.observe(CREW, here, new TickStamp(tick), Optional.of(SHIP)).orElseThrow().bodies().stream()
                .anyMatch(body -> body.key().equals(HARNESS)), "and the listing agrees with the sky it describes");
        SpaceSkyService.NearbyObject asNeighbour = service.objectsNear(here, 1_000, 10, tick, Optional.of(NEAR),
                Optional.empty()).objects().stream().filter(object -> object.key().equals(HARNESS)).findFirst()
                .orElseThrow();
        assertTrue(asNeighbour.projected());
    }
}
