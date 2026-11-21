package dev.voidcraft.persistence.collision;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.model.collision.ContactEpisodeCodec;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeReason;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #647, A4: {@code <world>/voidcraft/collision/} fails safe one shard at a time. */
class FileContactEpisodeStoreTest {

    @TempDir
    Path world;

    private static EpisodeRecord episode(long ship, long generation, long pending) {
        ShipKey key = new ShipKey(ship);
        EpisodeId id = new EpisodeId(new DimensionKey("voidcraft", "space"), key, Optional.empty(), generation, 1, 5,
                new BlockCell(0, 0, 0));
        EpisodeRecord.Mark mark = new EpisodeRecord.Mark(generation, 5);
        return new EpisodeRecord(id, new ShipHandle(key, ShipEpoch.INITIAL), Optional.empty(),
                EpisodeState.VALIDATED, EpisodeState.VALIDATED,
                List.of(new EpisodeRecord.Patch(new BlockCell(0, 0, 0), new ModelPoint(0.5, 0, 0.5),
                        new BlockCell(0, 63, 0), Optional.empty(), new WorldPoint(0.5, 64, 0.5),
                        new WorldVector(0, 1, 0))),
                mark, mark, mark, 0, false, false, 1, 0,
                List.of(new EpisodeRecord.Entry(EpisodeRecord.EntryType.IMPACT, 1, mark, pending, 0,
                        dev.voidcraft.model.collision.ContactTrace.Basis.IDEAL_ONLY, 1)),
                List.of(), 1, new WorkLedger(pending, pending, 0, 0, Map.of()), 2,
                List.of(new EpisodeRecord.Transition(2, EpisodeState.OBSERVED, EpisodeState.VALIDATED,
                        EpisodeReason.WITNESS_VALIDATED, 10, mark)), 10, 10, -1);
    }

    private static ContactEpisodeBook.ShardWrite write(long ship, EpisodeRecord... records) {
        return new ContactEpisodeBook.ShardWrite(new ShipKey(ship), List.of(records), Map.of());
    }

    @Test
    void eachBootTakesTheNextGenerationAndAnEmptyShardIsDeleted() throws IOException {
        Path dir = world.resolve("voidcraft").resolve("collision");
        FileContactEpisodeStore first = FileContactEpisodeStore.open(dir);
        assertEquals(1, first.generation());
        first.write(write(7, episode(7, 1, 2_000)));
        assertTrue(Files.exists(dir.resolve("ship-7.episodes")));
        FileContactEpisodeStore second = FileContactEpisodeStore.open(dir);
        assertEquals(2, second.generation());
        assertEquals(List.of(episode(7, 1, 2_000)), second.load().episodes());
        assertEquals(0, second.write(write(7)));
        assertFalse(Files.exists(dir.resolve("ship-7.episodes")));
        try (var listing = Files.list(dir)) {
            assertEquals(List.of(dir.resolve("generation")), listing.toList());
        }
    }

    @Test
    void aCorruptShardIsSetAsideAndANewerOneLeftAloneWithoutBlockingOtherShips() throws IOException {
        Path dir = world.resolve("collision");
        FileContactEpisodeStore store = FileContactEpisodeStore.open(dir);
        store.write(write(7, episode(7, 1, 100)));
        store.write(write(9, episode(9, 1, 200)));
        store.write(write(11, episode(11, 1, 300)));
        store.write(write(13, episode(13, 1, 400)));
        byte[] corrupt = Files.readAllBytes(dir.resolve("ship-7.episodes"));
        corrupt[40] ^= 0x10;
        Files.write(dir.resolve("ship-7.episodes"), corrupt);
        byte[] newer = Files.readAllBytes(dir.resolve("ship-9.episodes"));
        newer[5] = 9;
        Files.write(dir.resolve("ship-9.episodes"), newer);
        Files.write(dir.resolve("ship-11.episodes"), new byte[ContactEpisodeCodec.MAX_BYTES + 1]);
        FileContactEpisodeStore.Loaded loaded = FileContactEpisodeStore.open(dir).load();
        assertEquals(List.of(episode(13, 1, 400)), loaded.episodes(), "the unrelated ship still loads");
        assertEquals(java.util.Set.of(new ShipKey(9)), loaded.fenced());
        assertTrue(Files.exists(dir.resolve("ship-7.episodes.unreadable")));
        assertTrue(Files.exists(dir.resolve("ship-11.episodes.unreadable")));
        assertArrayEquals(newer, Files.readAllBytes(dir.resolve("ship-9.episodes")), "left byte for byte");
        assertEquals(4, loaded.lines().size());
        // The book never writes a fenced shard.
        ContactEpisodeBook book = new ContactEpisodeBook(3, loaded.fenced());
        book.forget(new ShipKey(9), 1);
        assertTrue(book.drainDirty().isEmpty());
    }

    @Test
    void anUnreadableGenerationRefusesTheStore() throws IOException {
        Path dir = world.resolve("broken");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("generation"), "seven");
        assertThrows(IOException.class, () -> FileContactEpisodeStore.open(dir));
        assertEquals("seven", Files.readString(dir.resolve("generation")));
    }
}
