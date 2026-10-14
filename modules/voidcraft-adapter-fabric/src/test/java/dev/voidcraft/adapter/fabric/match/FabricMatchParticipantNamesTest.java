package dev.voidcraft.adapter.fabric.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.mojang.authlib.GameProfile;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FabricMatchParticipantNamesTest {
    @Test
    void cachedOfflineNamesStayReadableAndUnknownProfilesNeverBecomeUuidLabels() {
        UUID id = UUID.fromString("31903190-3190-3190-3190-319031903190");
        assertEquals("Alice", FabricMatchParticipants.offlineName(Optional.of(new GameProfile(id, "Alice"))));
        String unknown = FabricMatchParticipants.offlineName(Optional.empty());
        assertEquals("Crew member", unknown);
        assertFalse(unknown.contains(id.toString()));
        assertEquals("Crew member", FabricMatchParticipants.offlineName(Optional.of(new GameProfile(id, ""))));
    }
}
