package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.space.SpaceObjectsCodec;
import dev.voidcraft.persistence.space.SpaceObjectsSnapshot;
import dev.voidcraft.replication.space.SolSeed;
import dev.voidcraft.replication.space.SpaceSkyService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D8, D9 and D11 across a restart, through the bytes {@code space-objects.dat} holds: what the service
 * snapshots goes through the schema 3 codec and back into a new service, and every observer is told what they were,
 * and nobody else. Alone in this module because the replication tests cannot see the persistence codec.
 */
class SpaceDiscoveryRestartTest {

    private static final ActorKey ALICE = new ActorKey(11);
    private static final ActorKey BOB = new ActorKey(12);
    private static final CelestialKey ION = new CelestialKey("voidcraft", "ion_current");
    private static final CelestialKey CURRENT = new CelestialKey("voidcraft", "cradle_current");
    private static final CelestialKey HARNESS = new CelestialKey("voidcraft", "harness");
    private static final ShipKey SHIP = new ShipKey(5);
    private static final SpaceSkyService.ObjectsPin PIN = new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1,
            true);
    private static final WorldPoint FIELD_CENTRE = new WorldPoint(150_000.5, 128.5, 400.5);
    private static final WorldPoint OUTSIDE = new WorldPoint(150_000.5, 128.5, 700.5);
    private static final VesselPose POSE = new VesselPose(new WorldPoint(150_000.5, 128.5, 3_400.5), 6.0);

    private static ContentContents pack() {
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                List.of(new ContentType(ION, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, 8_000,
                        OptionalLong.empty())),
                List.of(), List.of(), List.of(new CuratedObject(CURRENT, ION, 150_000, 128, 400, 96)),
                ContentTuning.none(), ContentLimits.standard(),
                List.of(new VesselDeclaration(HARNESS, SkyAppearance.VESSEL_HULL)));
    }

    private static SpaceSkyService service(SpaceObjectsSnapshot saved) {
        SpaceSkyService service = SpaceSkyService.standard();
        service.boot(Optional.empty(), new TickStamp(0));
        if (saved == null) {
            service.applyContent(pack(), PIN, List.of(), List.of(), List.of(), new TickStamp(0));
        } else {
            service.applyContent(pack(), PIN, saved.states(), saved.discoveries(), saved.bindings(),
                    new TickStamp(0));
        }
        return service;
    }

    private static boolean told(SpaceSkyService service, ActorKey who, WorldPoint at, long tick, CelestialKey key) {
        return service.observe(who, at, new TickStamp(tick), Optional.empty()).orElseThrow().bodies().stream()
                .anyMatch(body -> body.key().equals(key));
    }

    @Test
    @DisplayName("a discovery and a binding go through schema 3 bytes and back: Alice is told at once, Bob is not, "
            + "and the vessel is bound and tracked on its next pose")
    void throughTheBytes() {
        SpaceSkyService before = service(null);
        assertTrue(told(before, ALICE, FIELD_CENTRE, 1, CURRENT), "entering the field is a discovery");
        assertFalse(told(before, BOB, OUTSIDE, 1, CURRENT), "Bob has not been in the field");
        assertEquals(VesselRegistry.Bind.BOUND, before.bindVessel(HARNESS, SHIP));
        before.trackVessels(Map.of(SHIP, POSE), new TickStamp(2));

        SpaceObjectsCodec codec = new SpaceObjectsCodec();
        SpaceObjectsSnapshot written = SpaceObjectsSnapshot.of(before.layout(), PIN.spaceSeed(), PIN.generation())
                .withRecords(before.stateSnapshot(), before.discoverySnapshot(), before.vesselBindingSnapshot());
        byte[] bytes = codec.encode(written);
        SpaceObjectsSnapshot read = codec.decode(bytes);
        assertEquals(written, read);
        assertEquals(1, read.discoveries().size());
        assertEquals(1, read.bindings().size());

        SpaceSkyService after = service(read);
        assertEquals(Set.of(SHIP), after.boundVessels(), "the binding came back");
        assertFalse(after.trackingVessels(), "and is not tracked until its ship is read again");
        assertTrue(told(after, ALICE, OUTSIDE, 1, CURRENT), "Alice is told at the first sky");
        assertFalse(told(after, BOB, OUTSIDE, 1, CURRENT), "Bob still is not");
        after.trackVessels(Map.of(SHIP, POSE), new TickStamp(2));
        assertTrue(after.trackingVessels());
        assertTrue(told(after, ALICE, new WorldPoint(150_000.5, 128.5, 2_400.5), 20, HARNESS));
        assertEquals(before.discoverySnapshot(), after.discoverySnapshot());
        assertEquals(before.vesselBindingSnapshot(), after.vesselBindingSnapshot());
    }
}
