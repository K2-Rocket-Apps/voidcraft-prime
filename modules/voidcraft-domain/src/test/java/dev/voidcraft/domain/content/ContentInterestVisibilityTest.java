package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D9 to D11: what each observer is told about an anomaly and a vessel, decided per observer before
 * projection, and the identity of everything an observer is told as they approach it and leave.
 */
class ContentInterestVisibilityTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final LodPolicy LOD = LodPolicy.standard();
    private static final ActorKey ALICE = new ActorKey(11);
    private static final ActorKey BOB = new ActorKey(12);
    private static final CelestialKey ION_TYPE = new CelestialKey("voidcraft", "ion_current");
    private static final CelestialKey CURRENT = new CelestialKey("voidcraft", "cradle_current");
    private static final CelestialKey HARNESS = new CelestialKey("voidcraft", "harness");
    private static final CelestialKey PATROL = new CelestialKey("voidcraft", "patrol");
    private static final ShipKey SHIP_ONE = new ShipKey(1);
    private static final ShipKey SHIP_TWO = new ShipKey(2);
    /** The anomaly's block, as the Cradle's default pack has it. */
    private static final double CX = 150_000.5;
    private static final double CY = 128.5;
    private static final double CZ = 400.5;

    private static ContentType ion(long range) {
        return new ContentType(ION_TYPE, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, range,
                OptionalLong.empty());
    }

    private static ContentLimits limits(int nakedEye) {
        ContentLimits base = ContentLimits.standard();
        return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(), base.maxCurated(),
                base.maxAddressableObjects(), base.projectedPerObserver(), base.plannedCellCache(),
                base.cellsPerQuery(), base.maxActiveObjects(), base.realizationBlocksPerTick(),
                base.activationRangeMetres(), base.ticketedChunks(), base.durableStateRecords(), base.maxVessels(),
                nakedEye);
    }

    private static ContentCatalog catalog(ContentContents contents) {
        ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
        assertEquals(List.of(), admission.refusals());
        return admission.catalog();
    }

    private static ContentContents pack(ContentTuning tuning, ContentLimits limits, List<ContentType> types,
            List<CuratedObject> curated, List<VesselDeclaration> vessels) {
        return new ContentContents(List.of(), List.of(), Map.of(), types, List.of(), List.of(), curated, tuning,
                limits, vessels);
    }

    private static ContentInterest interest(ContentCatalog catalog) {
        ContentInterest interest = new ContentInterest(LAYOUT, LOD);
        interest.install(catalog, Optional.empty());
        return interest;
    }

    private static Optional<CelestialProjection> told(ContentInterest interest, Visibility visibility,
            WorldPoint observer, CelestialKey key) {
        return interest.project(observer, 2, visibility).entries().stream()
                .filter(entry -> entry.key().equals(key)).findFirst();
    }

    @Nested
    @DisplayName("an anomaly is told only to a player who discovered it")
    class Anomalies {

        private final DiscoveryLedger ledger = new DiscoveryLedger(new RecordCap(100));
        private final ContentInterest interest = interest(catalog(pack(ContentTuning.none(),
                ContentLimits.standard(), List.of(ion(8_000)),
                List.of(new CuratedObject(CURRENT, ION_TYPE, 150_000, 128, 400, 96)), List.of())));

        private WorldPoint away(double metres) {
            return new WorldPoint(CX + metres, CY, CZ);
        }

        @Test
        @DisplayName("undiscovered, it is absent at 50 m, 96 m and 500 m: nothing is built for the observer")
        void hiddenUntilDiscovered() {
            Visibility alice = Visibility.of(ledger, ALICE, Optional.empty());
            for (double metres : new double[] {0, 50, 96, 500, 2_000}) {
                assertEquals(Optional.empty(), told(interest, alice, away(metres), CURRENT), metres + " m");
                assertEquals(Optional.empty(), told(interest, Visibility.NONE, away(metres), CURRENT), metres + " m");
            }
            assertEquals(List.of(), interest.project(away(0), 2).entries(), "the two-argument form tells nothing");
        }

        @Test
        @DisplayName("discovered, it is SIMULATED inside its field and at exactly 96 m, then an ordinary glyph with "
                + "the ion current's kind and look, and gone beyond the type's 8,000 m")
        void discovered() {
            ledger.record(ALICE, CURRENT);
            Visibility alice = Visibility.of(ledger, ALICE, Optional.empty());
            for (double metres : new double[] {0, 1, 50, 96}) {
                CelestialProjection entry = told(interest, alice, away(metres), CURRENT).orElseThrow();
                assertEquals(SpaceLod.SIMULATED, entry.lod(), metres + " m");
                assertEquals(CelestialKind.ANOMALY, entry.kind());
            }
            for (double metres : new double[] {97, 400, 2_000}) {
                CelestialProjection entry = told(interest, alice, away(metres), CURRENT).orElseThrow();
                assertEquals(SpaceLod.NEAR_FIELD, entry.lod(), metres + " m");
                assertEquals(CelestialKind.ANOMALY, entry.kind());
                assertEquals(SkyAppearance.ION_CURRENT, entry.appearance());
                assertEquals(Math.atan2(96.0, metres), entry.angularRadiusRadians(), 1.0e-12);
                assertEquals(-1.0, entry.direction().x(), 1.0e-12, "it lies the other way from the observer");
            }
            assertEquals(SpaceLod.SHELL, told(interest, alice, away(6_000), CURRENT).orElseThrow().lod());
            assertEquals(Optional.empty(), told(interest, alice, away(8_001), CURRENT));
        }

        @Test
        @DisplayName("the same interest asked for two players tells the discoverer and not the other")
        void perObserver() {
            ledger.record(ALICE, CURRENT);
            Visibility alice = Visibility.of(ledger, ALICE, Optional.empty());
            Visibility bob = Visibility.of(ledger, BOB, Optional.empty());
            assertTrue(told(interest, alice, away(300), CURRENT).isPresent());
            assertEquals(Optional.empty(), told(interest, bob, away(300), CURRENT));
            ledger.record(BOB, CURRENT);
            assertTrue(told(interest, bob, away(300), CURRENT).isPresent(), "a live view: bob's own discovery counts");
        }

        @Test
        @DisplayName("a disabled type is neither told nor found, even to a player who discovered it")
        void disabledType() {
            ContentInterest disabled = interest(catalog(pack(new ContentTuning(1_000, Set.of(ION_TYPE)),
                    ContentLimits.standard(), List.of(ion(8_000)),
                    List.of(new CuratedObject(CURRENT, ION_TYPE, 150_000, 128, 400, 96)), List.of())));
            ledger.record(ALICE, CURRENT);
            assertEquals(Optional.empty(),
                    told(disabled, Visibility.of(ledger, ALICE, Optional.empty()), away(300), CURRENT));
            assertEquals(List.of(), disabled.anomaliesContaining(away(0)));
            assertFalse(disabled.hasAnomalies());
        }

        @Test
        @DisplayName("anomaliesContaining finds the field at exactly 96 m and not at 96.001 or a metre outside")
        void containing() {
            assertTrue(interest.hasAnomalies());
            assertEquals(CURRENT, interest.anomaliesContaining(away(0)).get(0).key());
            assertEquals(1, interest.anomaliesContaining(away(96.0)).size());
            assertEquals(1, interest.anomaliesContaining(away(95.999)).size());
            assertEquals(List.of(), interest.anomaliesContaining(away(96.001)));
            assertEquals(List.of(), interest.anomaliesContaining(away(97.0)));
            assertEquals(List.of(), interest.anomaliesContaining(new WorldPoint(CX, CY + 97.0, CZ)));
            assertEquals(List.of(), interest.anomaliesContaining(new WorldPoint(0.5, 0.5, 0.5)),
                    "nowhere near, in another sector");
            SpaceObject found = interest.anomaliesContaining(away(10)).get(0);
            assertEquals(ContentClass.ANOMALY, found.contentClass());
            assertEquals(96, found.radiusMetres());
        }

        @Test
        @DisplayName("a field across a sector boundary is found from both sides")
        void acrossASectorBoundary() {
            long edge = LAYOUT.spanMetres() / 2;
            ContentInterest straddling = interest(catalog(pack(ContentTuning.none(), ContentLimits.standard(),
                    List.of(ion(8_000)), List.of(new CuratedObject(CURRENT, ION_TYPE, edge - 20, 128, 0, 96)),
                    List.of())));
            assertEquals(1, straddling.anomaliesContaining(new WorldPoint(edge - 20 + 0.5 - 50, 128.5, 0.5)).size());
            assertEquals(1, straddling.anomaliesContaining(new WorldPoint(edge - 20 + 0.5 + 60, 128.5, 0.5)).size(),
                    "40 m beyond the sector edge, still inside its 96 m field");
        }
    }

    @Nested
    @DisplayName("a vessel is told to everyone in naked-eye range but the crew aboard it")
    class Vessels {

        private final RecordCap cap = new RecordCap(100);
        private final VesselRegistry registry = new VesselRegistry(cap);

        private ContentInterest tracking(int nakedEye) {
            ContentCatalog catalog = catalog(pack(ContentTuning.none(), limits(nakedEye), List.of(), List.of(),
                    List.of(new VesselDeclaration(HARNESS, SkyAppearance.VESSEL_HULL),
                            new VesselDeclaration(PATROL, SkyAppearance.STATION_STEEL))));
            registry.install(catalog.vessels());
            ContentInterest interest = interest(catalog);
            interest.attachVessels(registry);
            return interest;
        }

        private void place(CelestialKey vessel, ShipKey ship, double x) {
            registry.bind(vessel, ship);
            Map<ShipKey, VesselPose> poses = new java.util.HashMap<>();
            registry.boundShips().forEach(bound -> poses.put(bound, new VesselPose(
                    new WorldPoint(bound.equals(ship) ? x : 0.5, 128.5, 0.5), 6.0)));
            registry.update(poses);
        }

        private WorldPoint observerAt(double x) {
            return new WorldPoint(x, 128.5, 0.5);
        }

        @Test
        @DisplayName("it is told with its own look and kind, the unit direction to the ship and the size its extent "
                + "gives, and the level that size earns")
        void told() {
            ContentInterest interest = tracking(20_000);
            place(HARNESS, SHIP_ONE, 10_000.5);
            CelestialProjection far = ContentInterestVisibilityTest.told(interest, Visibility.NONE, observerAt(0.5),
                    HARNESS).orElseThrow();
            assertEquals(CelestialKind.VESSEL, far.kind());
            assertEquals(SkyAppearance.VESSEL_HULL, far.appearance());
            assertEquals(SpaceLod.IMPOSTOR, far.lod(), "6 m at 10 km is 0.0006 rad");
            assertEquals(Math.atan2(6.0, 10_000.0), far.angularRadiusRadians(), 1.0e-12);
            assertEquals(1.0, far.direction().x(), 1.0e-12);
            assertEquals(SpaceLod.SHELL, ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(10_000.5 - 3_000), HARNESS).orElseThrow().lod(), "0.002 rad");
            assertEquals(SpaceLod.NEAR_FIELD, ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(10_000.5 - 200), HARNESS).orElseThrow().lod(), "0.03 rad, 194 m from its edge");
        }

        @Test
        @DisplayName("the naked-eye range is inclusive: 19,999 m and 20,000 m are told, 20,001 m is not")
        void nakedEyeBoundary() {
            ContentInterest interest = tracking(20_000);
            place(HARNESS, SHIP_ONE, 0.5);
            for (double metres : new double[] {19_999, 20_000}) {
                assertTrue(ContentInterestVisibilityTest.told(interest, Visibility.NONE, observerAt(0.5 + metres),
                        HARNESS).isPresent(), metres + " m");
            }
            assertEquals(Optional.empty(), ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(0.5 + 20_001), HARNESS));
            assertEquals(Optional.empty(), ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(0.5 - 20_001), HARNESS), "the other side too");
        }

        @Test
        @DisplayName("the range is the catalog's limit: raised to 30,000 m a ship at 25,000 m is told")
        void rangeIsTheLimit() {
            ContentInterest interest = tracking(30_000);
            place(HARNESS, SHIP_ONE, 0.5);
            assertTrue(ContentInterestVisibilityTest.told(interest, Visibility.NONE, observerAt(25_000.5),
                    HARNESS).isPresent());
            assertEquals(Optional.empty(), ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(30_001.5), HARNESS));
        }

        @Test
        @DisplayName("the ship an observer is aboard is never told to them, at any distance, while others are told")
        void neverTheShipYouAreAboard() {
            ContentInterest interest = tracking(20_000);
            place(HARNESS, SHIP_ONE, 0.5);
            Visibility crew = Visibility.of(new DiscoveryLedger(new RecordCap(10)), ALICE, Optional.of(SHIP_ONE));
            Visibility elsewhere = Visibility.of(new DiscoveryLedger(new RecordCap(10)), BOB, Optional.of(SHIP_TWO));
            for (double metres : new double[] {0.0, 2.0, 5.0, 100.0, 198.0, 10_000.0}) {
                assertEquals(Optional.empty(), ContentInterestVisibilityTest.told(interest, crew,
                        observerAt(0.5 + metres), HARNESS), "aboard, " + metres + " m");
                assertTrue(ContentInterestVisibilityTest.told(interest, elsewhere, observerAt(0.5 + metres),
                        HARNESS).isPresent() || metres == 0.0, "aboard something else, " + metres + " m");
            }
        }

        @Test
        @DisplayName("inside the ship's bounding sphere and not aboard, or within 192 m of its edge, it is SIMULATED "
                + "and never a glyph")
        void simulatedNearTheHull() {
            ContentInterest interest = tracking(20_000);
            place(HARNESS, SHIP_ONE, 0.5);
            assertEquals(SpaceLod.SIMULATED, ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(0.5 + 3.0), HARNESS).orElseThrow().lod(), "inside the sphere of 6 m");
            assertEquals(SpaceLod.SIMULATED, ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(0.5 + 198.0), HARNESS).orElseThrow().lod(), "192 m from the edge");
            assertEquals(SpaceLod.NEAR_FIELD, ContentInterestVisibilityTest.told(interest, Visibility.NONE,
                    observerAt(0.5 + 199.0), HARNESS).orElseThrow().lod(), "193 m from the edge");
        }

        @Test
        @DisplayName("two vessels are two entries with their own keys, and a vessel that stops being tracked "
                + "disappears and returns")
        void twoVessels() {
            ContentInterest interest = tracking(20_000);
            place(HARNESS, SHIP_ONE, 5_000.5);
            place(PATROL, SHIP_TWO, 9_000.5);
            List<CelestialProjection> entries = interest.project(observerAt(0.5), 2, Visibility.NONE).entries();
            assertEquals(Set.of(HARNESS, PATROL), keysOf(entries));
            assertEquals(2, entries.size());
            assertEquals(SkyAppearance.STATION_STEEL, entries.stream().filter(e -> e.key().equals(PATROL))
                    .findFirst().orElseThrow().appearance());
            registry.update(Map.of(SHIP_ONE, new VesselPose(new WorldPoint(5_000.5, 128.5, 0.5), 6.0)));
            assertEquals(Set.of(HARNESS), keysOf(interest.project(observerAt(0.5), 2, Visibility.NONE).entries()));
            registry.update(Map.of(SHIP_ONE, new VesselPose(new WorldPoint(5_000.5, 128.5, 0.5), 6.0),
                    SHIP_TWO, new VesselPose(new WorldPoint(9_000.5, 128.5, 0.5), 6.0)));
            assertEquals(Set.of(HARNESS, PATROL), keysOf(interest.project(observerAt(0.5), 2, Visibility.NONE)
                    .entries()));
        }

        @Test
        @DisplayName("the coalescing revision moves exactly when the set of tracked vessels does")
        void coalescing() {
            ContentInterest interest = tracking(20_000);
            long before = interest.coalescingRevision();
            place(HARNESS, SHIP_ONE, 5_000.5);
            long tracked = interest.coalescingRevision();
            assertNotEquals(before, tracked);
            registry.update(Map.of(SHIP_ONE, new VesselPose(new WorldPoint(6_000.5, 128.5, 0.5), 6.0)));
            assertEquals(tracked, interest.coalescingRevision(), "a vessel moving is not a change of the set");
            registry.update(Map.of());
            assertNotEquals(tracked, interest.coalescingRevision());
        }

        @Test
        @DisplayName("a ship outside the lattice cannot be an observer's neighbour: an observer outside it is told "
                + "nothing")
        void observerOutsideTheEnvelope() {
            ContentInterest interest = tracking(20_000);
            place(HARNESS, SHIP_ONE, 5_000.5);
            assertEquals(List.of(), interest.project(new WorldPoint(7_000_000, 128.5, 0.5), 2, Visibility.NONE)
                    .entries());
        }

        private Set<CelestialKey> keysOf(List<CelestialProjection> entries) {
            Set<CelestialKey> keys = new HashSet<>();
            entries.forEach(entry -> keys.add(entry.key()));
            return keys;
        }
    }

    @Nested
    @DisplayName("one key, one entry, from afar to realized and back, for every class")
    class Transitions {

        private static final long RANGE = 20_000;
        private final Set<CelestialKey> standing = new HashSet<>();
        private final RealizationView view = new RealizationView() {
            @Override
            public SpaceObject effective(SpaceObject planned) {
                return planned;
            }

            @Override
            public boolean simulated(CelestialKey key) {
                return standing.contains(key);
            }

            @Override
            public long version() {
                return 0L;
            }
        };

        private static ContentType type(String path, ContentClass contentClass, long min, long max,
                SkyAppearance look) {
            return new ContentType(new CelestialKey("voidcraft", path), contentClass, min, max, look, RANGE,
                    OptionalLong.empty());
        }

        @Test
        @DisplayName("an asteroid, a station, a wreck, a vessel and a discovered anomaly each give exactly one entry "
                + "under one key at every step in and out, simulated only within range, the same level at equal "
                + "distances both ways, and never a glyph while simulated")
        void walkInAndOut() {
            CelestialKey rock = new CelestialKey("voidcraft", "walk_rock");
            CelestialKey station = new CelestialKey("voidcraft", "walk_station");
            CelestialKey wreck = new CelestialKey("voidcraft", "walk_wreck");
            ContentCatalog catalog = catalog(pack(ContentTuning.none(), ContentLimits.standard(), List.of(
                    type("rock", ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK),
                    type("yard", ContentClass.STATION, 28, 44, SkyAppearance.STATION_STEEL),
                    type("hulk", ContentClass.DERELICT, 16, 26, SkyAppearance.DERELICT_RUST),
                    new ContentType(ION_TYPE, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, RANGE,
                            OptionalLong.empty())),
                    List.of(new CuratedObject(rock, new CelestialKey("voidcraft", "rock"), 0, 128, 100_000, 24),
                            new CuratedObject(station, new CelestialKey("voidcraft", "yard"), 0, 128, 200_000, 40),
                            new CuratedObject(wreck, new CelestialKey("voidcraft", "hulk"), 0, 128, 300_000, 22),
                            new CuratedObject(CURRENT, ION_TYPE, 0, 128, 400_000, 96)),
                    List.of(new VesselDeclaration(HARNESS, SkyAppearance.VESSEL_HULL))));
            ContentInterest interest = interest(catalog);
            interest.attach(view);
            standing.addAll(Set.of(rock, station, wreck));
            DiscoveryLedger ledger = new DiscoveryLedger(new RecordCap(100));
            ledger.record(ALICE, CURRENT);
            VesselRegistry vessels = new VesselRegistry(new RecordCap(100));
            vessels.install(catalog.vessels());
            vessels.bind(HARNESS, SHIP_ONE);
            vessels.update(Map.of(SHIP_ONE, new VesselPose(new WorldPoint(0.5, 128.5, 500_000.5), 6.0)));
            interest.attachVessels(vessels);
            Visibility alice = Visibility.of(ledger, ALICE, Optional.empty());

            Map<CelestialKey, double[]> objects = Map.of(
                    rock, new double[] {0.5, 128.5, 100_000.5, 24},
                    station, new double[] {0.5, 128.5, 200_000.5, 40},
                    wreck, new double[] {0.5, 128.5, 300_000.5, 22},
                    CURRENT, new double[] {0.5, 128.5, 400_000.5, 96},
                    HARNESS, new double[] {0.5, 128.5, 500_000.5, 6});
            for (Map.Entry<CelestialKey, double[]> object : objects.entrySet()) {
                CelestialKey key = object.getKey();
                double[] at = object.getValue();
                double radius = at[3];
                List<Integer> inwards = new ArrayList<>();
                List<Integer> outwards = new ArrayList<>();
                java.util.TreeMap<Integer, SpaceLod> byDistance = new java.util.TreeMap<>();
                for (int pass = 0; pass < 2; pass++) {
                    for (int step = 0; step <= 899; step++) {
                        int distance = pass == 0 ? 9_000 - step * 10 : 10 + step * 10;
                        WorldPoint observer = new WorldPoint(at[0], at[1], at[2] - distance);
                        List<CelestialProjection> entries = interest.project(observer, 2, alice).entries().stream()
                                .filter(entry -> entry.key().equals(key)).toList();
                        assertEquals(1, entries.size(), key + " at " + distance + " m, pass " + pass
                                + ": exactly one entry, no duplicate and no gap");
                        SpaceLod level = entries.get(0).lod();
                        boolean inside = key.equals(CURRENT) ? distance <= radius : distance - radius <= 192;
                        assertEquals(inside, level == SpaceLod.SIMULATED, key + " at " + distance + " m is " + level);
                        if (pass == 0) {
                            inwards.add(level.ordinal());
                            byDistance.put(distance, level);
                        } else {
                            outwards.add(level.ordinal());
                            assertEquals(byDistance.get(distance), level, key + " at " + distance
                                    + " m differs going out from coming in");
                        }
                    }
                }
                for (int i = 1; i < inwards.size(); i++) {
                    assertTrue(inwards.get(i) >= inwards.get(i - 1),
                            key + " came in to a coarser level at step " + i + ": " + inwards);
                }
                for (int i = 1; i < outwards.size(); i++) {
                    assertTrue(outwards.get(i) <= outwards.get(i - 1), key + " went out to a finer level: " + outwards);
                }
                assertEquals(SpaceLod.SIMULATED.ordinal(), inwards.get(inwards.size() - 1).intValue(), key.toString());
                // The very heart of it, where a direction has no meaning: still one entry, still the same key, and
                // still SIMULATED (a hollow station's centre is somewhere a player can stand).
                List<CelestialProjection> atHeart = interest.project(new WorldPoint(at[0], at[1], at[2]), 2, alice)
                        .entries().stream().filter(entry -> entry.key().equals(key)).toList();
                assertEquals(1, atHeart.size(), key + " at its exact centre: one entry, not a gap");
                assertEquals(SpaceLod.SIMULATED, atHeart.get(0).lod(), key.toString());
                assertEquals(1.0, atHeart.get(0).direction().length(), CelestialProjection.UNIT_TOLERANCE);
            }
        }
    }
}
