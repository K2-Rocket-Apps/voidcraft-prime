package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.client.pointdefense.InterceptFlashEffects;
import dev.voidcraft.model.pointdefense.InterceptFlashStyle;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Where a committed interception becomes a kill flash, and only there.
 *
 * <p>Issue #156 requires that an interception flash and a hull-impact explosion never both fire for
 * one round. The server commits exactly one terminal moment per round and this state is the one place
 * a client decides what a moment means, so the guarantee is made here: an interception, and nothing
 * else, is routed to the flash store, and a round is flashed once however many times it is reported.
 * Every case runs the real wire encoder and decoder, like {@code ProjectileClientStateTest}.
 */
class ProjectileClientStateInterceptFlashTest {

    @BeforeEach
    void resetSharedStore() {
        ProjectileClientState.reset();
    }

    private static boolean accept(long round, ProjectileEventKind kind, double x, double y, double z) {
        return acceptOrdinal(round, (byte) kind.ordinal(), x, y, z);
    }

    private static boolean acceptOrdinal(long round, byte kindOrdinal, double x, double y, double z) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(buf, new ProjectileEventPacket.Payload(
                round, kindOrdinal, ProjectileEventPacket.UNKNOWN_MUNITION_KIND, x, y, z));
        return ProjectileClientState.acceptEvent(ProjectileEventPacket.read(buf));
    }

    @Test
    @DisplayName("an interception that crossed the wire becomes one flash, at the committed position")
    void anInterceptionBecomesOneFlashAtTheCommittedPosition() {
        assertTrue(accept(42L, ProjectileEventKind.INTERCEPT, 120.5, 64.25, -33.75));

        List<InterceptFlashEffects.Flash> flashes =
                ProjectileClientState.flashes().flashes(ProjectileClientState.tick());
        assertEquals(1, flashes.size());
        assertEquals(42L, flashes.get(0).projectileVisualId());
        assertEquals(120.5, flashes.get(0).worldX());
        assertEquals(64.25, flashes.get(0).worldY());
        assertEquals(-33.75, flashes.get(0).worldZ());
    }

    @Test
    @DisplayName("no other moment makes a kill flash: nothing was intercepted by a launch, a hit or a miss")
    void onlyAnInterceptionMakesAKillFlash() {
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            if (kind == ProjectileEventKind.INTERCEPT) {
                continue;
            }
            assertTrue(accept(7L, kind, 1.0, 2.0, 3.0), kind + " is still a recognised moment");
        }

        assertEquals(0, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()),
                "a hull strike must never wear the flash of a round that was shot down in space");
    }

    @Test
    @DisplayName("a round reported intercepted twice is flashed once")
    void aRoundReportedTwiceIsFlashedOnce() {
        accept(9L, ProjectileEventKind.INTERCEPT, 1.0, 2.0, 3.0);
        accept(9L, ProjectileEventKind.INTERCEPT, 1.0, 2.0, 3.0);

        assertEquals(1, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("a round reported intercepted and then struck still shows one flash, and the strike adds none")
    void aRoundBothInterceptedAndStruckShowsOneFlash() {
        accept(11L, ProjectileEventKind.INTERCEPT, 1.0, 2.0, 3.0);
        accept(11L, ProjectileEventKind.IMPACT, 1.0, 2.0, 3.0);

        assertEquals(1, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("an event kind from a newer server is dropped for the flash as it is for everything else")
    void anUnknownKindMakesNoFlash() {
        assertFalse(acceptOrdinal(5L, (byte) 120, 1.0, 2.0, 3.0));

        assertEquals(0, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("an interception the track store refuses, at a non-finite position, makes no flash")
    void aRefusedInterceptionMakesNoFlash() {
        assertFalse(accept(5L, ProjectileEventKind.INTERCEPT, Double.NaN, 2.0, 3.0));

        assertEquals(0, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("a flash ages on the client's own clock and is gone when its lifetime has elapsed")
    void aFlashAgesOnTheClientClock() {
        accept(3L, ProjectileEventKind.INTERCEPT, 1.0, 2.0, 3.0);

        for (int tick = 0; tick < InterceptFlashStyle.LIFETIME_TICKS; tick++) {
            assertEquals(1, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
            ProjectileClientState.advanceTick();
        }

        assertEquals(0, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("reset drops every flash, for a disconnect or joining a world")
    void resetDropsEveryFlash() {
        accept(3L, ProjectileEventKind.INTERCEPT, 1.0, 2.0, 3.0);

        ProjectileClientState.reset();

        assertEquals(0, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
    }
}
