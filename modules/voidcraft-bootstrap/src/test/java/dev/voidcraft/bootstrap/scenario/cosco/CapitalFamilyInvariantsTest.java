package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockRegion;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * "The same ship, smaller" as testable properties of the generator and its layout (Issue #337), not as an
 * impression of two pictures.
 *
 * <p>Two kinds of property. The <b>family ratios</b> are fractions of the hull's length that the Cosco and the
 * Tempest must share within a tolerance stated beside each: the saucer, secondary hull, nacelle length and
 * placement, neck, and the bounding box. The <b>human-scale floors</b> are the few features a person needs at
 * one absolute size ({@link ScaleTuning}): a stairwell fits in a nacelle however small the ship, so the
 * Tempest's nacelles, pylons and bridge module are proportionally fatter than the Cosco's. Each floor's
 * deviation from the family ratio is bounded here too, so a floor cannot creep. Then the <b>structure</b>:
 * every region has blocks, the nacelles stand apart from each other and the hull, the bridge sits on the
 * saucer's crown on the centre line, and the neck joins saucer to secondary hull without a gap.
 */
class CapitalFamilyInvariantsTest {

    private static CoscoShape shape(HullProfile profile) {
        return new CoscoShape(profile.length(), profile.tuning());
    }

    private static void within(String what, double tempest, double cosco, double tolerance) {
        assertEquals(cosco, tempest, Math.abs(cosco) * tolerance, what + ": the Tempest's " + tempest
                + " against the Cosco's " + cosco + " (tolerance " + tolerance * 100 + "%)");
    }

    // ------------------------------------------------------------------ family ratios

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HullProfile.class, names = "COSCO", mode = EnumSource.Mode.EXCLUDE)
    void theSilhouetteIsTheCoscosScaledToTheLength(HullProfile profile) {
        CoscoShape cosco = shape(HullProfile.COSCO);
        CoscoShape sister = shape(profile);
        double c = cosco.length();
        double t = sister.length();
        // Exact (to rounding): the saucer, the secondary hull, the nacelles' length and the neck are the Cosco's
        // fractions, and the generator draws them from the length alone.
        within("saucer radius / length", sister.saucer().radius() / t, cosco.saucer().radius() / c, 0.01);
        within("saucer centre z / length", sister.saucer().cz() / t, cosco.saucer().cz() / c, 0.01);
        within("secondary hull length / length", 2 * sister.secondary().rz() / t, 2 * cosco.secondary().rz() / c,
                0.01);
        within("secondary hull beam / saucer radius", sister.secondary().rx() / sister.saucer().radius(),
                cosco.secondary().rx() / cosco.saucer().radius(), 0.01);
        within("secondary hull height / length", sister.secondary().ry() / t, cosco.secondary().ry() / c, 0.01);
        within("secondary hull centre z / length", sister.secondary().cz() / t, cosco.secondary().cz() / c, 0.01);
        within("nacelle length / length", (sister.portNacelle().frontZ() - sister.portNacelle().rearZ()) / t,
                (cosco.portNacelle().frontZ() - cosco.portNacelle().rearZ()) / c, 0.01);
        within("nacelle offset / saucer radius", Math.abs(sister.portNacelle().cx()) / sister.saucer().radius(),
                Math.abs(cosco.portNacelle().cx()) / cosco.saucer().radius(), 0.02);
        within("neck half width / saucer radius", sister.neck().topHalfWidth() / sister.saucer().radius(),
                cosco.neck().topHalfWidth() / cosco.saucer().radius(), 0.01);
        within("neck chord / length", sister.neck().topChord() / t, cosco.neck().topChord() / c, 0.01);
        within("pylon chord / length", sister.portPylon().chord() / t, cosco.portPylon().chord() / c, 0.01);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HullProfile.class, names = "COSCO", mode = EnumSource.Mode.EXCLUDE)
    void theBoundingBoxKeepsTheCoscosAspect(HullProfile profile) {
        BlockRegion cosco = shape(HullProfile.COSCO).bounds();
        BlockRegion sister = shape(profile).bounds();
        double cl = extent(cosco.min().z(), cosco.max().z());
        double tl = extent(sister.min().z(), sister.max().z());
        // Beam : length is the family's; height : length is taller by the human-scale floors (bounded below).
        within("beam / length", extent(sister.min().x(), sister.max().x()) / tl,
                extent(cosco.min().x(), cosco.max().x()) / cl, 0.03);
        within("height / length", extent(sister.min().y(), sister.max().y()) / tl,
                extent(cosco.min().y(), cosco.max().y()) / cl, 0.15);
        assertTrue(tl >= profile.length() && tl <= profile.length() + 8,
                "her overall length is the design length plus her bussard caps and stern: " + tl);
    }

    private static double extent(int low, int high) {
        return high - low + 1.0;
    }

    // ------------------------------------------------------------------ human-scale floors, bounded

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HullProfile.class, names = "COSCO", mode = EnumSource.Mode.EXCLUDE)
    void theHumanScaleFloorsAreFatterThanTheFamilyRatioByAtMostTheirBound(HullProfile profile) {
        CoscoShape cosco = shape(HullProfile.COSCO);
        CoscoShape sister = shape(profile);
        double c = cosco.length();
        double t = sister.length();
        ScaleTuning tuning = profile.tuning();
        // A floor is the larger of the family fraction and a named absolute minimum, so it never makes a feature
        // thinner than the family ratio, and the minimum is what the Tempest's feature measures.
        assertTrue(sister.portNacelle().radius() >= tuning.minNacelleRadius(), "nacelle radius floor");
        assertTrue(sister.portPylon().thickness() >= tuning.minPylonThickness(), "pylon thickness floor");
        assertTrue(sister.bridgeModule().radius() >= tuning.minBridgeModuleRadius(), "bridge module floor");
        assertTrue(sister.portNacelle().radius() / t >= cosco.portNacelle().radius() / c * 0.99,
                "never thinner than the family ratio");
        assertTrue(sister.portPylon().thickness() / t >= cosco.portPylon().thickness() / c * 0.99);
        // Bounds on the deviation: measured at 256 as x1.35, x1.83 and x1.65 (nacelle radius, pylon thickness,
        // bridge module radius / saucer radius). A change that fattens one past its bound fails here.
        assertTrue(sister.portNacelle().radius() / t <= cosco.portNacelle().radius() / c * 1.5,
                "nacelle radius within 1.5x the family ratio");
        assertTrue(sister.portPylon().thickness() / t <= cosco.portPylon().thickness() / c * 2.0,
                "pylon thickness within 2x the family ratio");
        assertTrue(sister.bridgeModule().radius() / sister.saucer().radius()
                <= cosco.bridgeModule().radius() / cosco.saucer().radius() * 1.75,
                "bridge module within 1.75x the family ratio");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HullProfile.class, names = "TEMPEST", mode = EnumSource.Mode.EXCLUDE)
    void theFloorsAreANoOpAtTheCoscosSize(HullProfile profile) {
        // The Cosco's own natural sizes already exceed the Tempest's floors, so the floors cannot have moved her.
        // (The neck overlap is not a floor: it is additive, and the Tempest alone asks for it.)
        assertEquals(ScaleTuning.NONE, profile.tuning());
        CoscoShape cosco = shape(profile);
        CoscoShape floored = new CoscoShape(profile.length(), new ScaleTuning(ScaleTuning.TEMPEST.minNacelleRadius(),
                ScaleTuning.TEMPEST.minPylonThickness(), 2, ScaleTuning.TEMPEST.minBridgeModuleRadius(), 0.0, false));
        assertTrue(cosco.portNacelle().radius() > ScaleTuning.TEMPEST.minNacelleRadius());
        assertTrue(cosco.portPylon().thickness() > ScaleTuning.TEMPEST.minPylonThickness());
        assertTrue(cosco.bridgeModule().radius() > ScaleTuning.TEMPEST.minBridgeModuleRadius());
        assertEquals(cosco.portNacelle().radius(), floored.portNacelle().radius(), 1e-9,
                "the Tempest's nacelle floor changes nothing at the Cosco's length");
        assertEquals(cosco.portPylon().thickness(), floored.portPylon().thickness(), 1e-9,
                "the Tempest's pylon floor changes nothing at the Cosco's length");
        assertEquals(cosco.bridgeModule().radius(), floored.bridgeModule().radius(), 1e-9,
                "the Tempest's bridge-module floor changes nothing at the Cosco's length");
    }

    // ------------------------------------------------------------------ structure

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyRegionHasBlocksAndEveryPartIsPresent(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoShape shape = raster.hull.shape();
        Map<CoscoShape.Region, Long> blocks = new EnumMap<>(CoscoShape.Region.class);
        for (int x = raster.minX; x < raster.minX + raster.sizeX; x++) {
            for (int y = raster.minY; y < raster.minY + raster.sizeY; y++) {
                for (int z = raster.minZ; z < raster.minZ + raster.sizeZ; z++) {
                    if (raster.at(x, y, z) != null) {
                        CoscoShape.Region region = shape.regionOf(x, y, z);
                        if (region != null) {
                            blocks.merge(region, 1L, Long::sum);
                        }
                    }
                }
            }
        }
        for (CoscoShape.Region region : CoscoShape.Region.values()) {
            assertTrue(blocks.getOrDefault(region, 0L) > 1_000L, profile + " has blocks in " + region + ": " + blocks);
        }
        assertEquals(Set.of(CoscoShape.Region.values()), blocks.keySet());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void twoNacellesStandApartFromEachOtherAndFromTheHull(HullProfile profile) {
        CoscoShape shape = shape(profile);
        CoscoShape.Capsule port = shape.portNacelle();
        CoscoShape.Capsule starboard = shape.starboardNacelle();
        assertTrue(port.cx() > 0 && starboard.cx() < 0, "one each side of the centre line");
        assertEquals(port.cx(), -starboard.cx(), 1e-9, "mirrored");
        double between = 2 * Math.abs(port.cx()) - 2 * port.radius();
        assertTrue(between > 4 * port.radius(), "daylight between the nacelles: " + between);
        double fromHull = Math.abs(port.cx()) - port.radius() - shape.secondary().rx();
        assertTrue(fromHull > port.radius(), "daylight between a nacelle and the secondary hull: " + fromHull);
        assertTrue(Math.abs(port.cx()) - port.radius() > 0.0);
        assertTrue(port.frontZ() - port.rearZ() > 0.35 * shape.length(), "a nacelle is long");
        // Each is joined to the hull by its own pylon.
        assertTrue(shape.portPylon().tipX() > 0 && shape.starboardPylon().tipX() < 0);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theBridgeStandsOnTheSaucersCrownOnTheCentreLine(HullProfile profile) {
        CoscoShape shape = shape(profile);
        CoscoShape.BridgeModule bridge = shape.bridgeModule();
        CoscoShape.Saucer saucer = shape.saucer();
        assertEquals(saucer.cx(), bridge.cx(), 1.0, "on the centre line");
        double r = Math.hypot(bridge.cx() - saucer.cx(), bridge.cz() - saucer.cz());
        assertTrue(r < 0.4 * saucer.radius(), "over the crown, not out on the rim: " + r);
        assertTrue(bridge.bottomY() >= saucer.topAt(r) - 8.0 && bridge.bottomY() <= saucer.topAt(r),
                "rooted in the upper face, a few cells under its skin: " + bridge.bottomY() + " vs "
                        + saucer.topAt(r));
        assertTrue(bridge.topY() > saucer.topAt(0.0), "above the saucer");
        assertTrue(shape.bridgeFloor() > shape.crownDeckFloor() - 1, "the bridge deck is the top one");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theNeckJoinsTheSaucerToTheSecondaryHullWithoutAGap(HullProfile profile) {
        CoscoShape shape = shape(profile);
        CoscoShape.Neck neck = shape.neck();
        // Down the neck's own centre line, from the bridge to the keel.
        int top = (int) Math.ceil(shape.bridgeModule().topY());
        int bottom = (int) Math.floor(shape.secondary().cy() - shape.secondary().ry());
        boolean sawSaucer = false;
        boolean sawNeck = false;
        boolean sawSecondary = false;
        for (int y = top; y >= bottom; y--) {
            int z = (int) Math.round(y >= neck.bottomY() && y <= neck.topY() ? neck.centreZAt(y)
                    : y > neck.topY() ? neck.topZ() : neck.bottomZ());
            boolean inside = shape.inside(0, y, z);
            CoscoShape.Region region = shape.regionOf(0, y, z);
            if (inside && region == CoscoShape.Region.SAUCER || inside && region == CoscoShape.Region.BRIDGE) {
                sawSaucer = true;
            }
            if (inside && region == CoscoShape.Region.NECK) {
                assertTrue(sawSaucer, "the neck is entered from the saucer, not from air, at y " + y);
                sawNeck = true;
            }
            if (inside && region == CoscoShape.Region.SECONDARY && sawNeck) {
                sawSecondary = true;
            }
            if (sawSaucer && !sawSecondary) {
                assertTrue(inside, "no gap between the saucer and the secondary hull on the neck's line at y " + y
                        + " (z " + z + ")");
            }
        }
        assertTrue(sawSaucer && sawNeck && sawSecondary, profile + ": saucer, neck and secondary hull on one line");
    }

    // ------------------------------------------------------------------ the family's rooms and ledgers

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyRoomKindTheCoscoHasIsPlacedAboardEveryHull(HullProfile profile) {
        Set<CoscoRooms.Kind> cosco = kinds(CoscoRaster.of(HullProfile.COSCO).hull.layout());
        Set<CoscoRooms.Kind> placed = kinds(CoscoRaster.of(profile).hull.layout());
        Set<CoscoRooms.Kind> everyKind = new java.util.HashSet<>(Set.of(CoscoRooms.Kind.values()));
        everyKind.remove(CoscoRooms.Kind.HANGAR);
        assertEquals(everyKind, cosco, "the Cosco has every kind of room but the Hangar, which is the Tender's");
        assertEquals(cosco, placed, profile + " has every kind of room the Cosco has");
    }

    private static Set<CoscoRooms.Kind> kinds(CoscoLayout layout) {
        Set<CoscoRooms.Kind> kinds = new java.util.HashSet<>();
        layout.rooms().forEach(room -> kinds.add(room.kind()));
        return kinds;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void whatCannotBePlacedOrIsAdaptedIsNamedExactly(HullProfile profile) {
        CoscoLayout layout = CoscoRaster.of(profile).hull.layout();
        HullExpectations expect = HullExpectations.of(profile);
        assertEquals(expect.unplacedRooms().size(), layout.unplacedRooms().size(), "rooms named as unplaced: "
                + layout.unplacedRooms());
        for (String room : expect.unplacedRooms()) {
            assertTrue(layout.unplacedRooms().stream().anyMatch(each -> each.startsWith(room)),
                    room + " is named as unplaced: " + layout.unplacedRooms());
        }
        assertEquals(expect.adaptations(), new TreeSet<>(layout.adaptations()),
                "what her plan moved or trimmed to fit, exactly");
        assertEquals(expect.omissions(), new TreeSet<>(layout.omissions()), "what she is left without, exactly");
    }

    @org.junit.jupiter.api.Test
    void aCompactPlanRefusesALengthItCannotHoldInsteadOfFailingInsideAnIndex() {
        IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new CoscoHull(ScaleTuning.COMPACT_MIN_LENGTH - 1, HullProfile.TEMPEST).layout());
        assertTrue(refused.getMessage().contains("compact plan needs a hull at least"), refused.getMessage());
    }
}
