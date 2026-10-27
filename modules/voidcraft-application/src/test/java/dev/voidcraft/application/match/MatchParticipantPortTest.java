package dev.voidcraft.application.match;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MatchParticipantPortTest {
    @Test
    void anUnknownParticipantDisplayNameDoesNotExposeTheirPrivateUuid() {
        UUID player = UUID.fromString("31903190-3190-3190-3190-319031903190");
        MatchParticipantPort port = new MatchParticipantPort() {
            @Override public boolean online(UUID id) { return false; }
            @Override public void tell(UUID id, String text) { }
            @Override public Optional<String> holdGameMode(UUID id, String mode) { return Optional.empty(); }
            @Override public boolean restoreGameMode(UUID id) { return false; }
            @Override public Optional<String> gameMode(UUID id) { return Optional.empty(); }
            @Override public boolean holdInventory(UUID id, java.util.List<KitItem> kit) { return false; }
            @Override public boolean restoreInventory(UUID id) { return true; }
            @Override public boolean issueKitItems(UUID id, java.util.List<KitItem> items) { return false; }
        };
        assertFalse(port.name(player).contains("31903190"), "names must not smuggle private IDs into results");
    }
}
