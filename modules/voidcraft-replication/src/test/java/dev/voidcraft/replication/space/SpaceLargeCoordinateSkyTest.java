package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #38 slice 4, "large coordinates": an object far from the origin is told to an observer beside it with the
 * direction and the apparent size the exact arithmetic gives, on the server and after the wire's single-precision
 * floats, and a position past the sector envelope is told nothing, without an error. The client's scene is built from
 * directions and sizes only (no coordinate reaches it), so what it draws cannot depend on how far from the origin the
 * observer is: this is the one place a far coordinate could matter.
 */
class SpaceLargeCoordinateSkyTest {

    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final SpaceSkyService.ObjectsPin PIN =
            new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G2, true);
    private static final ActorKey OBSERVER = new ActorKey(5);

    /** A rock's place and the observer's offset from it: the rock's x, y and z, then the observer's dx, dy and dz. */
    private record Spot(String id, long x, long y, long z, double dx, double dy, double dz) {
    }

    private static final List<Spot> SPOTS = List.of(
            new Spot("two_million_x", 2_000_000L, 128L, 1_000L, -300.0, 40.0, 25.0),
            new Spot("two_million_z", 1_000L, 128L, 2_000_000L, 120.0, -60.0, -280.0),
            new Spot("negative_x", -2_000_000L, 128L, -1_000L, 250.0, 10.0, 90.0),
            new Spot("envelope_edge", 6_499_000L, 128L, -6_499_000L, -200.0, 0.0, 200.0));

    private static ContentContents pack(List<CuratedObject> curated) {
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                List.of(new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                        OptionalLong.empty())),
                List.of(), List.of(), curated, ContentTuning.none(), ContentLimits.standard());
    }

    @Test
    @DisplayName("a rock 2,000,000 m out on either axis, behind the origin, and at the envelope's edge is told in the "
            + "exact direction and size, in doubles and after the wire's floats")
    void farObjectsAreTold() {
        List<CuratedObject> curated = new ArrayList<>();
        for (Spot spot : SPOTS) {
            curated.add(new CuratedObject(new CelestialKey("voidcraft", spot.id()), ROCK, spot.x(), spot.y(), spot.z(),
                    24));
        }
        SpaceSkyService service = SpaceSkyService.standard();
        service.boot(Optional.empty(), new TickStamp(0));
        var report = service.applyContent(pack(curated), PIN, List.of(), List.of(), List.of(), new TickStamp(0));
        assertEquals(List.of(), report.refusals(), "a rock inside the envelope is admitted wherever it is");
        SkyProjectionCodec codec = new SkyProjectionCodec();
        long tick = 1;
        int next = 0;
        for (Spot spot : SPOTS) {
            // A fresh observer for each place: the projector throttles how often one is told again (32 m, 10 ticks).
            ActorKey observer = new ActorKey(100 + next++);
            WorldPoint centre = new WorldPoint(spot.x() + 0.5, spot.y() + 0.5, spot.z() + 0.5);
            WorldPoint at = new WorldPoint(centre.x() + spot.dx(), centre.y() + spot.dy(), centre.z() + spot.dz());
            Optional<SkyProjection> sent = service.observe(observer, at, new TickStamp(tick++), Optional.empty());
            assertTrue(sent.isPresent(), spot.id() + ": a first sky is sent");
            CelestialProjection told = sent.get().bodies().stream()
                    .filter(body -> body.key().path().equals(spot.id())).findFirst().orElseThrow();
            double distance = Math.sqrt(spot.dx() * spot.dx() + spot.dy() * spot.dy() + spot.dz() * spot.dz());
            double ex = -spot.dx() / distance;
            double ey = -spot.dy() / distance;
            double ez = -spot.dz() / distance;
            assertEquals(ex, told.direction().x(), 1e-9, spot.id() + " x");
            assertEquals(ey, told.direction().y(), 1e-9, spot.id() + " y");
            assertEquals(ez, told.direction().z(), 1e-9, spot.id() + " z");
            assertEquals(Math.atan2(24.0, distance), told.angularRadiusRadians(), 1e-9, spot.id() + " size");
            CelestialProjection onTheWire = codec.decode(codec.encode(sent.get())).bodies().stream()
                    .filter(body -> body.key().path().equals(spot.id())).findFirst().orElseThrow();
            double dot = onTheWire.direction().x() * ex + onTheWire.direction().y() * ey
                    + onTheWire.direction().z() * ez;
            assertTrue(Math.acos(Math.min(1.0, dot)) < 1e-6,
                    spot.id() + ": the wire's floats keep the direction to a microradian, got "
                            + Math.acos(Math.min(1.0, dot)));
            assertEquals(told.angularRadiusRadians(), onTheWire.angularRadiusRadians(), 1e-6, spot.id() + " wire size");
        }
    }

    @Test
    @DisplayName("an observer at x = 29,999,000, far outside the 6.5 million metre envelope, is told nothing: the "
            + "sky is omitted once, with no error, and the client draws only its own stars")
    void outsideTheEnvelopeIsOmitted() {
        SpaceSkyService service = SpaceSkyService.standard();
        service.boot(Optional.empty(), new TickStamp(0));
        service.applyContent(pack(List.of()), PIN, List.of(), List.of(), List.of(), new TickStamp(0));
        assertTrue(SectorLayout.standard().envelopeMetres() < 29_999_000L);
        WorldPoint outside = new WorldPoint(29_999_000.5, 128.5, 29_999_000.5);
        Optional<SkyProjection> first = service.observe(OBSERVER, outside, new TickStamp(1), Optional.empty());
        assertTrue(first.isPresent());
        assertFalse(first.get().available(), "the omission is told once, as an unavailable sky");
        assertEquals(List.of(), first.get().bodies());
        assertTrue(service.observe(OBSERVER, outside, new TickStamp(2), Optional.empty()).isEmpty(),
                "and not again every tick");
        Optional<SkyProjection> back = service.observe(OBSERVER, new WorldPoint(0.5, 128.5, 0.5), new TickStamp(3),
                Optional.empty());
        assertTrue(back.isPresent() && back.get().available(), "back inside, the sky is told again in full");
    }
}
