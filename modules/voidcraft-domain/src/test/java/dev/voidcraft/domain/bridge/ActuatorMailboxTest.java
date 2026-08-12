package dev.voidcraft.domain.bridge;

import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.FIRST;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.actuator;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The game-to-physics half of ADR-0002 Decision D3's bridge: one slot per ship, latest wins.
 */
class ActuatorMailboxTest {

    @Test
    @DisplayName("an empty mailbox reads as absent rather than as null")
    void emptyMailboxIsAbsent() {
        assertEquals(Optional.empty(), new ActuatorMailbox().read());
    }

    @Test
    @DisplayName("an unread frame is replaced, not queued")
    void unreadFrameIsReplaced() {
        ActuatorMailbox mailbox = new ActuatorMailbox();
        mailbox.publish(actuator(FIRST, 1L));
        ActuatorFrame second = actuator(FIRST, 2L);
        mailbox.publish(second);

        assertSame(second, mailbox.read().orElseThrow(),
                "the physics thread must see only the newest frame; a queue would deliver the first");
    }

    @Test
    @DisplayName("reading does not consume, because a held force is applied on every physics step")
    void readingDoesNotConsume() {
        ActuatorMailbox mailbox = new ActuatorMailbox();
        ActuatorFrame frame = actuator(FIRST, 1L);
        mailbox.publish(frame);

        // ADR-0006 D7: the physics thread runs faster than the tick, so it reads the same frame
        // several times before the game thread replaces it. A consuming read would apply the force
        // on one substep in three.
        assertSame(frame, mailbox.read().orElseThrow());
        assertSame(frame, mailbox.read().orElseThrow());
        assertSame(frame, mailbox.read().orElseThrow());
    }

    @Test
    @DisplayName("a frame version that does not advance is a defect in the game thread, not backpressure")
    void nonAdvancingFrameVersionIsRefused() {
        ActuatorMailbox mailbox = new ActuatorMailbox();
        mailbox.publish(actuator(FIRST, 7L));

        assertThrows(ShipApiContractViolation.class, () -> mailbox.publish(actuator(FIRST, 7L)),
                "an equal version is not an advance");
        assertThrows(ShipApiContractViolation.class, () -> mailbox.publish(actuator(FIRST, 6L)),
                "a lower version is not an advance");
    }

    @Test
    @DisplayName("a refused publish leaves the previously published frame in place")
    void refusedPublishDoesNotDisturbTheSlot() {
        ActuatorMailbox mailbox = new ActuatorMailbox();
        ActuatorFrame good = actuator(FIRST, 7L);
        mailbox.publish(good);
        assertThrows(ShipApiContractViolation.class, () -> mailbox.publish(actuator(FIRST, 3L)));

        assertSame(good, mailbox.read().orElseThrow(),
                "a rejected frame must not have been written before the check");
    }

    @Test
    @DisplayName("clearing empties the slot and restarts the version watermark")
    void clearEmptiesTheSlot() {
        ActuatorMailbox mailbox = new ActuatorMailbox();
        mailbox.publish(actuator(FIRST, 9L));
        mailbox.clear();

        assertEquals(Optional.empty(), mailbox.read());
        // The fence clears the watermark for the same reason ADR-0002 clears R4's: a new
        // incarnation starts its own version sequence, and a retained watermark would reject every
        // frame of it forever.
        mailbox.publish(actuator(FIRST, 1L));
        assertEquals(1L, mailbox.read().orElseThrow().frameVersion());
    }

    @Test
    @DisplayName("a non-finite force cannot reach the mailbox because it cannot be constructed")
    void nonFiniteForceIsRefusedAtConstruction() {
        // ADR-0002 D3 requires outbound forces to be validated for finiteness. ADR-0006 D2 met that
        // requirement structurally, in ModelVector's constructor, so the mailbox deliberately has no
        // check of its own: a second check here could never fire and would be dead code claiming a
        // rule. This test pins the guarantee where it actually lives.
        assertThrows(IllegalArgumentException.class,
                () -> new Wrench(new ModelVector(Double.NaN, 0, 0), ModelVector.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new Wrench(ModelVector.ZERO, new ModelVector(0, Double.POSITIVE_INFINITY, 0)));
        assertTrue(new ActuatorMailbox().read().isEmpty());
    }
}
