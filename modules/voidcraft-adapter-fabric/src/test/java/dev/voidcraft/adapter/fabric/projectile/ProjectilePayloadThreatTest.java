package dev.voidcraft.adapter.fabric.projectile;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The part a review cannot enforce on its own: that neither client-facing projectile payload is
 * structurally capable of carrying sensor, guidance, or attribution knowledge.
 *
 * <p>Checked by exact (case-insensitive) match against each record component's simple name, not by
 * substring, because a field such as {@code worldX} must not be flagged for merely containing
 * letters that also appear in a forbidden name.
 */
class ProjectilePayloadThreatTest {

    private static final List<String> FORBIDDEN =
            List.of("target", "ownership", "sourcelauncher", "lastquality", "shipkey");

    @Test
    @DisplayName("the snapshot payload names none of the forbidden sensor/attribution fields")
    void snapshotPayloadCannotCarryHiddenState() {
        assertNoForbiddenField(ProjectileSnapshotPacket.Payload.class);
    }

    @Test
    @DisplayName("the event payload names none of the forbidden sensor/attribution fields")
    void eventPayloadCannotCarryHiddenState() {
        assertNoForbiddenField(ProjectileEventPacket.Payload.class);
    }

    private static void assertNoForbiddenField(Class<?> payloadType) {
        for (RecordComponent component : payloadType.getRecordComponents()) {
            String name = component.getName().toLowerCase(Locale.ROOT);
            assertFalse(FORBIDDEN.contains(name),
                    payloadType.getSimpleName() + " must not declare a field named "
                            + component.getName());
        }
    }
}
