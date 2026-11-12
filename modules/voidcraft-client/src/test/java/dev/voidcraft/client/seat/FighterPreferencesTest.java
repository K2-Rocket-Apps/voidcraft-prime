package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FighterPreferencesTest {
    @TempDir Path directory;

    @Test
    void preferencesRoundTripWithoutPersistingTransientInput() throws Exception {
        Path file = directory.resolve("flight.properties");
        FighterPreferences preferences = new FighterPreferences(1.7, false, true);
        preferences.save(file);
        assertEquals(preferences, FighterPreferences.load(file));
    }

    @Test
    void olderPreferencesRetainTheirFeelAndRequestTheOneTimeBindingMigration() throws Exception {
        Path file = directory.resolve("flight.properties");
        Files.writeString(file, "sensitivity=2.3\nstabilization=true\nvelocityDamping=false\n");
        assertEquals(new FighterPreferences(2.3, true, false, 1), FighterPreferences.load(file));
        FighterPreferences migrated = new FighterPreferences(2.3, true, false);
        migrated.save(file);
        assertEquals(FighterBindings.VERSION, FighterPreferences.load(file).bindingsVersion());
        assertEquals(migrated, FighterPreferences.load(file));
    }

    @Test
    void missingAndMalformedSettingsUseSafeDefaults() throws Exception {
        Path file = directory.resolve("flight.properties");
        assertEquals(FighterPreferences.DEFAULT, FighterPreferences.load(file));
        Files.writeString(file, "sensitivity=NaN\nstabilization=invalid\nvelocityDamping=true\n");
        assertEquals(new FighterPreferences(1, true, true, 1), FighterPreferences.load(file));
        Files.writeString(file, "sensitivity=900\nstabilization=false\nvelocityDamping=false\n");
        assertEquals(new FighterPreferences(4.0, false, false, 1), FighterPreferences.load(file));
    }
}
