package dev.voidcraft.bootstrap.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.projectile.ProjectileTracks;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import java.lang.reflect.Field;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #152: the cadence the client interpolates at is the cadence the server actually snapshots
 * at.
 *
 * <p>{@code ProjectileTracks.EXPECTED_CADENCE_TICKS} (in {@code voidcraft-client}) mirrors {@code
 * ProjectileSystem.SNAPSHOT_INTERVAL_TICKS} (in {@code voidcraft-domain}). Neither module may see
 * the other under ADR-0002, and the domain constant is package-private on purpose, so the mirror
 * cannot be a reference. This test lives in {@code voidcraft-bootstrap} — the one module allowed to
 * see both sides — and reads the domain constant by reflection, so a change to either value fails
 * a build rather than silently drawing every torpedo slightly too fast or too slow.
 */
class ProjectileSnapshotCadenceWiringTest {

    @Test
    @DisplayName("the client's expected snapshot cadence is the server's snapshot interval")
    void expectedCadenceMatchesTheServerSnapshotInterval() throws ReflectiveOperationException {
        Field interval = ProjectileSystem.class.getDeclaredField("SNAPSHOT_INTERVAL_TICKS");
        interval.setAccessible(true);

        assertEquals(interval.getLong(null), ProjectileTracks.EXPECTED_CADENCE_TICKS,
                "ProjectileTracks.EXPECTED_CADENCE_TICKS must mirror ProjectileSystem.SNAPSHOT_INTERVAL_TICKS");
    }
}
