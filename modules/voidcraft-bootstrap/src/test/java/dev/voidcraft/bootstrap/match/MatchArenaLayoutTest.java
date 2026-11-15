package dev.voidcraft.bootstrap.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.SpawnOrientation;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #315's pure pieces: the named ship-local to world conversion a spawn is turned by, the bow-to-bow layout,
 * the bounds' zones and out-of-bounds count, and the ledger's durable round trip.
 */
class MatchArenaLayoutTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @Test
    void theShipLocalToWorldTurnPointsTheBowWhereItIsTold() {
        for (BlockFacing bow : List.of(BlockFacing.SOUTH, BlockFacing.EAST, BlockFacing.NORTH, BlockFacing.WEST)) {
            WorldVector forward = SpawnOrientation.forwardInWorld(bow);
            assertEquals(bow.stepX(), forward.x(), 1e-12, bow + " x");
            assertEquals(0.0, forward.y(), 1e-12, bow + " y");
            assertEquals(bow.stepZ(), forward.z(), 1e-12, bow + " z");
            assertEquals(0.0, SpawnOrientation.errorDegrees(forward, bow), 1e-6);
            // The integer offset map and the rotation agree on every cell they turn.
            for (BlockCell local : List.of(new BlockCell(3, 1, 7), new BlockCell(-5, 0, 2), new BlockCell(0, 2, -9))) {
                BlockCell turned = SpawnOrientation.toWorldOffset(local, bow);
                WorldVector rotated = SpawnOrientation.shipLocalToWorld(bow).rotate(
                        new ModelVector(local.x(), local.y(), local.z()));
                assertEquals(rotated.x(), turned.x(), 1e-9, bow + " " + local);
                assertEquals(rotated.y(), turned.y(), 1e-9, bow + " " + local);
                assertEquals(rotated.z(), turned.z(), 1e-9, bow + " " + local);
            }
        }
        assertEquals(180.0, SpawnOrientation.errorDegrees(
                SpawnOrientation.shipLocalToWorld(BlockFacing.NORTH).rotate(FlightController.FORWARD),
                BlockFacing.SOUTH), 1e-6, "a half turn is 180 degrees off south");
        assertEquals(180.0, SpawnOrientation.yawDegrees(BlockFacing.NORTH));
    }

    @Test
    void opposingBowsAreTheGapApartAndFaceEachOther() {
        MatchArena arena = MatchArena.at(SPACE, new WorldPoint(40_000.5, 128, 40_000.5));
        for (int perSide = 1; perSide <= 2; perSide++) {
            List<MatchSpawnLayout.Spawn> spawns = MatchSpawnLayout.of(arena, MatchDefinition.alphaFleetBattle(perSide));
            assertEquals(2 * perSide, spawns.size());
            for (int i = 0; i < perSide; i++) {
                MatchSpawnLayout.Spawn a = spawns.get(i);
                MatchSpawnLayout.Spawn b = spawns.get(perSide + i);
                assertEquals(MatchSide.A, a.side());
                assertEquals(MatchSide.B, b.side());
                assertEquals(a.plate().x(), b.plate().x(), "a pair stands on one line");
                assertEquals(arena.spawnGap(), b.bowFace() - a.bowFace(), 1e-9, "the gap between the bows");
                double cos = dot(SpawnOrientation.forwardInWorld(a.bow()), SpawnOrientation.forwardInWorld(b.bow()));
                assertTrue(Math.toDegrees(Math.acos(cos)) >= 175.0, "forwards oppose within 5 degrees");
                assertTrue(a.footprint().max().z() < b.footprint().min().z(), "the hulls do not overlap");
            }
            assertTrue(MatchSpawnLayout.misfit(arena, spawns).isEmpty(), MatchSpawnLayout.misfit(arena, spawns)
                    .orElse(""));
        }
        MatchArena cramped = new MatchArena(SPACE, arena.centre(), 64, 64, 64, 160, 8, 200);
        assertTrue(MatchSpawnLayout.misfit(cramped, MatchSpawnLayout.of(cramped, MatchDefinition.alphaFleetBattle(1)))
                .orElseThrow().contains("inside the play volume"));
    }

    private static double dot(WorldVector a, WorldVector b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    @Test
    void boundsWarnNearTheEdgeAndCountAShipOutAfterTheGrace() {
        MatchArena arena = MatchArena.at(SPACE, new WorldPoint(0.5, 128.5, 0.5));
        MatchBounds bounds = new MatchBounds(arena);
        assertEquals(MatchBounds.Change.NONE, bounds.read("A1", new WorldPoint(0.5, 128.5, 0.5), 0));
        assertEquals(MatchBounds.Change.NEARING_EDGE, bounds.read("A1", new WorldPoint(0.5, 128.5, 240), 1));
        assertEquals(MatchBounds.Change.NONE, bounds.read("A1", new WorldPoint(0.5, 128.5, 241), 2));
        assertEquals(MatchBounds.Change.LEFT, bounds.read("A1", new WorldPoint(0.5, 128.5, 260), 10));
        assertEquals(MatchBounds.Change.NONE, bounds.read("A1", new WorldPoint(0.5, 128.5, 270), 10 + 199));
        assertTrue(!bounds.countedOut("A1"));
        assertEquals(MatchBounds.Change.COUNTED_OUT, bounds.read("A1", new WorldPoint(0.5, 128.5, 270), 10 + 200));
        assertTrue(bounds.countedOut("A1"));
        assertEquals(MatchBounds.Change.RETURNED, bounds.read("A1", new WorldPoint(0.5, 128.5, 0.5), 300));
        assertTrue(!bounds.countedOut("A1"));
        // Leaving again starts the grace over.
        assertEquals(MatchBounds.Change.LEFT, bounds.read("A1", new WorldPoint(0.5, -10, 0.5), 400));
        assertEquals(MatchBounds.Change.NONE, bounds.read("A1", new WorldPoint(0.5, -10, 0.5), 599));
        assertEquals(MatchBounds.Change.COUNTED_OUT, bounds.read("A1", new WorldPoint(0.5, -10, 0.5), 600));
    }

    @Test
    void theLedgerSurvivesAWriteAndAnUnreadableFileIsSetAside(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("match").resolve("arena-ledger.properties");
        MatchArenaLedger ledger = new MatchArenaLedger(new MatchArenaLedger.FileStore(file));
        assertTrue(ledger.left().isEmpty());
        ledger.begin(7);
        ledger.ship(42L, "plate at 1 2 3");
        ledger.key(new ShipKey(9));
        ledger.forced(SPACE, List.of(1L, 2L, 3L));
        ledger.released(SPACE, List.of(2L));
        MatchArenaLedger.Snapshot read = new MatchArenaLedger(new MatchArenaLedger.FileStore(file)).left()
                .orElseThrow();
        assertEquals(7, read.match());
        assertEquals(Map.of(42L, "plate at 1 2 3"), read.ships());
        assertEquals(Set.of(new ShipKey(9)), read.keys());
        assertEquals(Map.of(SPACE, Set.of(1L, 3L)), read.chunks());
        ledger.shipGone(42L);
        ledger.released(SPACE, List.of(1L, 3L));
        ledger.clear();
        assertTrue(!Files.exists(file), "a clean reset leaves no ledger");

        Files.writeString(file, "schema=99\n");
        assertTrue(new MatchArenaLedger(new MatchArenaLedger.FileStore(file)).left().isEmpty(),
                "an unreadable ledger reads as empty");
        assertTrue(Files.exists(file.resolveSibling("arena-ledger.properties.unreadable")), "and is set aside");
    }
}
