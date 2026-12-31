package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 8.2: what the survey pass is offered near a ship. Every content class but a vessel (a vessel is a ship, and
 * ships are the sweep's), nearest first, within the radius, at most the limit, and none whose type is disabled.
 */
class SpaceSkyServiceSurveyTest {

    private static final CelestialKey ION = new CelestialKey("voidcraft", "ion_current");
    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey WRECK = new CelestialKey("voidcraft", "wreck");
    private static final SpaceSkyService.ObjectsPin PIN =
            new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1, true);
    private static final WorldPoint SHIP = new WorldPoint(150_000.5, 128.5, 0.5);

    private static SpaceSkyService service(ContentTuning tuning) {
        SpaceSkyService service = SpaceSkyService.standard();
        service.boot(Optional.empty(), new TickStamp(0));
        service.applyContent(new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH),
                Map.of(), List.of(
                        new ContentType(ION, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, 8_000,
                                OptionalLong.empty()),
                        new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                                OptionalLong.empty()),
                        new ContentType(WRECK, ContentClass.DERELICT, 16, 26, SkyAppearance.DERELICT_RUST, 6_000,
                                OptionalLong.empty())),
                List.of(), List.of(), List.of(
                        new CuratedObject(new CelestialKey("voidcraft", "far_rock"), ROCK, 150_000, 128, 3_000, 12),
                        new CuratedObject(new CelestialKey("voidcraft", "near_current"), ION, 150_000, 128, 900, 96),
                        new CuratedObject(new CelestialKey("voidcraft", "hulk"), WRECK, 150_000, 128, 2_000, 20),
                        new CuratedObject(new CelestialKey("voidcraft", "beyond"), ROCK, 150_000, 128, 90_000, 12)),
                tuning, ContentLimits.standard()), PIN, List.of(), List.of(), List.of(), new TickStamp(0));
        return service;
    }

    @Test
    @DisplayName("every class but vessels, nearest first, within the radius and the limit")
    void offered() {
        List<SpaceObject> near = service(ContentTuning.none()).surveyCandidates(SHIP, 10_000, 8);
        assertEquals(List.of("near_current", "hulk", "far_rock"),
                near.stream().map(object -> object.key().path()).toList());
        assertEquals(2, service(ContentTuning.none()).surveyCandidates(SHIP, 10_000, 2).size());
        assertTrue(near.stream().noneMatch(object -> object.contentClass() == ContentClass.VESSEL));
    }

    @Test
    @DisplayName("a disabled type is never offered")
    void disabled() {
        List<SpaceObject> near = service(new ContentTuning(1_000, Set.of(ION))).surveyCandidates(SHIP, 10_000, 8);
        assertEquals(List.of("hulk", "far_rock"), near.stream().map(object -> object.key().path()).toList());
    }

    @Test
    @DisplayName("a crew member told of an anomaly by the ship's sensor has discovered it, as if they flew into it")
    void sensorDiscovery() {
        SpaceSkyService service = service(ContentTuning.none());
        CelestialKey current = new CelestialKey("voidcraft", "near_current");
        dev.voidcraft.model.actor.ActorKey crew = new dev.voidcraft.model.actor.ActorKey(31);
        assertEquals(dev.voidcraft.domain.content.DiscoveryLedger.Outcome.RECORDED,
                service.discoverBySensor(crew, current));
        assertEquals(dev.voidcraft.domain.content.DiscoveryLedger.Outcome.ALREADY,
                service.discoverBySensor(crew, current));
        assertTrue(service.discoverySnapshot().contains(new dev.voidcraft.model.content.Discovery(crew, current)));
        assertEquals(1, service.drainDiscoveries().size(), "announced once, as a fly-in is");
    }
}
