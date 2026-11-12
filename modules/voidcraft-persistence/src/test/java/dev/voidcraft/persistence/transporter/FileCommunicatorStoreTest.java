package dev.voidcraft.persistence.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileCommunicatorStoreTest {

    @TempDir
    Path directory;

    @Test
    void pairingsSurviveARestartAndARevocationIsKept() throws Exception {
        CommunicatorRegistry registry = new CommunicatorRegistry();
        UUID crew = new UUID(1, 2);
        CommunicatorRegistry.Pairing first = registry.pair(crew, new ShipKey(7)).orElseThrow();
        CommunicatorRegistry.Pairing second = registry.pair(crew, new ShipKey(8)).orElseThrow();
        registry.revoke(first.id());
        registry.setConsent(second.id(), true, false);
        registry.orphan(new ShipKey(8));
        FileCommunicatorStore store = new FileCommunicatorStore(directory);
        store.save(registry.entries());
        CommunicatorRegistry reloaded = new CommunicatorRegistry();
        reloaded.restore(store.load());
        assertEquals(registry.entries(), reloaded.entries());
        assertTrue(reloaded.verify(first.id(), first.epoch(), crew).isEmpty(), "still revoked");
        CommunicatorRegistry.Pairing third = reloaded.pair(crew, new ShipKey(9)).orElseThrow();
        assertTrue(third.id() > second.id(), "ids are not reused after a restart");
    }

    @Test
    void anUnreadableFileIsSetAsideAndTheSecretIsMadeOnce() throws Exception {
        Files.writeString(directory.resolve("communicators.dat"), "garbage\n");
        FileCommunicatorStore store = new FileCommunicatorStore(directory);
        assertTrue(store.load().isEmpty());
        assertTrue(Files.exists(directory.resolve("communicators.dat.unreadable")));
        byte[] secret = store.secret();
        assertArrayEquals(secret, store.secret(), "made once, then read back");
        assertEquals(32, secret.length);
    }
}
