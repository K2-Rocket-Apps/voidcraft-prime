package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.content.AppearanceTable;
import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.LookTable;
import dev.voidcraft.domain.content.VisualClearance;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #40: the showcase pack ({@code verification/issue-40-planets/showcase-pack.json}) is real content, read by the
 * real parser and judged by the real clearance and interest code. It expresses every initial surface category and
 * every trait the issue names (atmosphere, cloud cover, rings, moons, day and night, and the unusual parameters), and
 * what a sky made from it costs on the wire.
 */
class PlanetShowcasePackTest {

    private static final Path PACK = Path.of("verification/issue-40-planets/showcase-pack.json");
    private static final SectorLayout LAYOUT = SectorLayout.standard();

    private static final CelestialKey GAIA = new CelestialKey("voidcraft", "prism/gaia");
    private static final CelestialKey LUNA = new CelestialKey("voidcraft", "prism/gaia/luna");
    private static final CelestialKey PRISM = new CelestialKey("voidcraft", "prism");

    private ContentContents pack;
    private CelestialRegistry registry;
    private LookTable looks;
    private SpaceInterestManager interest;

    private static String read() {
        try {
            return Files.readString(PACK, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new AssertionError("the showcase pack must be readable: " + PACK.toAbsolutePath(), failure);
        }
    }

    @BeforeEach
    void setUp() {
        SpaceContentFiles.ParseResult result = SpaceContentFiles.parse(read(), "showcase-pack.json");
        assertEquals(List.of(), result.errors(), "the showcase pack parses with no errors");
        assertEquals(List.of(), result.warnings(), "and no warnings");
        pack = result.contents().orElseThrow();
        // The showcase is judged as a real server judges it: beside the default pack's own system, regions and curated
        // objects, which an operator's file is added to. (A first version judged it alone, and the live run found
        // Jove's drawn extent reaching the default pack's belt_a.)
        ContentContents base = SpaceContentFiles.defaultPack();
        registry = new CelestialRegistry(RegistryLimits.standard());
        List<SystemDescriptor> systems = new ArrayList<>(base.systems());
        systems.addAll(pack.systems());
        List<CelestialBody> bodies = new ArrayList<>(base.bodies());
        bodies.addAll(pack.bodies());
        assertTrue(registry.load(systems, bodies).isClean());
        Map<CelestialKey, BodyLook> declared = new LinkedHashMap<>(base.looks());
        declared.putAll(pack.looks());
        ContentCatalog catalog = ContentCatalog.admit(base, LAYOUT, SlabBand.G1).catalog();
        VisualClearance.Admission admission = VisualClearance.admit(declared, registry, LAYOUT, catalog.regions(),
                catalog.curated(), List.of(new VisualClearance.KeepClear("the match arena",
                        new WorldPoint(40_000.0, 128.0, 40_000.0), 5_000.0)));
        assertEquals(List.of(), admission.refusals(), "every look stays clear of every other, of the default pack's "
                + "regions and curated objects, and of the arena");
        looks = new LookTable();
        looks.replace(admission.looks());
        AppearanceTable appearances = new AppearanceTable();
        Map<CelestialKey, SkyAppearance> allAppearances = new LinkedHashMap<>(base.appearances());
        allAppearances.putAll(pack.appearances());
        appearances.replace(allAppearances);
        LodPolicy lod = LodPolicy.standard();
        interest = new SpaceInterestManager(registry, LAYOUT, lod, new ContentInterest(LAYOUT, lod), appearances,
                looks);
    }

    @Test
    @DisplayName("every initial surface category is in the pack, and every look in it was admitted whole")
    void everyCategory() {
        Set<SurfaceCategory> seen = EnumSet.noneOf(SurfaceCategory.class);
        for (BodyLook look : pack.looks().values()) {
            seen.add(look.category());
        }
        assertEquals(EnumSet.allOf(SurfaceCategory.class), seen, "Terran, Desert, Frozen, Volcanic, Oceanic, Barren, "
                + "Irradiated, Gas Giant and the star's own");
        for (Map.Entry<CelestialKey, BodyLook> declared : pack.looks().entrySet()) {
            assertEquals(declared.getValue(), looks.all().get(declared.getKey()),
                    declared.getKey() + " was admitted whole, so it is not drawn at its true radius");
        }
    }

    @Test
    @DisplayName("atmosphere, cloud cover, rings, moons, day and night and the unusual parameters compose")
    void traitsCompose() {
        Map<CelestialKey, BodyLook> all = pack.looks();
        assertTrue(all.values().stream().anyMatch(look -> look.atmosphereDensityPermille() > 0),
                "an atmosphere");
        assertTrue(all.values().stream().anyMatch(look -> look.cloudCoverPermille() > 0), "cloud cover");
        assertTrue(all.values().stream().filter(BodyLook::hasRing).map(BodyLook::category).distinct().count() >= 2,
                "rings on more than one kind of body");
        assertTrue(pack.bodies().stream().anyMatch(body -> body.kind() == CelestialKind.MOON), "a moon");
        assertTrue(all.values().stream().anyMatch(look -> look.nightLightPermille() != BodyLook
                .DEFAULT_NIGHT_LIGHT_PERMILLE), "a night side that is not the default");
        // The unusual: backwards, on its side, not turning at all, and a moon locked to its planet.
        assertTrue(all.values().stream().anyMatch(look -> look.axialTiltMilliradians() > 1_571
                && look.axialTiltMilliradians() < 3_100), "a retrograde spinner");
        assertTrue(all.values().stream().anyMatch(look -> look.axialTiltMilliradians() > 1_500
                && look.axialTiltMilliradians() < 1_650), "a body on its side");
        assertTrue(all.values().stream().anyMatch(look -> look.rotationPeriodTicks() == 0L),
                "a body that does not turn");
        // A ring and an atmosphere and clouds on one body, a body with every trait and one with none.
        assertTrue(all.values().stream().anyMatch(look -> look.hasRing() && look.atmosphereDensityPermille() > 0),
                "a ring and an atmosphere together");
        assertTrue(all.values().stream().anyMatch(look -> !look.hasRing() && look.atmosphereDensityPermille() == 0
                && look.cloudCoverPermille() == 0), "a bare rock");
    }

    @Test
    @DisplayName("a sky from inside the nine-body system, seven of them presented, fits ADR-0003's sky share")
    void wireBudget() {
        WorldPoint inside = new WorldPoint(5_000_000.0 + 60_000.0, 0.0, 0.0);
        List<CelestialProjection> bodies = interest.project(inside, 1, 4_000L).orElseThrow().bodies();
        assertEquals(9, bodies.size(), "the star, seven planets and a moon, each told to the observer");
        long presented = bodies.stream().filter(body -> body.presentation().isPresent()).count();
        assertEquals(BodyPresentation.MAX_PER_SKY, presented, "presentations stop at the per-sky cap");
        byte[] wire = new SkyProjectionCodec().encode(new SkyProjection(true, 1L, bodies, 0));
        // 4,915.2 B/s over the two-second refresh is 9,830.4 B a sky.
        System.out.printf("showcase sky: %d bodies, %d presented, %d bytes a sky = %.1f B/s at the 2 s refresh "
                + "(budget 4,915.2 B/s)%n", bodies.size(), presented, wire.length, wire.length / 2.0);
        assertTrue(wire.length < 9_830, "the sky is " + wire.length + " bytes");
        SkyProjection decoded = new SkyProjectionCodec().decode(wire);
        assertEquals(bodies.size(), decoded.bodies().size());
    }

    @Test
    @DisplayName("a night side's light rides the wire to the step it was stated in")
    void nightLightOnTheWire() {
        WorldPoint inside = new WorldPoint(5_000_000.0 + 60_000.0, 0.0, 0.0);
        SkyProjection sky = new SkyProjection(true, 1L, interest.project(inside, 1, 0L).orElseThrow().bodies(), 0);
        SkyProjection decoded = new SkyProjectionCodec().decode(new SkyProjectionCodec().encode(sky));
        Map<CelestialKey, Integer> night = new java.util.HashMap<>();
        for (CelestialProjection body : decoded.bodies()) {
            body.presentation().ifPresent(presentation -> night.put(body.key(), presentation.nightLight()));
        }
        assertEquals(0, night.get(new CelestialKey("voidcraft", "prism/ember")), "a night side with no light");
        assertEquals(8, night.get(new CelestialKey("voidcraft", "prism/aqua")), "200 permille in steps of 25");
        assertEquals(BodyPresentation.DEFAULT_NIGHT_LIGHT, night.get(GAIA), "the default when content says nothing");
    }

    @Test
    @DisplayName("the moon is locked to its planet: one face looks at it all the way round the orbit")
    void tidalLock() {
        double first = Double.NaN;
        for (long tick = 0; tick < 4 * 3_600L; tick += 137) {
            // Close to the moon, where it is among the largest bodies and so keeps its presentation: a sky presents
            // only the seven biggest, and a moon seen from across the system is not one of them.
            WorldPoint moonAt = registry.worldPositionOf(LUNA, tick, LAYOUT).orElseThrow();
            WorldPoint inside = new WorldPoint(moonAt.x() + 25_000.0, moonAt.y(), moonAt.z());
            BodyPresentation moon = interest.project(inside, 1, tick).orElseThrow().bodies().stream()
                    .filter(body -> body.key().equals(LUNA)).findFirst().orElseThrow().presentation().orElseThrow();
            double theta = moon.spinAngleRadians() + moon.spinRadiansPerTick() * tick;
            WorldVector axis = moon.spinAxis();
            double tilt = Math.atan2(axis.z(), axis.y());
            // The body's +X face in world axes: rotate X about its axis by theta, as the renderer does.
            WorldVector face = new WorldVector(Math.cos(theta), Math.sin(theta) * Math.sin(tilt),
                    -Math.sin(theta) * Math.cos(tilt));
            WorldVector towardGaia = registry.worldPositionOf(GAIA, tick, LAYOUT).orElseThrow()
                    .minus(registry.worldPositionOf(LUNA, tick, LAYOUT).orElseThrow());
            double cosine = face.dot(towardGaia.scaled(1.0 / towardGaia.length()));
            double angle = Math.acos(Math.max(-1.0, Math.min(1.0, cosine)));
            if (Double.isNaN(first)) {
                first = angle;
            }
            assertEquals(first, angle, 0.05, "at tick " + tick);
        }
        assertTrue(first < 0.05, "and it is the +X face, " + first + " rad off the planet");
    }

    @Test
    @DisplayName("the star, every planet and the moon have positions, and a far observer is told none of the system")
    void positionsAndSilence() {
        for (CelestialBody body : pack.bodies()) {
            assertTrue(registry.worldPositionOf(body.key(), 0L, LAYOUT).isAvailable(), body.key().toString());
        }
        assertTrue(registry.body(PRISM).isPresent());
        List<CelestialProjection> far = interest.project(new WorldPoint(-5_000_000.0, 0.0, 0.0), 1, 0L).orElseThrow()
                .bodies();
        assertFalse(far.stream().anyMatch(body -> body.key().path().startsWith("prism")),
                "an observer sectors away is told nothing of it");
        assertNotEquals(0,
                interest.project(new WorldPoint(5_000_000.0, 0.0, 0.0), 1, 0L).orElseThrow().bodies().size());
    }
}
