package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.space.RegistryLoadReport;
import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.VesselSpawn;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0109 D3: a content file is parsed strictly and refused whole when it is malformed, an element
 * that cannot be built is dropped and named, and the default pack in the jar is itself valid.
 */
class SpaceContentFilesTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();

    private static SpaceContentFiles.ParseResult parse(String json) {
        return SpaceContentFiles.parse(json, "test");
    }

    private static ContentContents contents(String json) {
        SpaceContentFiles.ParseResult result = parse(json);
        assertTrue(result.contents().isPresent(), "refused: " + result.errors());
        return result.contents().orElseThrow();
    }

    private static CelestialKey key(String key) {
        int colon = key.indexOf(':');
        return new CelestialKey(key.substring(0, colon), key.substring(colon + 1));
    }

    @Nested
    @DisplayName("the default pack")
    class Default {

        @Test
        @DisplayName("it parses cleanly and the catalog admits all of it with no refusals")
        void parsesAndAdmits() {
            SpaceContentFiles.ParseResult result = SpaceContentFiles.parse(readDefaultPack(), "default-pack.json");
            assertEquals(List.of(), result.errors());
            assertEquals(List.of(), result.warnings());
            ContentContents pack = result.contents().orElseThrow();
            assertEquals(pack, SpaceContentFiles.defaultPack());
            ContentCatalog.Admission admission = ContentCatalog.admit(pack, LAYOUT, SlabBand.G1);
            assertEquals(List.of(), admission.refusals());
            ContentCatalog catalog = admission.catalog();
            assertEquals(4, catalog.types().size());
            assertEquals(9, catalog.regions().size());
            assertEquals(10, catalog.distributions().size());
            assertEquals(4, catalog.curated().size());
            assertEquals(0, catalog.vessels().size(), "a ship is not claimed for every world by default");
            // A new world is pinned to the newest generation, so the pack must be admitted whole under it too.
            ContentCatalog latest = ContentCatalog.admit(pack, LAYOUT, SlabBand.forGeneration(ObjectGeneration.LATEST)
                    .orElseThrow()).catalog();
            assertEquals(List.of(), ContentCatalog.admit(pack, LAYOUT, SlabBand.forGeneration(ObjectGeneration.LATEST)
                    .orElseThrow()).refusals());
            assertEquals(catalog.curated(), latest.curated());
            assertEquals(catalog.addressableObjects(), latest.addressableObjects());
            long expected = 21_100;
            assertTrue(Math.abs(catalog.addressableObjects() - expected) < expected * 0.05,
                    "addressable objects " + catalog.addressableObjects());
        }

        @Test
        @DisplayName("Sol, its four planets and Earth's Moon, and Issue #42's three other systems load cleanly and "
                + "each has a world position")
        void celestialBodies() {
            ContentContents pack = SpaceContentFiles.defaultPack();
            assertEquals(6, pack.systems().size());
            assertEquals(Set.of("voidcraft:sol", "voidcraft:sol/mercury", "voidcraft:sol/venus",
                            "voidcraft:sol/earth", "voidcraft:sol/earth/luna", "voidcraft:sol/mars",
                            "voidcraft:centauri", "voidcraft:centauri/tessaly", "voidcraft:barnard",
                            "voidcraft:vael", "voidcraft:ilith", "voidcraft:ilith/aster", "voidcraft:ilith/morrow",
                            "voidcraft:veyra", "voidcraft:veyra/sable"),
                    pack.bodies().stream().map(body -> body.key().toString()).collect(Collectors.toSet()));
            CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
            RegistryLoadReport report = registry.load(pack.systems(), pack.bodies());
            assertTrue(report.isClean(), report.toString());
            for (CelestialBody body : pack.bodies()) {
                assertTrue(registry.worldPositionOf(body.key(), 0L, LAYOUT).isAvailable(), body.key().toString());
                assertTrue(registry.worldPositionOf(body.key(), 123_456L, LAYOUT).isAvailable(), body.key().toString());
            }
            assertEquals(SkyAppearance.OCEAN_BLUE, pack.appearances().get(key("voidcraft:sol/earth")));
            assertEquals(SkyAppearance.ROCKY_RED, pack.appearances().get(key("voidcraft:sol/mars")));
            assertEquals(SkyAppearance.CLOUDY_PALE, pack.appearances().get(key("voidcraft:sol/venus")));
            assertEquals(SkyAppearance.ROCKY_GREY, pack.appearances().get(key("voidcraft:sol/mercury")));
            assertEquals(SkyAppearance.STAR_YELLOW, pack.appearances().get(key("voidcraft:sol")));
        }

        @Test
        @DisplayName("ADR-0126: the default pack draws its planets at visual radii, turning, with atmospheres")
        void looks() {
            ContentContents pack = SpaceContentFiles.defaultPack();
            BodyLook earth = pack.looks().get(key("voidcraft:sol/earth"));
            assertEquals(14_500_000_000L, earth.visualRadiusMetres());
            assertEquals(SurfaceCategory.TERRAN, earth.category());
            assertEquals(0x6FB4FF, earth.atmosphereRgb());
            assertEquals(24_000L, earth.rotationPeriodTicks(), "once a Minecraft day (ADR-0126 Amendment 1)");
            assertEquals(409, earth.axialTiltMilliradians());
            assertEquals(SurfaceCategory.STELLAR, pack.looks().get(key("voidcraft:sol")).category());
            assertEquals(0L, pack.looks().get(key("voidcraft:sol")).visualRadiusMetres(),
                    "the Sun keeps its true size");
            assertEquals(SurfaceCategory.BARREN, pack.looks().get(key("voidcraft:sol/mercury")).category());
            assertEquals(15, pack.looks().size(),
                    "Sol's five, the Moon, the other systems' four, and Andromeda's two stars and three planets");
        }

        @Test
        @DisplayName("the Cradle Field and the landmark rock are where the ADR says, 150 km out")
        void cradleAndLandmark() {
            ContentContents pack = SpaceContentFiles.defaultPack();
            var cradle = pack.regions().stream().filter(r -> r.key().toString().equals("voidcraft:cradle"))
                    .findFirst().orElseThrow();
            assertEquals(150_000, cradle.centreX());
            assertEquals(0, cradle.centreZ());
            assertEquals(3_000, cradle.radiusMetres());
            var first = pack.curated().get(0);
            assertEquals("voidcraft:first_rock", first.key().toString());
            assertEquals(150_300, first.x());
            assertEquals(128, first.y());
            assertEquals(-200, first.z());
            assertEquals(24, first.radiusMetres());
        }

        @Test
        @DisplayName("the pack carries one example of each block-built class: a station and a wreck, beside the "
                + "Cradle's landmark rock, and wrecks scattered among its rocks")
        void stationAndWreck() {
            ContentContents pack = SpaceContentFiles.defaultPack();
            ContentCatalog catalog = ContentCatalog.admit(pack, LAYOUT, SlabBand.G1).catalog();
            ContentType yard = catalog.type(key("voidcraft:waystation")).orElseThrow();
            ContentType wreck = catalog.type(key("voidcraft:wreck")).orElseThrow();
            assertEquals(dev.voidcraft.model.content.ContentClass.STATION, yard.contentClass());
            assertEquals(28, yard.minRadiusMetres());
            assertEquals(44, yard.maxRadiusMetres());
            assertEquals(dev.voidcraft.model.content.ContentClass.DERELICT, wreck.contentClass());
            assertEquals(16, wreck.minRadiusMetres());
            assertEquals(26, wreck.maxRadiusMetres());
            var station = catalog.curated().stream().filter(o -> o.key().path().equals("cradle_station"))
                    .findFirst().orElseThrow();
            assertEquals(key("voidcraft:waystation"), station.type());
            assertEquals(150_700, station.x());
            assertEquals(140, station.y());
            assertEquals(150, station.z());
            assertEquals(40, station.radiusMetres());
            var oldWreck = catalog.curated().stream().filter(o -> o.key().path().equals("cradle_wreck"))
                    .findFirst().orElseThrow();
            assertEquals(key("voidcraft:wreck"), oldWreck.type());
            assertEquals(22, oldWreck.radiusMetres());
            var wrecks = catalog.distributions().stream().filter(d -> d.type().equals(key("voidcraft:wreck")))
                    .toList();
            assertEquals(1, wrecks.size());
            assertEquals(key("voidcraft:cradle"), wrecks.get(0).region());
        }

        @Test
        @DisplayName("the eight belt segments are 3,600 km from the origin at 45 degree steps")
        void belts() {
            ContentContents pack = SpaceContentFiles.defaultPack();
            var belts = pack.regions().stream().filter(r -> r.key().path().startsWith("belt_")).toList();
            assertEquals(8, belts.size());
            for (var belt : belts) {
                double distance = Math.hypot(belt.centreX(), belt.centreZ());
                assertEquals(3_600_000.0, distance, 2.0, belt.key().toString());
                assertEquals(25_000, belt.radiusMetres());
            }
        }

        @Test
        @DisplayName("the admitted default pack has a frozen fingerprint, so an accidental edit is visible")
        void fingerprintIsFrozen() {
            long fingerprint = ContentCatalog.admit(SpaceContentFiles.defaultPack(), LAYOUT, SlabBand.G1).catalog()
                    .fingerprint();
            assertEquals(EXPECTED_DEFAULT_FINGERPRINT, fingerprint);
        }

        private static final long EXPECTED_DEFAULT_FINGERPRINT = -1436966158347480040L;

        private String readDefaultPack() {
            try (var in = SpaceContentFiles.class.getResourceAsStream("/data/voidcraft/space/default-pack.json")) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException | NullPointerException failure) {
                throw new AssertionError("the default pack is not on the classpath", failure);
            }
        }
    }

    @Nested
    @DisplayName("refusals: the whole file (Review Focus 2)")
    class Refusals {

        private void refused(String json) {
            SpaceContentFiles.ParseResult result = parse(json);
            assertEquals(java.util.Optional.empty(), result.contents(), "should have been refused: " + json);
            assertFalse(result.errors().isEmpty(), "a refusal must say why: " + json);
        }

        @Test
        @DisplayName("not JSON, empty, a bare array, text after the document, a trailing comma, and truncation")
        void notAWellFormedDocument() {
            refused("not json");
            refused("");
            refused("   ");
            refused("[1]");
            refused("{\"schema\":1} {\"schema\":1}");
            refused("{\"schema\":1,}");
            refused("{\"schema\":1,\"systems\":[");
            refused("{\"schema\":1");
        }

        @Test
        @DisplayName("a file over the size limit is refused before it is parsed, and says so")
        void oversize() {
            String padded = "{\"schema\":1}" + " ".repeat(SpaceContentFiles.MAX_FILE_BYTES);
            SpaceContentFiles.ParseResult result = parse(padded);
            assertEquals(java.util.Optional.empty(), result.contents());
            assertTrue(result.errors().get(0).toLowerCase(java.util.Locale.ROOT).contains("size")
                    || result.errors().get(0).toLowerCase(java.util.Locale.ROOT).contains("large"),
                    result.errors().get(0));
        }

        @Test
        @DisplayName("an unknown key anywhere refuses the file: a typo that silently does nothing is worse")
        void unknownKeys() {
            refused("{\"schema\":1,\"bogus\":[]}");
            refused("{\"schema\":1,\"types\":[{\"id\":\"v:r\",\"class\":\"asteroid\",\"min_radius_m\":6,"
                    + "\"max_radius_m\":40,\"individual_range_m\":4000,\"colour\":\"red\"}]}");
            refused("{\"schema\":1,\"limits\":{\"max_everything\":5}}");
            refused("{\"schema\":1,\"tuning\":{\"density\":5}}");
            // Both position and orbit is itself an element error; the unknown key must still be found.
            refused("{\"schema\":1,\"bodies\":[{\"id\":\"v:s\",\"kind\":\"star\",\"system\":\"v:s\","
                    + "\"position\":[0,0,0],\"radius_m\":1,\"orbit\":{\"parent\":\"v:s\",\"radius_m\":1,"
                    + "\"period_ticks\":1,\"phase_ticks\":0,\"speed\":3}}]}");
            // And with a valid orbit alone, the unknown key is the only problem.
            refused("{\"schema\":1,\"bodies\":[{\"id\":\"v:p\",\"kind\":\"planet\",\"system\":\"v:s\","
                    + "\"radius_m\":1,\"orbit\":{\"parent\":\"v:s\",\"radius_m\":1,"
                    + "\"period_ticks\":1,\"phase_ticks\":0,\"speed\":3}}]}");
        }

        @Test
        @DisplayName("a duplicate key is refused, because JSON parsers silently keep the last one")
        void duplicateKeys() {
            refused("{\"schema\":1,\"schema\":1}");
            refused("{\"schema\":1,\"regions\":[{\"id\":\"v:a\",\"centre\":[0,0],\"radius_m\":5,\"radius_m\":6}]}");
        }

        @Test
        @DisplayName("the schema must be present and exactly 1")
        void schema() {
            refused("{}");
            refused("{\"schema\":2}");
            refused("{\"schema\":0}");
            refused("{\"schema\":\"1\"}");
            refused("{\"schema\":1.0}");
            assertTrue(parse("{\"schema\":1}").contents().isPresent());
        }

        @Test
        @DisplayName("NaN, a fractional, a string and an exponent where an integer belongs are refused")
        void numbers() {
            String region = "{\"schema\":1,\"regions\":[{\"id\":\"v:a\",\"centre\":[0,0],\"radius_m\":%s}]}";
            refused(String.format(region, "NaN"));
            refused(String.format(region, "Infinity"));
            refused(String.format(region, "12.5"));
            refused(String.format(region, "\"12\""));
            refused(String.format(region, "1e3"));
            refused(String.format(region, "99999999999999999999"));
            refused(String.format(region, "null"));
            refused(String.format(region, "true"));
        }

        @Test
        @DisplayName("nesting deeper than 16 is refused and the error says how deep")
        void depth() {
            String deep = "{\"schema\":1,\"systems\":" + "[".repeat(18) + "1" + "]".repeat(18) + "}";
            SpaceContentFiles.ParseResult result = parse(deep);
            assertEquals(java.util.Optional.empty(), result.contents());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("deep")), result.errors().toString());
        }

        @Test
        @DisplayName("an element of the wrong shape refuses the file")
        void wrongShapes() {
            refused("{\"schema\":1,\"systems\":{}}");
            refused("{\"schema\":1,\"types\":[5]}");
            refused("{\"schema\":1,\"regions\":[{\"id\":5,\"centre\":[0,0],\"radius_m\":5}]}");
            refused("{\"schema\":1,\"regions\":[{\"id\":\"v:a\",\"centre\":[0],\"radius_m\":5}]}");
            refused("{\"schema\":1,\"regions\":[{\"id\":\"v:a\",\"centre\":[0,0,0],\"radius_m\":5}]}");
            refused("{\"schema\":1,\"tuning\":{\"disabled_types\":[5]}}");
            refused("{\"schema\":1,\"tuning\":[]}");
        }

        @Test
        @DisplayName("a refusal lists every schema error it found, not only the first")
        void listsEveryError() {
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bogus\":1,\"also_bogus\":2}");
            assertEquals(java.util.Optional.empty(), result.contents());
            assertTrue(result.errors().size() >= 2, result.errors().toString());
        }
    }

    @Nested
    @DisplayName("elements: one that cannot be built is dropped and named")
    class Elements {

        @Test
        @DisplayName("a region with radius 0 is dropped, naming it, while its siblings load")
        void badRegion() {
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"regions\":["
                    + "{\"id\":\"voidcraft:bad\",\"centre\":[0,0],\"radius_m\":0},"
                    + "{\"id\":\"voidcraft:good\",\"centre\":[10,10],\"radius_m\":50}]}");
            ContentContents loaded = result.contents().orElseThrow();
            assertEquals(List.of(key("voidcraft:good")), loaded.regions().stream().map(r -> r.key()).toList());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("voidcraft:bad")),
                    result.errors().toString());
        }

        @Test
        @DisplayName("a body of kind nonsense or asteroid is dropped: content objects are never registry bodies")
        void badBodyKinds() {
            String body = "{\"id\":\"voidcraft:%s\",\"kind\":\"%s\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":5}";
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":["
                    + String.format(body, "a", "nonsense") + "," + String.format(body, "b", "asteroid") + ","
                    + String.format(body, "c", "waypoint") + "]}");
            assertEquals(List.of(key("voidcraft:c")),
                    result.contents().orElseThrow().bodies().stream().map(CelestialBody::key).toList());
            assertEquals(2, result.errors().size(), result.errors().toString());
            assertEquals(CelestialKind.WAYPOINT, result.contents().orElseThrow().bodies().get(0).kind());
        }

        @Test
        @DisplayName("ADR-0126: a misspelt look key refuses the file; a bad category, colour or ring drops the body")
        void looks() {
            String base = "{\"id\":\"voidcraft:%s\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":5,%s}";
            refusedFile(String.format(base, "a", "\"look\":{\"categry\":\"terran\"}"));
            refusedFile(String.format(base, "a", "\"rotation\":{\"period\":5}"));
            refusedFile(String.format(base, "a", "\"look\":{\"atmosphere\":{\"rgb\":\"#FFFFFF\",\"x\":1}}"));
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":["
                    + String.format(base, "good", "\"visual_radius_m\":900,\"look\":{\"category\":\"gas_giant\","
                            + "\"ring\":{\"inner_permille\":1300,\"outer_permille\":2200,\"rgb\":\"#C8B08A\"}}") + ","
                    + String.format(base, "bad_category", "\"look\":{\"category\":\"cheese\"}") + ","
                    + String.format(base, "bad_colour", "\"look\":{\"atmosphere\":{\"rgb\":\"blue\"}}") + ","
                    + String.format(base, "bad_ring", "\"look\":{\"ring\":{\"inner_permille\":2000,"
                            + "\"outer_permille\":1500,\"rgb\":\"#FFFFFF\"}}")
                    + "]}");
            ContentContents contents = result.contents().orElseThrow();
            assertEquals(List.of(key("voidcraft:good")), contents.bodies().stream().map(CelestialBody::key).toList());
            assertEquals(3, result.errors().size(), result.errors().toString());
            BodyLook good = contents.looks().get(key("voidcraft:good"));
            assertEquals(900L, good.visualRadiusMetres());
            assertEquals(SurfaceCategory.GAS_GIANT, good.category());
            assertTrue(good.hasRing());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("cheese")));
        }

        @Test
        @DisplayName("Issue #40: day_night names the night side's light; absent it is the default, a misspelt key "
                + "refuses the file and a value out of range drops the body by name")
        void dayNight() {
            String base = "{\"id\":\"voidcraft:%s\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":5,%s}";
            refusedFile(String.format(base, "a", "\"look\":{\"day_night\":{\"night_light\":100}}"));
            refusedFile(String.format(base, "a", "\"look\":{\"day_night\":{\"night_light_permille\":\"bright\"}}"));
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":["
                    + String.format(base, "dark", "\"look\":{\"day_night\":{\"night_light_permille\":0}}") + ","
                    + String.format(base, "bright", "\"look\":{\"day_night\":{\"night_light_permille\":375}}") + ","
                    + String.format(base, "unsaid", "\"look\":{\"category\":\"barren\"}") + ","
                    + String.format(base, "too_bright", "\"look\":{\"day_night\":{\"night_light_permille\":376}}")
                    + ","
                    + String.format(base, "negative", "\"look\":{\"day_night\":{\"night_light_permille\":-1}}")
                    + "]}");
            ContentContents contents = result.contents().orElseThrow();
            assertEquals(List.of(key("voidcraft:dark"), key("voidcraft:bright"), key("voidcraft:unsaid")),
                    contents.bodies().stream().map(CelestialBody::key).toList());
            assertEquals(0, contents.looks().get(key("voidcraft:dark")).nightLightPermille());
            assertEquals(375, contents.looks().get(key("voidcraft:bright")).nightLightPermille());
            assertEquals(BodyLook.DEFAULT_NIGHT_LIGHT_PERMILLE,
                    contents.looks().get(key("voidcraft:unsaid")).nightLightPermille());
            assertEquals(2, result.errors().size(), result.errors().toString());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("voidcraft:too_bright")
                    && error.contains("night light")), result.errors().toString());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("voidcraft:negative")),
                    result.errors().toString());
        }

        private void refusedFile(String body) {
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":[" + body + "]}");
            assertTrue(result.contents().isEmpty(), result.errors().toString());
        }

        @Test
        @DisplayName("a station and a derelict are classes: each gets the look of its kind unless it names one")
        void stationAndDerelictTypes() {
            String type = "{\"id\":\"voidcraft:%s\",\"class\":\"%s\",\"min_radius_m\":%d,\"max_radius_m\":44,"
                    + "\"individual_range_m\":8000}";
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"types\":["
                    + String.format(type, "yard", "station", 28) + "," + String.format(type, "wreck", "derelict", 16)
                    + "," + String.format(type, "tiny", "station", 15) + "," + String.format(type, "hab", "habitat", 28)
                    + "]}");
            List<ContentType> types = result.contents().orElseThrow().types();
            assertEquals(List.of(key("voidcraft:yard"), key("voidcraft:wreck")),
                    types.stream().map(ContentType::key).toList());
            assertEquals(dev.voidcraft.model.content.ContentClass.STATION, types.get(0).contentClass());
            assertEquals(SkyAppearance.STATION_STEEL, types.get(0).appearance());
            assertEquals(dev.voidcraft.model.content.ContentClass.DERELICT, types.get(1).contentClass());
            assertEquals(SkyAppearance.DERELICT_RUST, types.get(1).appearance());
            assertEquals(2, result.errors().size(), result.errors().toString());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("voidcraft:tiny")
                    && error.contains("16")), result.errors().toString());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("voidcraft:hab")
                    && error.contains("habitat")), result.errors().toString());
            SpaceContentFiles.ParseResult named = parse("{\"schema\":1,\"types\":[{\"id\":\"voidcraft:x\","
                    + "\"class\":\"station\",\"min_radius_m\":20,\"max_radius_m\":30,\"appearance\":\"rocky_grey\","
                    + "\"individual_range_m\":5000}]}");
            assertEquals(SkyAppearance.ROCKY_GREY, named.contents().orElseThrow().types().get(0).appearance());
        }

        @Test
        @DisplayName("a type's activation_range_m is one to 512 m: more is dropped by name, less is kept")
        void typeActivationRange() {
            String type = "{\"id\":\"voidcraft:%s\",\"class\":\"asteroid\",\"min_radius_m\":6,\"max_radius_m\":40,"
                    + "\"individual_range_m\":4000,\"activation_range_m\":%d}";
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"types\":["
                    + String.format(type, "wide", 513) + "," + String.format(type, "ok", 300) + ","
                    + String.format(type, "none", 0) + "]}");
            List<ContentType> types = result.contents().orElseThrow().types();
            assertEquals(List.of(key("voidcraft:ok")), types.stream().map(ContentType::key).toList());
            assertEquals(java.util.OptionalLong.of(300), types.get(0).activationRangeMetres());
            assertEquals(2, result.errors().size(), result.errors().toString());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("voidcraft:wide")));
        }

        @Test
        @DisplayName("a body of kind field is dropped: a field is a content region, and the sky draws it as flat dust")
        void fieldIsNotABodyKind() {
            // A review found a registry body of kind field was drawn as horizontal slab dust, which is wrong
            // for a body that is not a flat disc in the build slab.
            String body = "{\"id\":\"voidcraft:%s\",\"kind\":\"%s\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":5}";
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":["
                    + String.format(body, "a", "field") + "," + String.format(body, "b", "station") + "]}");
            assertEquals(List.of(key("voidcraft:b")),
                    result.contents().orElseThrow().bodies().stream().map(CelestialBody::key).toList());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("regions")),
                    result.errors().toString());
        }

        @Test
        @DisplayName("an unknown key inside orbit refuses the file even when the same body has another error")
        void unknownOrbitKeyIsNotHidden() {
            // A review found the orbit's keys were checked after the id, kind, system and appearance, so a
            // misspelt orbit key escaped refuse-whole whenever one of those threw first.
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":["
                    + "{\"id\":\"voidcraft:p\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\","
                    + "\"appearance\":\"rocky_gray\",\"radius_m\":5,"
                    + "\"orbit\":{\"parent\":\"voidcraft:sol\",\"radius_m\":1000,\"perod_ticks\":100,"
                    + "\"phase_ticks\":0}}]}");
            assertEquals(java.util.Optional.empty(), result.contents(), "the file must be refused whole");
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("perod_ticks")),
                    result.errors().toString());
        }

        @Test
        @DisplayName("a key with a newline, a control code or DEL is admitted by the parser and refused by the catalog")
        void controlCharactersInAKey() {
            for (String escape : List.of("\\n[ERROR] forged", "\\u0000", "\\u001b[31m", "\\u007f")) {
                ContentContents loaded = contents("{\"schema\":1,\"types\":[{\"id\":\"voidcraft:rock" + escape
                        + "\",\"class\":\"asteroid\",\"min_radius_m\":6,\"max_radius_m\":40,"
                        + "\"individual_range_m\":4000}]}");
                assertEquals(1, loaded.types().size());
                ContentCatalog.Admission admission = ContentCatalog.admit(loaded, LAYOUT, SlabBand.G1);
                assertEquals(SpaceFaultCode.KEY_NOT_REPLICABLE, admission.refusals().get(0).code(), escape);
            }
        }

        @Test
        @DisplayName("a body with neither a position nor an orbit, or both, is dropped")
        void positionXorOrbit() {
            String orbit = "\"orbit\":{\"parent\":\"voidcraft:sol\",\"radius_m\":1000,\"period_ticks\":100,"
                    + "\"phase_ticks\":0}";
            String head = "{\"id\":\"voidcraft:%s\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\",\"radius_m\":5,";
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":["
                    + String.format(head, "neither") + "\"appearance\":\"default\"},"
                    + String.format(head, "both") + "\"position\":[0,0,0]," + orbit + "},"
                    + String.format(head, "orbiting") + orbit + "}]}");
            assertEquals(List.of(key("voidcraft:orbiting")),
                    result.contents().orElseThrow().bodies().stream().map(CelestialBody::key).toList());
            assertEquals(2, result.errors().size(), result.errors().toString());
        }

        @Test
        @DisplayName("an unknown appearance id, a key with no colon and a 25-character distribution id are dropped")
        void otherBadElements() {
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,"
                    + "\"bodies\":[{\"id\":\"voidcraft:look\",\"kind\":\"star\",\"system\":\"voidcraft:look\","
                    + "\"position\":[0,0,0],\"radius_m\":5,\"appearance\":\"neon\"}],"
                    + "\"types\":[{\"id\":\"nocolon\",\"class\":\"asteroid\",\"min_radius_m\":6,\"max_radius_m\":40,"
                    + "\"individual_range_m\":4000}],"
                    + "\"distributions\":[{\"id\":\"voidcraft:" + "d".repeat(25) + "\",\"region\":\"voidcraft:r\","
                    + "\"type\":\"voidcraft:t\",\"density_milli\":10,\"slots\":1,\"salt\":1}]}");
            ContentContents loaded = result.contents().orElseThrow();
            assertTrue(loaded.bodies().isEmpty());
            assertTrue(loaded.types().isEmpty());
            assertTrue(loaded.distributions().isEmpty());
            assertEquals(3, result.errors().size(), result.errors().toString());
        }

        @Test
        @DisplayName("a key that is not ASCII is admitted by the parser and refused by the catalog")
        void nonAsciiKey() {
            ContentContents loaded = contents("{\"schema\":1,\"types\":[{\"id\":\"voidcraft:r\\u00f6ck\","
                    + "\"class\":\"asteroid\",\"min_radius_m\":6,\"max_radius_m\":40,\"individual_range_m\":4000}]}");
            assertEquals(1, loaded.types().size());
            ContentCatalog.Admission admission = ContentCatalog.admit(loaded, LAYOUT, SlabBand.G1);
            assertEquals(SpaceFaultCode.KEY_NOT_REPLICABLE, admission.refusals().get(0).code());
        }

        @Test
        @DisplayName("a repeated id in one file keeps the first and names the second, for every kind of element")
        void repeatedIdsAreNamed() {
            // A review found the overlay dropped a repeated id without a word, so a copy-pasted element
            // whose id was not renamed silently did nothing: the failure the parser exists to prevent.
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,"
                    + "\"systems\":[{\"id\":\"voidcraft:sol\",\"origin\":[0,0,0],\"anchor_sector\":[0,0,0],"
                    + "\"metres_per_world_metre\":100000},"
                    + "{\"id\":\"voidcraft:sol\",\"origin\":[0,0,0],\"anchor_sector\":[0,0,0],"
                    + "\"metres_per_world_metre\":7}],"
                    + "\"bodies\":[{\"id\":\"voidcraft:sun\",\"kind\":\"star\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":696000000},"
                    + "{\"id\":\"voidcraft:sun\",\"kind\":\"star\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":5}],"
                    + "\"types\":[{\"id\":\"voidcraft:rock\",\"class\":\"asteroid\",\"min_radius_m\":6,"
                    + "\"max_radius_m\":40,\"appearance\":\"rock_dark\",\"individual_range_m\":4000},"
                    + "{\"id\":\"voidcraft:rock\",\"class\":\"asteroid\",\"min_radius_m\":7,"
                    + "\"max_radius_m\":40,\"appearance\":\"rock_dark\",\"individual_range_m\":4000}],"
                    + "\"regions\":[{\"id\":\"voidcraft:cradle\",\"centre\":[150000,0],\"radius_m\":3000},"
                    + "{\"id\":\"voidcraft:cradle\",\"centre\":[150000,0],\"radius_m\":50}],"
                    + "\"distributions\":[{\"id\":\"voidcraft:cr\",\"region\":\"voidcraft:cradle\","
                    + "\"type\":\"voidcraft:rock\",\"density_milli\":500,\"slots\":2,\"salt\":11},"
                    + "{\"id\":\"voidcraft:cr\",\"region\":\"voidcraft:cradle\","
                    + "\"type\":\"voidcraft:rock\",\"density_milli\":500,\"slots\":2,\"salt\":12}],"
                    + "\"curated\":[{\"id\":\"voidcraft:first\",\"type\":\"voidcraft:rock\","
                    + "\"at\":[150300,128,-200],\"radius_m\":24},"
                    + "{\"id\":\"voidcraft:first\",\"type\":\"voidcraft:rock\","
                    + "\"at\":[150300,128,-200],\"radius_m\":10}]}");

            ContentContents loaded = result.contents().orElseThrow();
            assertEquals(1, loaded.systems().size());
            assertEquals(100_000L, loaded.systems().get(0).metresPerWorldMetre());
            assertEquals(1, loaded.bodies().size());
            assertEquals(696_000_000L, loaded.bodies().get(0).radiusMetres());
            assertEquals(1, loaded.types().size());
            assertEquals(6, loaded.types().get(0).minRadiusMetres());
            assertEquals(1, loaded.regions().size());
            assertEquals(3_000, loaded.regions().get(0).radiusMetres());
            assertEquals(1, loaded.distributions().size());
            assertEquals(11L, loaded.distributions().get(0).salt());
            assertEquals(1, loaded.curated().size());
            assertEquals(24, loaded.curated().get(0).radiusMetres());
            List<String> named = result.errors().stream().filter(error -> error.contains("already used")).toList();
            assertEquals(6, named.size(), result.errors().toString());
            for (String id : List.of("voidcraft:sol", "voidcraft:sun", "voidcraft:rock", "voidcraft:cradle",
                    "voidcraft:cr", "voidcraft:first")) {
                assertTrue(named.stream().anyMatch(error -> error.contains("\"" + id + "\"")), id + " in " + named);
            }
        }

        @Test
        @DisplayName("a wrong-shape value refuses the file even when the same element has an earlier value error")
        void wrongShapeIsNotHiddenByAnEarlierError() {
            // The second review found the same mechanism as the orbit-key case: an id with no colon (a value
            // error that drops the element) was checked before a field of the wrong shape, which is a
            // refusal of the whole file, so the refusal never happened.
            for (String element : List.of(
                    "\"bodies\":[{\"id\":\"voidcraft:a\",\"kind\":\"asteroid\",\"system\":\"voidcraft:sol\","
                            + "\"position\":[0,0,0],\"radius_m\":\"5\"}]",
                    "\"bodies\":[{\"id\":\"nocolon\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\","
                            + "\"position\":[0,0],\"radius_m\":5}]",
                    "\"regions\":[{\"id\":\"nocolon\",\"centre\":\"here\",\"radius_m\":50}]",
                    "\"bodies\":[{\"id\":\"voidcraft:p\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\","
                            + "\"radius_m\":5,\"orbit\":{\"parent\":\"sol\",\"radius_m\":1000,"
                            + "\"period_ticks\":\"100\",\"phase_ticks\":0}}]",
                    "\"bodies\":[{\"id\":\"voidcraft:p\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\","
                            + "\"radius_m\":5,\"position\":[0,0],\"orbit\":{\"parent\":\"voidcraft:sol\","
                            + "\"radius_m\":1000,\"period_ticks\":100,\"phase_ticks\":0}}]")) {
                SpaceContentFiles.ParseResult result = parse("{\"schema\":1," + element + "}");
                assertEquals(java.util.Optional.empty(), result.contents(), "must be refused whole: " + element);
                assertFalse(result.errors().isEmpty(), element);
            }
        }

        @Test
        @DisplayName("a body may not take the key shape reserved for generated objects")
        void generatedShapeIsReservedForBodies() {
            // The second review found a registry body could still be given a key a planned object also has.
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"bodies\":["
                    + "{\"id\":\"voidcraft:cradle_rocks/g1/293.0.1\",\"kind\":\"waypoint\","
                    + "\"system\":\"voidcraft:sol\",\"position\":[0,0,0],\"radius_m\":5},"
                    + "{\"id\":\"voidcraft:fine\",\"kind\":\"waypoint\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":5}]}");
            assertEquals(List.of(key("voidcraft:fine")),
                    result.contents().orElseThrow().bodies().stream().map(CelestialBody::key).toList());
            assertTrue(result.errors().stream().anyMatch(error -> error.contains("reserved")),
                    result.errors().toString());
        }

        @Test
        @DisplayName("every element the parser drops is counted, so a reload can tell a mistake from an empty file")
        void droppedElementsAreCounted() {
            SpaceContentFiles.ParseResult clean = parse("{\"schema\":1,\"regions\":["
                    + "{\"id\":\"voidcraft:good\",\"centre\":[10,10],\"radius_m\":50}]}");
            assertEquals(0, clean.droppedElements());

            SpaceContentFiles.ParseResult mistaken = parse("{\"schema\":1,\"regions\":["
                    + "{\"id\":\"nocolon\",\"centre\":[0,0],\"radius_m\":50},"
                    + "{\"id\":\"voidcraft:zero\",\"centre\":[0,0],\"radius_m\":0},"
                    + "{\"id\":\"voidcraft:good\",\"centre\":[10,10],\"radius_m\":50},"
                    + "{\"id\":\"voidcraft:good\",\"centre\":[20,20],\"radius_m\":50}]}");
            assertEquals(3, mistaken.droppedElements(), "a bad id, a zero radius and a repeated id");
            assertEquals(1, mistaken.contents().orElseThrow().regions().size());
        }

        @Test
        @DisplayName("text from the file reaches the errors with its control characters escaped")
        void errorsCarryNoRawControlCharacters() {
            // The second review found a newline in a key or an id reached the log as a forged line.
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"regions\":["
                    + "{\"id\":\"voidcraft:r\\r\\nFAKE\",\"centre\":[0,0],\"radius_m\":50},"
                    + "{\"id\":\"voidcraft:r\\r\\nFAKE\",\"centre\":[0,0],\"radius_m\":50},"
                    + "{\"id\":\"nocolon\\n[ERROR] forged\",\"centre\":[0,0],\"radius_m\":50}]}");
            assertFalse(result.errors().isEmpty());
            for (String error : result.errors()) {
                assertTrue(error.chars().noneMatch(c -> c < 0x20 || c == 0x7f), error);
            }
            SpaceContentFiles.ParseResult refused = parse("{\"schema\":1,\"bad\\nkey\":1}");
            assertEquals(java.util.Optional.empty(), refused.contents());
            for (String error : refused.errors()) {
                assertTrue(error.chars().noneMatch(c -> c < 0x20 || c == 0x7f), error);
            }
        }

        @Test
        @DisplayName("a full set of element shapes builds exactly the records the data model defines")
        void everyShape() {
            ContentContents loaded = contents("{\"schema\":1,"
                    + "\"systems\":[{\"id\":\"voidcraft:sol\",\"origin\":[0,0,0],\"anchor_sector\":[0,0,0],"
                    + "\"metres_per_world_metre\":100000}],"
                    + "\"bodies\":[{\"id\":\"voidcraft:sol\",\"kind\":\"star\",\"system\":\"voidcraft:sol\","
                    + "\"position\":[0,0,0],\"radius_m\":696000000,\"appearance\":\"star_yellow\"},"
                    + "{\"id\":\"voidcraft:sol/e\",\"kind\":\"planet\",\"system\":\"voidcraft:sol\","
                    + "\"orbit\":{\"parent\":\"voidcraft:sol\",\"radius_m\":149597870700,\"period_ticks\":24000,"
                    + "\"phase_ticks\":7,\"inclination_mrad\":5,\"node_mrad\":9},\"radius_m\":6371000}],"
                    + "\"types\":[{\"id\":\"voidcraft:rock\",\"class\":\"asteroid\",\"min_radius_m\":6,"
                    + "\"max_radius_m\":40,\"appearance\":\"rock_dark\",\"individual_range_m\":4000}],"
                    + "\"regions\":[{\"id\":\"voidcraft:cradle\",\"centre\":[150000,-20],\"radius_m\":3000}],"
                    + "\"distributions\":[{\"id\":\"voidcraft:cr\",\"region\":\"voidcraft:cradle\","
                    + "\"type\":\"voidcraft:rock\",\"density_milli\":500,\"slots\":2,\"salt\":11}],"
                    + "\"curated\":[{\"id\":\"voidcraft:first\",\"type\":\"voidcraft:rock\","
                    + "\"at\":[150300,128,-200],\"radius_m\":24}],"
                    + "\"tuning\":{\"density_multiplier_permille\":1500,\"disabled_types\":[\"voidcraft:other\"]}}");
            assertEquals(100_000L, loaded.systems().get(0).metresPerWorldMetre());
            CelestialBody planet = loaded.bodies().get(1);
            assertEquals(5, planet.orbit().orElseThrow().inclinationMilliradians());
            assertEquals(9, planet.orbit().orElseThrow().ascendingNodeMilliradians());
            assertEquals(7, planet.orbit().orElseThrow().phaseTicksAtEpoch());
            ContentType type = loaded.types().get(0);
            assertEquals(SkyAppearance.ROCK_DARK, type.appearance());
            assertEquals(-20, loaded.regions().get(0).centreZ());
            assertEquals(11L, loaded.distributions().get(0).salt());
            assertEquals(-200, loaded.curated().get(0).z());
            assertEquals(new ContentTuning(1_500, Set.of(key("voidcraft:other"))), loaded.tuning());
            assertEquals(SkyAppearance.STAR_YELLOW, loaded.appearances().get(key("voidcraft:sol")));
        }
    }

    @Nested
    @DisplayName("limits fall back with a warning and never stop the content loading")
    class Limits {

        @Test
        @DisplayName("an over-ceiling, zero or negative limit falls back to its default and warns")
        void fallsBack() {
            for (String value : List.of("99999999", "0", "-1")) {
                SpaceContentFiles.ParseResult result =
                        parse("{\"schema\":1,\"limits\":{\"max_addressable_objects\":" + value + "}}");
                assertEquals(ContentLimits.standard(), result.contents().orElseThrow().limits(), value);
                assertEquals(1, result.warnings().size(), value);
                assertTrue(result.warnings().get(0).contains("max_addressable_objects"), result.warnings().get(0));
                assertEquals(List.of(), result.errors());
            }
        }

        @Test
        @DisplayName("projected_per_observer above what an observer can be told is reported, not silently ignored")
        void projectedPerObserverAboveWhatIsSent() {
            SpaceContentFiles.ParseResult result =
                    parse("{\"schema\":1,\"limits\":{\"projected_per_observer\":128}}");
            assertEquals(ContentLimits.standard(), result.contents().orElseThrow().limits());
            assertEquals(1, result.warnings().size(), result.warnings().toString());
            assertTrue(result.warnings().get(0).contains("projected_per_observer"), result.warnings().get(0));
            assertEquals(5, parse("{\"schema\":1,\"limits\":{\"projected_per_observer\":5}}")
                    .contents().orElseThrow().limits().projectedPerObserver(), "lowering it still works");
        }

        @Test
        @DisplayName("a valid limit is applied, and the others keep their defaults")
        void validLimit() {
            SpaceContentFiles.ParseResult result = parse(
                    "{\"schema\":1,\"limits\":{\"cells_per_query\":512,\"planned_cell_cache\":256}}");
            ContentLimits limits = result.contents().orElseThrow().limits();
            assertEquals(512, limits.cellsPerQuery());
            assertEquals(256, limits.plannedCellCache());
            assertEquals(ContentLimits.standard().maxAddressableObjects(), limits.maxAddressableObjects());
            assertEquals(List.of(), result.warnings());
        }

        @Test
        @DisplayName("the slice 2 caps parse at their ceilings and fall back, with a warning each, one past them")
        void slice2Caps() {
            String[][] keys = {
                {"max_active_objects", "64"}, {"realization_blocks_per_tick", "4096"},
                {"activation_range_m", "512"}, {"ticketed_chunks", "2048"}, {"durable_state_records", "262144"}};
            for (String[] key : keys) {
                SpaceContentFiles.ParseResult atCeiling = parse(
                        "{\"schema\":1,\"limits\":{\"" + key[0] + "\":" + key[1] + "}}");
                assertEquals(List.of(), atCeiling.warnings(), key[0]);
                SpaceContentFiles.ParseResult past = parse("{\"schema\":1,\"limits\":{\"" + key[0] + "\":"
                        + (Integer.parseInt(key[1]) + 1) + "}}");
                assertEquals(ContentLimits.standard(), past.contents().orElseThrow().limits(), key[0]);
                assertEquals(1, past.warnings().size(), key[0]);
                assertTrue(past.warnings().get(0).contains(key[0]), past.warnings().get(0));
                assertEquals(List.of(), past.errors(), key[0]);
            }
            ContentLimits all = parse("{\"schema\":1,\"limits\":{\"max_active_objects\":1,"
                    + "\"realization_blocks_per_tick\":64,\"activation_range_m\":100,\"ticketed_chunks\":16,"
                    + "\"durable_state_records\":3}}").contents().orElseThrow().limits();
            assertEquals(1, all.maxActiveObjects());
            assertEquals(64, all.realizationBlocksPerTick());
            assertEquals(100, all.activationRangeMetres());
            assertEquals(16, all.ticketedChunks());
            assertEquals(3, all.durableStateRecords());
        }

        @Test
        @DisplayName("the tuning multiplier out of range is a dropped tuning with a warning, not a refusal")
        void tuningOutOfRange() {
            SpaceContentFiles.ParseResult result =
                    parse("{\"schema\":1,\"tuning\":{\"density_multiplier_permille\":5000}}");
            assertEquals(ContentTuning.none(), result.contents().orElseThrow().tuning());
            assertEquals(1, result.warnings().size());
        }
    }

    @Nested
    @DisplayName("overlay")
    class Overlay {

        private static final String BASE = "{\"schema\":1,\"types\":["
                + "{\"id\":\"voidcraft:rock\",\"class\":\"asteroid\",\"min_radius_m\":6,\"max_radius_m\":40,"
                + "\"individual_range_m\":4000}],"
                + "\"regions\":[{\"id\":\"voidcraft:a\",\"centre\":[0,0],\"radius_m\":100},"
                + "{\"id\":\"voidcraft:b\",\"centre\":[500,0],\"radius_m\":100}],"
                + "\"tuning\":{\"density_multiplier_permille\":800}}";

        @Test
        @DisplayName("an overlay entry replaces the base entry in place, and a new key is appended")
        void replacesAndAppends() {
            ContentContents overlay = contents("{\"schema\":1,\"regions\":["
                    + "{\"id\":\"voidcraft:a\",\"centre\":[1,1],\"radius_m\":999},"
                    + "{\"id\":\"voidcraft:c\",\"centre\":[900,0],\"radius_m\":50}]}");
            ContentContents merged = SpaceContentFiles.overlay(contents(BASE), overlay);
            assertEquals(List.of("voidcraft:a", "voidcraft:b", "voidcraft:c"),
                    merged.regions().stream().map(r -> r.key().toString()).toList());
            assertEquals(999, merged.regions().get(0).radiusMetres());
            assertEquals(1, merged.types().size());
        }

        @Test
        @DisplayName("an overlay that declares tuning wins, and one that does not leaves the base's alone")
        void tuning() {
            ContentContents base = contents(BASE);
            ContentContents declared = contents("{\"schema\":1,\"tuning\":{\"density_multiplier_permille\":2000}}");
            assertEquals(2_000, SpaceContentFiles.overlay(base, declared).tuning().densityMultiplierPermille());
            assertEquals(800, SpaceContentFiles.overlay(base, contents("{\"schema\":1}"))
                    .tuning().densityMultiplierPermille());
        }

        @Test
        @DisplayName("an empty overlay returns the base exactly")
        void emptyOverlay() {
            ContentContents base = contents(BASE);
            assertEquals(base, SpaceContentFiles.overlay(base, ContentContents.empty()));
        }

        @Test
        @DisplayName("an overlay of a different limit applies it")
        void limits() {
            ContentContents base = contents(BASE);
            ContentContents overlay = contents("{\"schema\":1,\"limits\":{\"cells_per_query\":99}}");
            assertEquals(99, SpaceContentFiles.overlay(base, overlay).limits().cellsPerQuery());
            assertNotEquals(99, base.limits().cellsPerQuery());
        }
    }

    @Nested
    @DisplayName("slice 3: anomalies and vessels in the pack")
    class Slice3 {

        private static final String VESSEL = "{\"id\":\"%s\"%s}";

        @Test
        @DisplayName("the default pack carries one ion current, 96 m across, at the Cradle, reachable by teleport")
        void ionCurrentInTheDefaultPack() {
            ContentContents pack = SpaceContentFiles.defaultPack();
            ContentCatalog catalog = ContentCatalog.admit(pack, LAYOUT, SlabBand.G1).catalog();
            ContentType type = catalog.type(key("voidcraft:ion_current")).orElseThrow();
            assertEquals(dev.voidcraft.model.content.ContentClass.ANOMALY, type.contentClass());
            assertEquals(96, type.minRadiusMetres());
            assertEquals(96, type.maxRadiusMetres());
            assertEquals(SkyAppearance.ION_CURRENT, type.appearance());
            assertEquals(8_000, type.individualRangeMetres());
            var current = catalog.curated().stream().filter(o -> o.key().path().equals("cradle_current"))
                    .findFirst().orElseThrow();
            assertEquals(key("voidcraft:ion_current"), current.type());
            assertEquals(150_000, current.x());
            assertEquals(128, current.y());
            assertEquals(400, current.z());
            assertEquals(96, current.radiusMetres());
        }

        @Test
        @DisplayName("class anomaly parses and gets the ion current's look by default; class vessel is dropped by name")
        void anomalyClass() {
            String type = "{\"id\":\"voidcraft:%s\",\"class\":\"%s\",\"min_radius_m\":96,\"max_radius_m\":96,"
                    + "\"individual_range_m\":8000}";
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"types\":["
                    + String.format(type, "ion", "anomaly") + "," + String.format(type, "ship", "vessel") + "]}");
            List<ContentType> types = result.contents().orElseThrow().types();
            assertEquals(List.of(key("voidcraft:ion")), types.stream().map(ContentType::key).toList());
            assertEquals(dev.voidcraft.model.content.ContentClass.ANOMALY, types.get(0).contentClass());
            assertEquals(SkyAppearance.ION_CURRENT, types.get(0).appearance());
            assertEquals(1, result.errors().size(), result.errors().toString());
            assertTrue(result.errors().get(0).contains("voidcraft:ship")
                    && result.errors().get(0).contains("vessels"), result.errors().toString());
        }

        @Test
        @DisplayName("a vessel needs an id alone and gets the vessel look; it may name another look")
        void vesselParses() {
            ContentContents loaded = contents("{\"schema\":1,\"vessels\":["
                    + String.format(VESSEL, "voidcraft:harness", "") + ","
                    + String.format(VESSEL, "voidcraft:patrol", ",\"appearance\":\"station_steel\"") + "]}");
            assertEquals(List.of(key("voidcraft:harness"), key("voidcraft:patrol")),
                    loaded.vessels().stream().map(dev.voidcraft.model.content.VesselDeclaration::key).toList());
            assertEquals(SkyAppearance.VESSEL_HULL, loaded.vessels().get(0).appearance());
            assertEquals(SkyAppearance.STATION_STEEL, loaded.vessels().get(1).appearance());
        }

        @Test
        @DisplayName("an unknown key in a vessel, or vessels that is not an array, refuses the file")
        void vesselRefusals() {
            for (String json : List.of(
                    "{\"schema\":1,\"vessels\":[{\"id\":\"voidcraft:v\",\"at\":[0,0,0]}]}",
                    "{\"schema\":1,\"vessels\":{\"id\":\"voidcraft:v\"}}",
                    "{\"schema\":1,\"vessels\":[7]}",
                    "{\"schema\":1,\"vessels\":[{\"id\":5}]}",
                    "{\"schema\":1,\"vessels\":[{\"id\":\"voidcraft:v\",\"appearance\":3}]}")) {
                SpaceContentFiles.ParseResult result = parse(json);
                assertEquals(java.util.Optional.empty(), result.contents(), "must be refused whole: " + json);
                assertFalse(result.errors().isEmpty(), json);
            }
        }

        @Test
        @DisplayName("a wrong-shape appearance is not hidden by an id with no colon, and a bad id or look drops "
                + "the vessel")
        void vesselShapeIsNotHidden() {
            SpaceContentFiles.ParseResult hidden = parse("{\"schema\":1,\"vessels\":["
                    + "{\"id\":\"nocolon\",\"appearance\":7}]}");
            assertEquals(java.util.Optional.empty(), hidden.contents());
            SpaceContentFiles.ParseResult dropped = parse("{\"schema\":1,\"vessels\":["
                    + "{\"id\":\"nocolon\"},{\"id\":\"voidcraft:look\",\"appearance\":\"plaid\"},"
                    + "{\"id\":\"voidcraft:fine\"}]}");
            assertEquals(List.of(key("voidcraft:fine")), dropped.contents().orElseThrow().vessels().stream()
                    .map(dev.voidcraft.model.content.VesselDeclaration::key).toList());
            assertEquals(2, dropped.droppedElements());
        }

        @Test
        @DisplayName("a repeated vessel id keeps the first and names the second")
        void repeatedVesselId() {
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"vessels\":["
                    + "{\"id\":\"voidcraft:v\",\"appearance\":\"vessel_hull\"},"
                    + "{\"id\":\"voidcraft:v\",\"appearance\":\"station_steel\"}]}");
            assertEquals(1, result.contents().orElseThrow().vessels().size());
            assertEquals(SkyAppearance.VESSEL_HULL, result.contents().orElseThrow().vessels().get(0).appearance());
            assertEquals(1, result.errors().size());
            assertTrue(result.errors().get(0).contains("already used")
                    && result.errors().get(0).contains("voidcraft:v"), result.errors().toString());
        }

        @Test
        @DisplayName("max_vessels and naked_eye_range_m parse at their ceilings and fall back, with a warning "
                + "each, one past them")
        void vesselCaps() {
            String[][] keys = {{"max_vessels", "256"}, {"naked_eye_range_m", "100000"}};
            for (String[] key : keys) {
                SpaceContentFiles.ParseResult atCeiling = parse(
                        "{\"schema\":1,\"limits\":{\"" + key[0] + "\":" + key[1] + "}}");
                assertEquals(List.of(), atCeiling.warnings(), key[0]);
                SpaceContentFiles.ParseResult past = parse("{\"schema\":1,\"limits\":{\"" + key[0] + "\":"
                        + (Integer.parseInt(key[1]) + 1) + "}}");
                assertEquals(ContentLimits.standard(), past.contents().orElseThrow().limits(), key[0]);
                assertEquals(1, past.warnings().size(), key[0]);
                assertTrue(past.warnings().get(0).contains(key[0]), past.warnings().get(0));
                assertTrue(past.warnings().get(0).contains("default"), past.warnings().get(0));
                assertEquals(List.of(), past.errors(), key[0]);
            }
            ContentLimits both = parse("{\"schema\":1,\"limits\":{\"max_vessels\":3,\"naked_eye_range_m\":30000}}")
                    .contents().orElseThrow().limits();
            assertEquals(3, both.maxVessels());
            assertEquals(30_000, both.nakedEyeRangeMetres());
        }

        @Test
        @DisplayName("an overlay replaces a vessel by key and appends a new one")
        void overlayVessels() {
            ContentContents base = contents("{\"schema\":1,\"vessels\":["
                    + "{\"id\":\"voidcraft:a\"},{\"id\":\"voidcraft:b\"}]}");
            ContentContents overlay = contents("{\"schema\":1,\"vessels\":["
                    + "{\"id\":\"voidcraft:a\",\"appearance\":\"station_steel\"},{\"id\":\"voidcraft:c\"}]}");
            ContentContents merged = SpaceContentFiles.overlay(base, overlay);
            assertEquals(List.of(key("voidcraft:a"), key("voidcraft:b"), key("voidcraft:c")),
                    merged.vessels().stream().map(dev.voidcraft.model.content.VesselDeclaration::key).toList());
            assertEquals(SkyAppearance.STATION_STEEL, merged.vessels().get(0).appearance());
            assertEquals(base, SpaceContentFiles.overlay(base, ContentContents.empty()));
        }

        @Test
        @DisplayName("a vessel id with a control character is escaped in the text, and the catalog refuses it")
        void hostileVesselId() {
            SpaceContentFiles.ParseResult result = parse("{\"schema\":1,\"vessels\":["
                    + "{\"id\":\"voidcraft:v\\r\\nFAKE\"},{\"id\":\"voidcraft:v\\r\\nFAKE\"},"
                    + "{\"id\":\"nocolon\\n[ERROR] forged\"}]}");
            assertFalse(result.errors().isEmpty());
            for (String error : result.errors()) {
                assertTrue(error.chars().noneMatch(c -> c < 0x20 || c == 0x7f), error);
            }
            ContentCatalog.Admission admission =
                    ContentCatalog.admit(result.contents().orElseThrow(), LAYOUT, SlabBand.G1);
            assertEquals(SpaceFaultCode.KEY_NOT_REPLICABLE, admission.refusals().get(0).code());
        }
    }

    @Nested
    @DisplayName("the operator file")
    class OperatorFile {

        @Test
        @DisplayName("a missing file is empty content and no errors: the operator simply has none")
        void missing(@TempDir Path dir) {
            SpaceContentFiles.ParseResult result =
                    SpaceContentFiles.readOperatorFile(dir.resolve("space-content.json"));
            assertEquals(ContentContents.empty(), result.contents().orElseThrow());
            assertEquals(List.of(), result.errors());
        }

        @Test
        @DisplayName("a valid file is parsed")
        void valid(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("space-content.json");
            Files.writeString(file, "{\"schema\":1,\"regions\":[{\"id\":\"voidcraft:x\",\"centre\":[0,0],"
                    + "\"radius_m\":5}]}");
            assertEquals(1, SpaceContentFiles.readOperatorFile(file).contents().orElseThrow().regions().size());
        }

        @Test
        @DisplayName("an unreadable path is refused with an error naming the file")
        void unreadable(@TempDir Path dir) {
            SpaceContentFiles.ParseResult result = SpaceContentFiles.readOperatorFile(dir);
            assertEquals(java.util.Optional.empty(), result.contents());
            assertTrue(result.errors().get(0).contains(dir.toString()), result.errors().get(0));
        }

        @Test
        @DisplayName("a file over the size limit is refused without reading it all")
        void oversize(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("space-content.json");
            Files.write(file, new byte[SpaceContentFiles.MAX_FILE_BYTES + 1]);
            SpaceContentFiles.ParseResult result = SpaceContentFiles.readOperatorFile(file);
            assertEquals(java.util.Optional.empty(), result.contents());
            assertFalse(result.errors().isEmpty());
        }

        @Test
        @DisplayName("a malformed file is refused and the error names it")
        void malformed(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("space-content.json");
            Files.writeString(file, "{\"schema\":1,");
            SpaceContentFiles.ParseResult result = SpaceContentFiles.readOperatorFile(file);
            assertEquals(java.util.Optional.empty(), result.contents());
            assertTrue(result.errors().get(0).contains("space-content.json"), result.errors().get(0));
        }
    }
    @Nested
    @DisplayName("vessels that ask to be built (Issue #414, ADR-0111 D3)")
    class SpawningVessels {

        private static String file(String... vessels) {
            return "{\"schema\":1,\"vessels\":[" + String.join(",", vessels) + "]}";
        }

        private static String vessel(String id, String spawnBody) {
            return "{\"id\":\"" + id + "\",\"spawn\":{" + spawnBody + "}}";
        }

        private static final String GOOD = "\"template\":\"voidcraft:survey_skiff\",\"at\":[150000,128,900],"
                + "\"facing\":\"west\",\"revision\":2";

        @Test
        @DisplayName("a spawn is read as written, and facing and revision default to south and 1")
        void read() {
            ContentContents contents = contents(file(vessel("pack:skiff", GOOD), vessel("pack:plain",
                    "\"template\":\"voidcraft:survey_skiff\",\"at\":[1,2,3]")));
            VesselSpawn spawn = contents.vessels().get(0).spawn().orElseThrow();
            assertEquals(new VesselSpawn(key("voidcraft:survey_skiff"), 2, 150_000, 128, 900, BlockFacing.WEST), spawn);
            assertEquals(new VesselSpawn(key("voidcraft:survey_skiff"), 1, 1, 2, 3, BlockFacing.SOUTH),
                    contents.vessels().get(1).spawn().orElseThrow());
        }

        @Test
        @DisplayName("a vessel with no spawn is slice 3's tracked reference, unchanged")
        void trackedStaysTracked() {
            ContentContents contents = contents(file("{\"id\":\"pack:tracked\"}"));
            assertEquals(java.util.Optional.empty(), contents.vessels().get(0).spawn());
        }

        @Test
        @DisplayName("a revision of 0 or 10,000, a bow of up or sideways, and a template key with no colon each drop "
                + "that declaration, by name, and the rest applies")
        void droppedByName() {
            SpaceContentFiles.ParseResult result = parse(file(
                    vessel("pack:zero", "\"template\":\"voidcraft:t\",\"at\":[0,0,0],\"revision\":0"),
                    vessel("pack:huge", "\"template\":\"voidcraft:t\",\"at\":[0,0,0],\"revision\":10000"),
                    vessel("pack:up", "\"template\":\"voidcraft:t\",\"at\":[0,0,0],\"facing\":\"up\""),
                    vessel("pack:askew", "\"template\":\"voidcraft:t\",\"at\":[0,0,0],\"facing\":\"sideways\""),
                    vessel("pack:colonless", "\"template\":\"nocolon\",\"at\":[0,0,0]"),
                    vessel("pack:fine", GOOD)));
            assertEquals(List.of(key("pack:fine")),
                    result.contents().orElseThrow().vessels().stream().map(v -> v.key()).toList());
            assertEquals(5, result.droppedElements());
            for (String name : List.of("pack:zero", "pack:huge", "pack:up", "pack:askew", "pack:colonless")) {
                assertTrue(result.errors().stream().anyMatch(e -> e.contains(name) && e.contains("was dropped")),
                        name + " in " + result.errors());
            }
        }

        @Test
        @DisplayName("a spawn of the wrong shape refuses the file whole, as every wrong shape does: an unknown key, "
                + "two coordinates, a fraction, a missing template")
        void shapeRefusesTheFile() {
            for (String body : List.of(
                    GOOD + ",\"speed\":3",
                    "\"template\":\"voidcraft:t\",\"at\":[1,2]",
                    "\"template\":\"voidcraft:t\",\"at\":[1,2.5,3]",
                    "\"at\":[1,2,3]")) {
                SpaceContentFiles.ParseResult result = parse(file(vessel("pack:bad", body)));
                assertEquals(java.util.Optional.empty(), result.contents(), body);
                assertFalse(result.errors().isEmpty(), body);
            }
        }

        @Test
        @DisplayName("a repeated vessel id keeps the first and names the later")
        void repeatedId() {
            SpaceContentFiles.ParseResult result = parse(file(vessel("pack:skiff", GOOD), vessel("pack:skiff",
                    "\"template\":\"voidcraft:other\",\"at\":[9,9,9]")));
            assertEquals(1, result.contents().orElseThrow().vessels().size());
            assertEquals(key("voidcraft:survey_skiff"),
                    result.contents().orElseThrow().vessels().get(0).spawn().orElseThrow().template());
            assertTrue(result.errors().stream().anyMatch(e -> e.contains("pack:skiff") && e.contains("already")),
                    result.errors().toString());
        }

        @Test
        @DisplayName("the three vessel limits fall back with a warning past their ceilings, and are taken inside them")
        void limits() {
            SpaceContentFiles.ParseResult past = parse("{\"schema\":1,\"limits\":{\"max_spawned_vessels\":9,"
                    + "\"max_vessel_blocks\":25001,\"vessel_blocks_per_tick\":4097}}");
            ContentLimits defaults = ContentLimits.standard();
            ContentLimits fallen = past.contents().orElseThrow().limits();
            assertEquals(defaults.maxSpawnedVessels(), fallen.maxSpawnedVessels());
            assertEquals(defaults.maxVesselBlocks(), fallen.maxVesselBlocks());
            assertEquals(defaults.vesselBlocksPerTick(), fallen.vesselBlocksPerTick());
            assertEquals(3, past.warnings().size(), past.warnings().toString());
            ContentLimits taken = contents("{\"schema\":1,\"limits\":{\"max_spawned_vessels\":8,"
                    + "\"max_vessel_blocks\":1000,\"vessel_blocks_per_tick\":512}}").limits();
            assertEquals(8, taken.maxSpawnedVessels());
            assertEquals(1_000, taken.maxVesselBlocks());
            assertEquals(512, taken.vesselBlocksPerTick());
        }

        @Test
        @DisplayName("an operator's vessel replaces the default pack's of the same id, and templates are carried over")
        void overlay() {
            ContentContents base = contents(file(vessel("pack:skiff", GOOD)));
            ContentContents operator = contents(file(vessel("pack:skiff",
                    "\"template\":\"voidcraft:survey_skiff\",\"at\":[5,128,5]")));
            ContentContents merged = SpaceContentFiles.overlay(base, operator);
            assertEquals(1, merged.vessels().size());
            assertEquals(5, merged.vessels().get(0).spawn().orElseThrow().x());
        }
    }
}
