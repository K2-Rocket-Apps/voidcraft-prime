package dev.voidcraft.application.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.transporter.CommunicatorBind.Outcome;
import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing;
import dev.voidcraft.domain.transporter.CommunicatorSeal;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A refused bind does not rewrite the pairing a seal was made from. */
class CommunicatorBindTest {

    private final CommunicatorRegistry registry = new CommunicatorRegistry();
    private final CommunicatorSeal seal = new CommunicatorSeal(new byte[CommunicatorSeal.SECRET_BYTES]);
    private final ShipKey home = new ShipKey(7);
    private final UUID holder = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    @DisplayName("the holder's own item repairs; someone else's item gets a new pairing and the old seal stays")
    void holderRepairsAndAStrangerGetsANewPairing() {
        Pairing paired = registry.pair(holder, home).orElseThrow();
        String original = seal.seal(paired.id(), paired.epoch(), holder, home.value());
        assertEquals(Outcome.REPAIRED, CommunicatorBind.apply(registry, holder, Optional.of(paired.id()), home, true)
                .outcome());
        Pairing repaired = registry.find(paired.id()).orElseThrow();
        assertEquals(holder, repaired.holder());
        assertEquals(paired.epoch() + 1, repaired.epoch());
        assertFalse(seal.verify(repaired.id(), repaired.epoch(), holder, home.value(), original));
        assertTrue(seal.verify(paired.id(), paired.epoch(), holder, home.value(), original));

        String afterRepair = seal.seal(repaired.id(), repaired.epoch(), holder, home.value());
        CommunicatorBind.Result claimed = CommunicatorBind.apply(registry, other, Optional.of(paired.id()), home, true);
        assertEquals(Outcome.CREATED, claimed.outcome());
        Pairing created = claimed.pairing().orElseThrow();
        assertEquals(other, created.holder());
        assertNotEquals(paired.id(), created.id());
        assertEquals(repaired, registry.find(paired.id()).orElseThrow());
        assertTrue(seal.verify(repaired.id(), repaired.epoch(), holder, home.value(), afterRepair));
    }

    @Test
    @DisplayName("a revoked holder who is not permitted leaves the revoked seal as it is")
    void revokedHolderWritesNothing() {
        Pairing paired = registry.pair(holder, home).orElseThrow();
        assertTrue(registry.revoke(paired.id()));
        Pairing revoked = registry.find(paired.id()).orElseThrow();
        String revokedSeal = seal.seal(revoked.id(), revoked.epoch(), holder, home.value());
        assertEquals(Outcome.NOT_PERMITTED,
                CommunicatorBind.apply(registry, holder, Optional.of(paired.id()), home, false).outcome());
        assertEquals(revoked, registry.find(paired.id()).orElseThrow());
        assertTrue(seal.verify(revoked.id(), revoked.epoch(), holder, home.value(), revokedSeal));
        assertFalse(registry.repair(paired.id(), other, home).isPresent());
        assertEquals(revoked, registry.find(paired.id()).orElseThrow());
    }
}
