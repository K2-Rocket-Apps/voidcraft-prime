package dev.voidcraft.client.lumen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.agent.Conversation;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Forgetting a player's history: every file kept for them, in every shape it was ever kept in, and nothing else. */
class HistoryStoreTest {

    private static final UUID PLAYER = UUID.fromString("6c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f");
    private static final UUID SOMEONE_ELSE = UUID.fromString("0f1e2d3c-4b5a-4968-8776-655443322110");

    private static void said(Path file, String words) throws IOException {
        Conversation conversation = new Conversation();
        conversation.append(new ChatMessage.User(words));
        conversation.append(new ChatMessage.Assistant("Understood.", List.of()));
        new HistoryStore(file).save(conversation);
    }

    @Test
    @DisplayName("forgetting a player's history removes every ship's file, the old per-server files and the folders")
    void deleteAllForgetsEveryShapeOfHistory(@TempDir Path dir) throws IOException {
        Path shipOne = HistoryStore.fileFor(dir, PLAYER, "server:example.org", 11L);
        Path shipTwo = HistoryStore.fileFor(dir, PLAYER, "singleplayer:/saves/New World", 22L);
        Path perServer = HistoryStore.fileFor(dir, PLAYER, "server:old.example.org");
        said(shipOne, "set course for the Cradle");
        said(shipTwo, "raise shields");
        said(perServer, "what did I say on develop?");
        Path halfWritten = shipOne.resolveSibling(shipOne.getFileName() + ".tmp");
        Files.writeString(halfWritten, "[{\"role\":");
        Path theirs = HistoryStore.fileFor(dir, SOMEONE_ELSE, "server:example.org", 11L);
        said(theirs, "not yours to forget");

        assertEquals(4, HistoryStore.deleteAll(dir, PLAYER));

        assertFalse(Files.exists(shipOne));
        assertFalse(Files.exists(shipTwo));
        assertFalse(Files.exists(perServer), "a history kept per server before ships had their own goes too");
        assertFalse(Files.exists(halfWritten));
        assertFalse(Files.exists(dir.resolve(PLAYER.toString())), "the emptied folders go with them");
        assertTrue(Files.exists(theirs), "another player's history is left alone");
        Conversation loaded = new Conversation();
        new HistoryStore(shipOne).load(loaded);
        assertEquals(0, loaded.size(), "nothing comes back next session");
    }

    @Test
    @DisplayName("a file that is not a history, and the folder holding it, are left where they are")
    void deleteAllTouchesNothingElse(@TempDir Path dir) throws IOException {
        Path ship = HistoryStore.fileFor(dir, PLAYER, "server:example.org", 7L);
        said(ship, "status?");
        Path stranger = ship.resolveSibling("readme.txt");
        Files.writeString(stranger, "the player's own note");

        assertEquals(1, HistoryStore.deleteAll(dir, PLAYER));

        assertFalse(Files.exists(ship));
        assertTrue(Files.exists(stranger));
        assertTrue(Files.isDirectory(ship.getParent()), "a folder still holding something is not removed");
    }

    @Test
    @DisplayName("a player who never kept a history has nothing to delete, and nothing is created")
    void deleteAllWithNothingKept(@TempDir Path dir) throws IOException {
        Path missing = dir.resolve("history");
        assertEquals(0, HistoryStore.deleteAll(missing, PLAYER));
        assertFalse(Files.exists(missing));
    }
}
