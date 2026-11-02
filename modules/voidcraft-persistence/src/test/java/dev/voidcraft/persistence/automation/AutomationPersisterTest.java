package dev.voidcraft.persistence.automation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.automation.ShipAutomationBook;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.AutomationAction;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.AutomationTrigger;
import dev.voidcraft.model.automation.AutomationTriggerKind;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0146 D6: a ship's rules and switches survive a restart, and an unreadable file is set aside untouched. */
class AutomationPersisterTest {

    private static final ShipKey SHIP = new ShipKey(41L);
    private static final ActorKey CREW = new ActorKey(7L);

    @TempDir
    Path directory;

    private static AutomationRule rule() {
        return new AutomationRule(0, "Shields", "Defence", true,
                new AutomationTrigger(AutomationTriggerKind.SHIELD_FACE_COLLAPSED, 0), true, List.of(),
                List.of(AutomationAction.of(AutomationActionKind.POWER_PIPS, 1, 8)), 10);
    }

    @Test
    @DisplayName("a saved ship comes back byte for byte, and a ship with nothing set has no file")
    void roundTrip() throws Exception {
        ShipAutomationBook book = new ShipAutomationBook();
        book.apply(SHIP, new AutomationEdit.SaveRule(0L, rule()), CREW, 1L);
        book.apply(SHIP, new AutomationEdit.SetSwitch(AutomationSwitch.RETURN_FIRE, false), CREW, 2L);
        AutomationPersister persister = new AutomationPersister(directory, new AutomationFileCodec());
        assertEquals(1, persister.saveDirty(book));
        assertTrue(book.dirtyShips().isEmpty());
        Path file = directory.resolve("ship-41.dat");
        byte[] saved = Files.readAllBytes(file);

        ShipAutomationBook restarted = new ShipAutomationBook();
        assertEquals(1, persister.loadAll(restarted, (name, failure) -> { }));
        assertEquals(book.of(SHIP), restarted.of(SHIP));
        assertFalse(restarted.on(SHIP, AutomationSwitch.RETURN_FIRE));
        persister.saveAll(restarted);
        assertArrayEquals(saved, Files.readAllBytes(file));

        restarted.apply(SHIP, new AutomationEdit.DeleteRule(restarted.of(SHIP).revision(), 1), CREW, 3L);
        restarted.apply(SHIP, new AutomationEdit.SetSwitch(AutomationSwitch.RETURN_FIRE, true), CREW, 4L);
        assertEquals(4L, restarted.of(SHIP).revision(), "back to nothing set, the revision still only rises");
        persister.saveDirty(restarted);
        assertFalse(Files.exists(file));
    }

    @Test
    @DisplayName("a corrupt file and a newer schema are set aside, left byte for byte, and the ship starts clean")
    void unreadableSetAside() throws Exception {
        Files.createDirectories(directory);
        Path corrupt = directory.resolve("ship-41.dat");
        byte[] garbage = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};
        Files.write(corrupt, garbage);
        AutomationFileCodec codec = new AutomationFileCodec();
        ShipAutomationBook source = new ShipAutomationBook();
        source.apply(new ShipKey(42L), new AutomationEdit.SaveRule(0L, rule()), CREW, 1L);
        byte[] newer = codec.encode(new AutomationFileCodec.Stored(new ShipKey(42L), source.of(new ShipKey(42L))));
        newer[11] = 2;
        java.util.zip.CRC32 checksum = new java.util.zip.CRC32();
        checksum.update(newer, 8, newer.length - 8);
        java.nio.ByteBuffer.wrap(newer).putLong(0, checksum.getValue());
        Files.write(directory.resolve("ship-42.dat"), newer);

        List<String> setAside = new ArrayList<>();
        ShipAutomationBook book = new ShipAutomationBook();
        int loaded = new AutomationPersister(directory, codec).loadAll(book, (name, failure) -> setAside.add(name));
        assertEquals(0, loaded);
        assertEquals(List.of("ship-41.dat.unreadable", "ship-42.dat.unreadable"), setAside);
        assertArrayEquals(garbage, Files.readAllBytes(directory.resolve("ship-41.dat.unreadable")));
        assertArrayEquals(newer, Files.readAllBytes(directory.resolve("ship-42.dat.unreadable")));
        assertTrue(book.on(SHIP, AutomationSwitch.RETURN_FIRE));
    }
}
