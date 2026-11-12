package dev.voidcraft.persistence.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.transporter.ShipRoomNames;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The generators' room names on disk (plan section 7.3, step 4). */
class FileRoomNameStoreTest {

    @TempDir
    Path directory;

    @Test
    @DisplayName("names survive a save and a load, spaces and all; no file is no names")
    void roundTrip() throws Exception {
        FileRoomNameStore store = new FileRoomNameStore(directory);
        assertTrue(store.load().isEmpty());
        ShipRoomNames names = new ShipRoomNames();
        names.name(new ShipKey(7), new BlockCell(0, 2, -4), "MAIN HALL");
        names.name(new ShipKey(7), new BlockCell(-3, 15, 9), "D4");
        names.name(new ShipKey(9), new BlockCell(1, 1, 1), "BRIDGE");
        store.save(names.entries());
        ShipRoomNames restored = new ShipRoomNames();
        restored.restore(store.load());
        assertEquals(names.namesOf(new ShipKey(7)), restored.namesOf(new ShipKey(7)));
        assertEquals(names.namesOf(new ShipKey(9)), restored.namesOf(new ShipKey(9)));
    }

    @Test
    @DisplayName("a file this version cannot read is set aside and the rooms start unnamed")
    void unreadable() throws Exception {
        Files.writeString(directory.resolve("room-names.dat"), "voidcraft-room-names 1\n7 x 2 3 HALL\n",
                StandardCharsets.UTF_8);
        assertEquals(List.of(), new FileRoomNameStore(directory).load());
        assertTrue(Files.exists(directory.resolve("room-names.dat.unreadable")));
    }
}
