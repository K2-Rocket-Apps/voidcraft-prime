package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DamageProtectionRuntimeTest {

    @TempDir
    Path temporary;

    @Test
    void openWeaponClaimsDoNotGrantCollisionAuthority() {
        var runtime = new DamageProtectionRuntime(temporary.resolve("claims.txt"), UnclaimedShips.OPEN);
        var target = new ShipHandle(new ShipKey(12), ShipEpoch.INITIAL);
        var other = new ShipHandle(new ShipKey(13), ShipEpoch.INITIAL);
        var source = dev.voidcraft.model.damage.ContactSource.ship(
                new dev.voidcraft.model.space.DimensionKey("minecraft", "overworld"), other);
        var provenance = DamageProvenance.collision(source);
        assertEquals(Optional.of(other.ship()), provenance.sourceShip());
        assertEquals("COLLISION_POLICY_UNCONFIGURED", runtime.policy().evaluateContact(target, provenance).reason());
        runtime.fileClaims().replace(java.util.Map.of(target.ship(),
                new DamageClaim(DamageProvenance.ENVIRONMENT_ACTOR, java.util.Set.of())));
        assertEquals("COLLISION_CLAIM_PROTECTED", runtime.policy().evaluateContact(target, provenance).reason());
    }

    @Test
    void liveCompositionStaysClosedUntilAnOperatorInstallsAValidProvider() throws Exception {
        Path file = temporary.resolve("damage-claims.txt");
        DamageProtectionRuntime runtime = new DamageProtectionRuntime(file);
        DamageHit hit = new DamageHit(new ShipHandle(new ShipKey(12L), ShipEpoch.INITIAL),
                1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                1, 0, 1000, DamageKind.RAY, 0, 1, "test:runtime", 1L,
                Optional.of(DamageProvenance.automation(
                        new ActorKey(71L), new ShipKey(13L))));

        assertEquals(DamageProtectionPolicies.UNCONFIGURED_REASON,
                runtime.policy().evaluate(hit).reason());
        Files.writeString(file, "ship.12=actor:71\n");
        assertTrue(runtime.reload());
        assertEquals("ALLOW", runtime.policy().evaluate(hit).reason());

        Files.writeString(file, "ship.12=actor:71\nship.12=actor:72\n");
        assertThrows(IllegalArgumentException.class, runtime::reload);
        assertEquals("ALLOW", runtime.policy().evaluate(hit).reason());
    }
}
