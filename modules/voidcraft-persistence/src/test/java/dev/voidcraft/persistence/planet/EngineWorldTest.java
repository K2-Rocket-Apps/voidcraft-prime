package dev.voidcraft.persistence.planet;

import static dev.voidcraft.persistence.planet.EngineWorld.Engine.OLD;
import static dev.voidcraft.persistence.planet.EngineWorld.Engine.OWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EngineWorldTest {

    @TempDir
    Path root;

    private Path marker() {
        return root.resolve("voidcraft/engine.properties");
    }

    @Test
    void inspectingANewSaveNeverCreatesItsFolder() {
        var selected = root.resolve("new");
        assertTrue(EngineWorld.inspect(selected, OWN).allowed());
        assertTrue(EngineWorld.inspect(selected, OLD).allowed());
        assertFalse(Files.exists(selected));
    }

    @Test
    void freshIdentityAndBlockSurviveReopeningAndEarlierReadersRefuseTheJournal() throws IOException {
        var first = EngineWorld.openOwn(root);
        assertTrue(first.block() >= 1 && first.block() <= 16383);
        assertEquals(32, first.world().length());
        assertEquals(0L, first.time());
        assertEquals(first, EngineWorld.openOwn(root));
        assertNotEquals(first.world(), EngineWorld.openOwn(root.resolve("separate")).world());
        var journal = new FilePlanetJournal(root.resolve("voidcraft/planets/journal.dat")).read().orElseThrow();
        assertThrows(PlanetJournalCodec.UnsupportedSchema.class, () -> new PlanetJournalCodec().decode(journal));
        assertFalse(EngineWorld.inspect(root, OLD).allowed());
        assertTrue(EngineWorld.inspect(root, OWN).allowed());
    }

    @Test
    void eitherLegacyFileByItselfIsEnoughToKeepTheSaveClosed() throws IOException {
        for (String name : new String[] {"voidcraft/ship-identity.bin", "data/vs_ship_data.dat"}) {
            var selected = root.resolve(name.substring(0, name.indexOf('/')));
            Path file = selected.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "old bytes");
            assertFalse(EngineWorld.inspect(selected, OWN).allowed());
            assertTrue(EngineWorld.inspect(selected, OLD).allowed());
            assertThrows(IOException.class, () -> EngineWorld.openOwn(selected));
            assertFalse(Files.exists(selected.resolve("voidcraft/engine.properties")));
            assertEquals("old bytes", Files.readString(file));
        }
    }

    @Test
    void oldIsAnExplicitChoiceAndConversionIsNeverAnOpenWorld() throws IOException {
        Files.createDirectories(marker().getParent());
        String fields = "version=1\nworld=" + "5".repeat(32) + "\nblock=3\ntime=0\n";
        Files.writeString(marker(), fields + "engine=old\n");
        assertTrue(EngineWorld.inspect(root, OLD).allowed());
        assertFalse(EngineWorld.inspect(root, OWN).allowed());
        for (var word : new String[] {"converting", "unknown", "old\nengine=own"}) {
            String text = fields + "engine=" + word + "\n";
            Files.writeString(marker(), text);
            assertFalse(EngineWorld.inspect(root, OLD).allowed());
            assertFalse(EngineWorld.inspect(root, OWN).allowed());
            assertThrows(IOException.class, () -> EngineWorld.openOwn(root));
            assertEquals(text, Files.readString(marker()));
        }
    }

    @Test
    void foreignOrCorruptMarkersNeverTriggerAnUpgrade() throws IOException {
        EngineWorld.openOwn(root);
        String text = Files.readString(marker());
        for (String invalid : new String[] {text.replace("version=1", "version=2"),
                text.replace("time=0", "time=-1"), text.replaceFirst("block=[0-9]+", "block=16384"),
                text.replaceFirst("block=[0-9]+", "block=0"), text.replace("world=", "world=x"),
                "", "x".repeat(8192)}) {
            Files.writeString(marker(), invalid);
            assertFalse(EngineWorld.inspect(root, OLD).allowed());
            assertFalse(EngineWorld.inspect(root, OWN).allowed());
            assertThrows(IOException.class, () -> EngineWorld.openOwn(root));
            assertEquals(invalid, Files.readString(marker()));
        }
    }

    @Test
    void doNotReplaceAnUnknownPlanetJournalEvenInAnUnmarkedSave() throws IOException {
        Path file = root.resolve("voidcraft/planets/journal.dat");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "unreadable");
        assertFalse(EngineWorld.inspect(root, OWN).allowed());
        assertThrows(IOException.class, () -> EngineWorld.openOwn(root));
        assertEquals("unreadable", Files.readString(file));
        assertFalse(Files.exists(marker()));
    }

    @Test
    void aMarkerWriteFailureCannotLeaveAnOrphanedJournal() throws IOException {
        Path failed = marker().resolveSibling("engine.properties.pending");
        Files.createDirectories(failed);
        assertThrows(IOException.class, () -> EngineWorld.openOwn(root));
        Files.delete(failed);
        assertFalse(Files.exists(root.resolve("voidcraft/planets/journal.dat")));
        assertEquals(EngineWorld.openOwn(root), EngineWorld.openOwn(root));
    }

    @Test
    void interruptedInitializationKeepsItsIdentityAndRefusesForeignJournals() throws IOException {
        Path file = root.resolve("voidcraft/planets/journal.dat");
        Path failed = file.resolveSibling("journal.dat.pending");
        Files.createDirectories(failed);
        assertThrows(IOException.class, () -> EngineWorld.openOwn(root));
        Files.delete(failed);
        String pending = Files.readString(marker());
        assertTrue(EngineWorld.inspect(root, OWN).allowed());
        assertFalse(EngineWorld.inspect(root, OLD).allowed());
        assertFalse(Files.exists(file));
        var identity = EngineWorld.openOwn(root);
        String finished = Files.readString(marker());
        assertNotEquals(pending, finished);
        assertTrue(pending.contains("world=" + identity.world()));
        Files.writeString(marker(), pending);
        assertEquals(identity, EngineWorld.openOwn(root));
        assertEquals(finished, Files.readString(marker()));
        Files.writeString(marker(), pending);
        var foreign = MoveJournal.empty(new EngineWorld.Identity("c".repeat(32), 19, 0));
        Files.write(file, foreign.copy());
        assertThrows(IOException.class, () -> EngineWorld.openOwn(root));
        assertEquals(pending, Files.readString(marker()));
        assertEquals(foreign, new FilePlanetJournal(file).read().orElseThrow());
        Files.delete(marker());
        assertThrows(IOException.class, () -> EngineWorld.openOwn(root));
    }
}
