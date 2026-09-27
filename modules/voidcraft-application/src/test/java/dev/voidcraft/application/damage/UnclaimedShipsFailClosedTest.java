package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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

/** ADR-0067 D6 fails closed on a bad claims file or a mistyped setting (found by independent review). */
class UnclaimedShipsFailClosedTest {

    @TempDir
    Path temporary;

    private static DamageHit hitOn(long ship, long attacker) {
        return new DamageHit(new ShipHandle(new ShipKey(ship), ShipEpoch.INITIAL),
                1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                1, 0, 1000, DamageKind.RAY, 0, 1, "test:review", 1L,
                Optional.of(DamageProvenance.automation(new ActorKey(attacker), new ShipKey(99L))));
    }

    /**
     * The bootstrap logs "Damage claims invalid at startup; damage remains protected" when the
     * operator's file does not parse. Under the new OPEN default the registry is left unconfigured,
     * so the ship the operator claimed for actor 71 is hit-able by anyone.
     */
    @Test
    void anInvalidClaimFileAtStartupLeavesTheOperatorsClaimedShipProtected() throws Exception {
        Path file = temporary.resolve("damage-claims.txt");
        // ship 12 belongs to actor 71; one bad line elsewhere in the file
        Files.writeString(file, "ship.12=actor:71\nship.13 = not-a-uuid\n");
        DamageProtectionRuntime runtime = new DamageProtectionRuntime(file, UnclaimedShips.DEFAULT);
        assertThrows(IllegalArgumentException.class, runtime::reload);

        assertNotEquals("ALLOW", runtime.policy().evaluate(hitOn(12L, 666L)).reason(),
                "a stranger may hit the ship the operator's (unparseable) file claims for actor 71");
    }

    /** A typo in the property selects the permissive setting, not the protective one. */
    @Test
    void aMistypedPropertyDoesNotSilentlyOpenEveryShip() {
        String previous = System.getProperty(UnclaimedShips.PROPERTY);
        try {
            System.setProperty(UnclaimedShips.PROPERTY, "protect");
            assertEquals(UnclaimedShips.PROTECTED, UnclaimedShips.fromSystemProperty(),
                    "-Dvoidcraft.damage.unclaimed=protect resolved to OPEN");
        } finally {
            if (previous == null) {
                System.clearProperty(UnclaimedShips.PROPERTY);
            } else {
                System.setProperty(UnclaimedShips.PROPERTY, previous);
            }
        }
    }
}
