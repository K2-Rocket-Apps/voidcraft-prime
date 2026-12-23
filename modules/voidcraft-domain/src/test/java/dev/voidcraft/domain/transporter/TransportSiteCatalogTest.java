package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Plan section 7.3's candidate rules, caps, labels, determinism and budget. */
class TransportSiteCatalogTest {

    private static final ShipKey SHIP = new ShipKey(5);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId CONSOLE = new BlockTypeId("voidcraft", "helm_console");
    private static final BlockTypeId PAD = new BlockTypeId("voidcraft", "transporter_pad");
    private static final CompartmentId HALL = new CompartmentId(1);
    private static final CompartmentId CABIN = new CompartmentId(2);
    private static final BlockCell PAD_CELL = new BlockCell(2, 0, 2);
    private static final BlockCell CONSOLE_CELL = new BlockCell(6, 1, 6);

    private final Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
    private long version = 3;
    private int samples;
    /** What the published view answers with: one instance for as long as the topology is not published again. */
    private CompartmentLookup lookup = this::roomAt;
    private CompartmentId hallNumber = HALL;
    private CompartmentId cabinNumber = CABIN;
    /** Run once, at the next block the catalog reads: something that happens while it builds. */
    private Runnable whileBuilding = () -> { };

    /** Publishes the same rooms at the same version again, with their numbers changed over (Issue #473). */
    private void publishAgainNumberedAfresh() {
        hallNumber = CABIN;
        cabinNumber = HALL;
        lookup = cell -> roomAt(cell).map(room -> room.equals(HALL) ? CABIN : HALL);
    }

    private void build() {
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                blocks.put(new BlockCell(x, 0, z), PLATE);
                blocks.put(new BlockCell(x, 4, z), PLATE);
                for (int y = 1; y <= 3; y++) {
                    if (x == 0 || x == 8 || z == 0 || z == 8) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
        blocks.put(PAD_CELL, PAD);
        blocks.put(CONSOLE_CELL, CONSOLE);
        // The cabin: a 3 x 2 x 3 room on the deck above, floor at y 4.
        for (int x = 10; x <= 14; x++) {
            for (int z = 0; z <= 4; z++) {
                blocks.put(new BlockCell(x, 4, z), PLATE);
                blocks.put(new BlockCell(x, 7, z), PLATE);
                for (int y = 5; y <= 6; y++) {
                    if (x == 10 || x == 14 || z == 0 || z == 4) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
    }

    private Optional<CompartmentId> roomAt(BlockCell cell) {
        if (blocks.containsKey(cell)) {
            return Optional.empty();
        }
        if (cell.x() >= 1 && cell.x() <= 7 && cell.z() >= 1 && cell.z() <= 7 && cell.y() >= 1 && cell.y() <= 3) {
            return Optional.of(HALL);
        }
        if (cell.x() >= 11 && cell.x() <= 13 && cell.z() >= 1 && cell.z() <= 3 && cell.y() >= 5 && cell.y() <= 6) {
            return Optional.of(CABIN);
        }
        return Optional.empty();
    }

    private TransportSiteCatalog catalog() {
        build();
        return new TransportSiteCatalog(ship -> Optional.of(new CompartmentPublishedView(SHIP, version, true, false,
                Map.of(hallNumber, new CompartmentAggregates(140, 200, false, new BlockCell(4, 1, 4)),
                        cabinNumber, new CompartmentAggregates(18, 40, true, new BlockCell(12, 5, 2))),
                Map.of(), lookup)), new Blocks(), new Directory(), ship -> List.of(PAD_CELL));
    }

    private static void run(TransportSiteCatalog catalog) {
        catalog.request(SHIP);
        for (int tick = 0; tick < 20; tick++) {
            catalog.tick(tick);
            catalog.request(SHIP);
        }
    }

    @Test
    void padsComeFirstThenSpacedSlotsWithFloorBodyRoomAndNothingBesideThem() {
        TransportSiteCatalog catalog = catalog();
        run(catalog);
        TransportSiteCatalog.Catalog built = catalog.catalogOf(SHIP).orElseThrow();
        TransportSiteCatalog.Site first = built.sites().get(0);
        assertTrue(first.pad());
        assertEquals(PAD_CELL, first.floor());
        assertEquals(TransportSiteCatalog.TRANSPORTER_ROOM, built.rooms().get(first.room()));
        List<TransportSiteCatalog.Site> slots = built.sites().stream().filter(s -> !s.pad()).toList();
        long hall = slots.stream().filter(s -> s.floor().y() == 0).count();
        assertTrue(hall >= 1 && hall <= TransportSiteCatalog.PER_COMPARTMENT, "hall slots " + hall);
        for (TransportSiteCatalog.Site slot : slots) {
            BlockCell floor = slot.floor();
            assertTrue(blocks.containsKey(floor), "solid floor under " + floor);
            assertFalse(blocks.containsKey(new BlockCell(floor.x(), floor.y() + 1, floor.z())), "body room");
            assertFalse(blocks.containsKey(new BlockCell(floor.x(), floor.y() + 2, floor.z())), "head room");
            assertFalse(floor.equals(PAD_CELL), "a pad is a site of its own, not a slot");
            assertTrue(Math.abs(floor.x() - CONSOLE_CELL.x()) + Math.abs(floor.z() - CONSOLE_CELL.z()) > 1
                    || floor.y() + 1 != CONSOLE_CELL.y(), "no slot beside the console: " + floor);
            for (TransportSiteCatalog.Site other : slots) {
                if (other != slot && other.floor().y() == floor.y()) {
                    assertTrue(Math.abs(other.floor().x() - floor.x()) >= TransportSiteCatalog.SPACING
                            || Math.abs(other.floor().z() - floor.z()) >= TransportSiteCatalog.SPACING,
                            "spaced: " + floor + " and " + other.floor());
                }
            }
        }
        TransportSiteCatalog.Site cabin = slots.stream().filter(s -> s.floor().y() == 4).findFirst().orElseThrow();
        assertEquals("DECK 2 — COMPARTMENT 1", built.rooms().get(cabin.room()));
        assertTrue(cabin.vacuum(), "the cabin is breached");
        assertEquals(1, slots.stream().filter(s -> s.floor().y() == 4).count(),
                "the 3 x 3 cabin has one slot clear of its walls, and the rest are within spacing of it");
    }

    @Test
    void theSameTopologyGivesTheSameCatalogAndOnlyANewVersionRebuildsIt() {
        TransportSiteCatalog one = catalog();
        run(one);
        TransportSiteCatalog two = catalog();
        run(two);
        TransportSiteCatalog.Catalog a = one.catalogOf(SHIP).orElseThrow();
        assertEquals(a, two.catalogOf(SHIP).orElseThrow(), "deterministic");
        int sampled = samples;
        run(one);
        assertEquals(sampled, samples, "an unchanged topology is not walked again");
        assertEquals(a.revision(), one.catalogOf(SHIP).orElseThrow().revision());
        version++;
        run(one);
        TransportSiteCatalog.Catalog b = one.catalogOf(SHIP).orElseThrow();
        assertEquals(a.revision() + 1, b.revision());
        assertTrue(b.site(b.sites().get(1).id()).isPresent());
        assertTrue(b.site(a.sites().get(1).id()).isEmpty(), "an id from the old build names nothing");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Issue #473: a topology published again at its version, its rooms numbered "
            + "afresh, rebuilds the catalog once")
    void aRepublishedTopologyRebuildsTheCatalog() {
        TransportSiteCatalog catalog = catalog();
        run(catalog);
        TransportSiteCatalog.Catalog first = catalog.catalogOf(SHIP).orElseThrow();
        publishAgainNumberedAfresh();
        run(catalog);
        assertNumberedAfresh(first, catalog.catalogOf(SHIP).orElseThrow());
        int sampled = samples;
        run(catalog);
        assertEquals(sampled, samples, "and is then not walked again");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Issue #473: a topology published again while the catalog is being built from "
            + "the old one is built from too")
    void aTopologyRepublishedDuringTheBuildIsNotMissed() {
        TransportSiteCatalog other = catalog();
        run(other);
        TransportSiteCatalog.Catalog first = other.catalogOf(SHIP).orElseThrow();
        TransportSiteCatalog catalog = catalog();
        whileBuilding = this::publishAgainNumberedAfresh;
        run(catalog);
        assertNumberedAfresh(first, catalog.catalogOf(SHIP).orElseThrow());
    }

    private static void assertNumberedAfresh(TransportSiteCatalog.Catalog first, TransportSiteCatalog.Catalog again) {
        assertEquals(first.boxes().get(HALL), again.boxes().get(CABIN), "the hall is number 2 now");
        assertEquals(first.boxes().get(CABIN), again.boxes().get(HALL), "the cabin is number 1 now");
        assertEquals(first.revision() + 1, again.revision(), "one build for it");
        assertEquals(first.sites().stream().map(TransportSiteCatalog.Site::floor).toList(),
                again.sites().stream().map(TransportSiteCatalog.Site::floor).toList(), "the same places to land");
    }

    @Test
    void oneTickSpendsNoMoreThanItsBudget() {
        TransportSiteCatalog catalog = catalog();
        catalog.request(SHIP);
        catalog.tick(0);
        assertTrue(catalog.probes() <= TransportSiteCatalog.PROBES_PER_TICK);
    }

    private final class Blocks implements ShipBlockPort {
        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            return ShipResult.of(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(14, 7, 8)));
        }

        @Override
        public long maxSampleRegionCells() {
            return 4096L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            samples++;
            Runnable now = whileBuilding;
            whileBuilding = () -> { };
            now.run();
            BlockTypeId type = blocks.get(cell);
            return ShipResult.of(type == null ? BlockSample.empty(cell)
                    : new BlockSample(cell, type, !type.equals(CONSOLE)));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not needed by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by this test");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    }

    private static final class Directory implements ShipDirectory {
        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            return ship.equals(SHIP) ? ShipResult.of(HANDLE) : ShipResult.unavailable(FaultCode.SHIP_UNKNOWN);
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(HANDLE);
        }
    }

    @Test
    @org.junit.jupiter.api.DisplayName("a room its generator named takes the name; a later name rebuilds the catalog")
    void namedRoomsTakeTheirNames() {
        TransportSiteCatalog catalog = catalog();
        ShipRoomNames names = new ShipRoomNames();
        names.name(SHIP, new BlockCell(12, 5, 2), "CABIN");
        catalog.useNames(names);
        run(catalog);
        TransportSiteCatalog.Catalog built = catalog.catalogOf(SHIP).orElseThrow();
        TransportSiteCatalog.Site cabin = built.sites().stream().filter(s -> s.floor().y() == 4).findFirst()
                .orElseThrow();
        assertEquals("CABIN", built.rooms().get(cabin.room()));
        assertEquals(TransportSiteCatalog.TRANSPORTER_ROOM, built.rooms().get(built.sites().get(0).room()),
                "the pad's room is unnamed, so it is still the TRANSPORTER ROOM");
        int revision = built.revision();
        names.name(SHIP, new BlockCell(4, 1, 4), "MAIN HALL");
        names.name(SHIP, new BlockCell(9, 9, 9), "NOWHERE");
        run(catalog);
        TransportSiteCatalog.Catalog renamed = catalog.catalogOf(SHIP).orElseThrow();
        assertTrue(renamed.revision() > revision, "a new name rebuilds the catalog");
        assertEquals("MAIN HALL", renamed.rooms().get(renamed.sites().get(0).room()), "the generator's name wins");
        assertFalse(renamed.rooms().contains("NOWHERE"), "a name in no room names nothing");
    }
}
