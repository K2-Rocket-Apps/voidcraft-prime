package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DamageClaimFileTest {

    @TempDir
    Path temporary;

    @Test
    void serverFileLoadsUuidAndAutomationActorsWithoutPartialReload() throws Exception {
        UUID owner = UUID.fromString("fdad8e89-b43d-48f4-b191-cc85c3517001");
        Path file = temporary.resolve("damage-claims.txt");
        Files.writeString(file, "ship.12=" + owner + ",actor:77\n");
        DamageClaimRegistry claims = new DamageClaimRegistry();

        assertTrue(DamageClaimFile.reload(file, claims));
        DamageClaim claim = claims.claimOf(new ShipKey(12L)).orElseThrow();
        assertEquals(ActorKeys.fromUuid(owner), claim.owner());
        assertTrue(claim.entitles(new ActorKey(77L)));
        assertTrue(claims.configured());

        Files.writeString(file, "ship.12=" + owner + "\nship.12=actor:99\n");
        assertThrows(IllegalArgumentException.class, () -> DamageClaimFile.reload(file, claims));
        assertEquals(claim, claims.claimOf(new ShipKey(12L)).orElseThrow());
    }

    @Test
    void missingProviderDisablesTheConfiguredPolicy() throws Exception {
        Path file = temporary.resolve("damage-claims.txt");
        DamageClaimRegistry claims = new DamageClaimRegistry();
        Files.writeString(file, "ship.12=actor:71\n");
        DamageClaimFile.reload(file, claims);
        Files.delete(file);

        assertFalse(DamageClaimFile.reload(file, claims));
        assertFalse(claims.configured());
        assertTrue(claims.claimOf(new ShipKey(12L)).isEmpty());
    }
}
