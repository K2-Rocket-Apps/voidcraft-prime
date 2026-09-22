package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.client.projectile.ImpactEffects;
import dev.voidcraft.model.projectile.ImpactEffectStyle;
import dev.voidcraft.model.projectile.ImpactPresentationKind;
import dev.voidcraft.model.projectile.MunitionKind;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Where a committed hull hit or a fizzled miss becomes an Issue #155 layered impact sequence, and
 * where an interception never does — the same "one moment, one presentation" discipline {@code
 * ProjectileClientStateInterceptFlashTest} proves for the kill flash. Every case runs the real wire
 * encoder and decoder.
 */
class ProjectileClientStateImpactEffectsTest {

    @BeforeEach
    void resetSharedStore() {
        ProjectileClientState.reset();
    }

    private static boolean accept(long round, ProjectileEventKind kind, byte munitionOrdinal,
            double x, double y, double z) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(buf, new ProjectileEventPacket.Payload(
                round, (byte) kind.ordinal(), munitionOrdinal, x, y, z));
        return ProjectileClientState.acceptEvent(ProjectileEventPacket.read(buf));
    }

    @Test
    @DisplayName("a hull hit that crossed the wire becomes one IMPACT sequence, at the committed position")
    void anImpactBecomesOneSequence() {
        assertTrue(accept(42L, ProjectileEventKind.IMPACT, ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                120.5, 64.25, -33.75));

        List<ImpactEffects.Sequence> live =
                ProjectileClientState.impactEffects().sequences(ProjectileClientState.tick());
        assertEquals(1, live.size());
        assertEquals(42L, live.get(0).projectileVisualId());
        assertEquals(ImpactPresentationKind.IMPACT, live.get(0).kind());
        assertEquals(120.5, live.get(0).worldX());
        assertEquals(64.25, live.get(0).worldY());
        assertEquals(-33.75, live.get(0).worldZ());
    }

    @Test
    @DisplayName("a flight that ended without a hit becomes one MISS sequence, never an IMPACT")
    void aMissBecomesOneSequence() {
        assertTrue(accept(7L, ProjectileEventKind.MISS, ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                1.0, 2.0, 3.0));

        List<ImpactEffects.Sequence> live =
                ProjectileClientState.impactEffects().sequences(ProjectileClientState.tick());
        assertEquals(1, live.size());
        assertEquals(ImpactPresentationKind.MISS, live.get(0).kind());
    }

    @Test
    @DisplayName("an interception never produces an impact-effect sequence: it draws its own kill flash only")
    void anInterceptionNeverProducesAnImpactSequence() {
        assertTrue(accept(9L, ProjectileEventKind.INTERCEPT, ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                1.0, 2.0, 3.0));

        assertEquals(0, ProjectileClientState.impactEffects().activeCount(ProjectileClientState.tick()),
                "an interception must never look like a hull impact or a fizzled miss");
        assertEquals(1, ProjectileClientState.flashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("a launch never produces an impact-effect sequence")
    void aLaunchNeverProducesAnImpactSequence() {
        accept(3L, ProjectileEventKind.LAUNCH, (byte) MunitionKind.TORPEDO.ordinal(), 1.0, 2.0, 3.0);

        assertEquals(0, ProjectileClientState.impactEffects().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("a torpedo's launch, learned by its track, makes its later impact draw at torpedo scale")
    void aTorpedosLaunchScalesItsLaterImpact() {
        accept(11L, ProjectileEventKind.LAUNCH, (byte) MunitionKind.TORPEDO.ordinal(), 0.0, 0.0, 0.0);
        // The munition family only reaches a round's track once a snapshot creates one — a launch
        // event alone only parks it as pending (see ProjectileTracks.pendingMunitionKinds) — and in
        // real flight a torpedo's armed, contact-fused flight always outlasts at least one snapshot
        // cadence before any terminal event can land.
        ProjectileClientState.acceptSnapshot(
                new ProjectileSnapshotPacket.Payload(11L, 1.0, 1.0, 1.0, 0f, 0f, 0f));

        accept(11L, ProjectileEventKind.IMPACT, ProjectileEventPacket.UNKNOWN_MUNITION_KIND, 5.0, 5.0, 5.0);

        ImpactEffects.Sequence sequence =
                ProjectileClientState.impactEffects().sequences(ProjectileClientState.tick()).get(0);
        assertEquals(ImpactEffectStyle.warheadScale(MunitionKind.TORPEDO), sequence.warheadScale(), 1e-9);
    }

    @Test
    @DisplayName("an impact for a round whose launch this client never saw scales conservatively")
    void anImpactWithNoKnownLaunchScalesConservatively() {
        accept(13L, ProjectileEventKind.IMPACT, ProjectileEventPacket.UNKNOWN_MUNITION_KIND, 0.0, 0.0, 0.0);

        ImpactEffects.Sequence sequence =
                ProjectileClientState.impactEffects().sequences(ProjectileClientState.tick()).get(0);
        assertEquals(ImpactEffectStyle.warheadScaleForOrdinal(-1), sequence.warheadScale(), 1e-9);
    }

    @Test
    @DisplayName("reset drops every impact-effect sequence, for a disconnect or joining a world")
    void resetDropsEveryImpactSequence() {
        accept(1L, ProjectileEventKind.IMPACT, ProjectileEventPacket.UNKNOWN_MUNITION_KIND, 0.0, 0.0, 0.0);

        ProjectileClientState.reset();

        assertEquals(0, ProjectileClientState.impactEffects().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("an impact the track store refuses, at a non-finite position, makes no sequence")
    void aRefusedImpactMakesNoSequence() {
        assertTrue(!accept(5L, ProjectileEventKind.IMPACT, ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                Double.NaN, 2.0, 3.0));

        assertEquals(0, ProjectileClientState.impactEffects().activeCount(ProjectileClientState.tick()));
    }
}
