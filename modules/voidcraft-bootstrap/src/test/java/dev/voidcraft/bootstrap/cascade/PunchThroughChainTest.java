package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.damage.PunchThroughPacket;
import dev.voidcraft.bootstrap.damage.PunchThroughPresentation;
import dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The whole chain that tells a client a torpedo went through a shield it broke (torpedowire): a real torpedo launched
 * through the cascade rig's production launcher, projectile, shield and damage systems, the engine's committed
 * outcome, {@link PunchThroughPresentation}, and the packet's own bytes read back as a client reads them.
 */
class PunchThroughChainTest {

    /** {@code CascadeVariantsTest}'s heavy face: a charge and an emitter that hold a whole warhead. */
    private static final double FULL_CHARGE = 4_000.0;
    private static final ShieldTuning HEAVY_SHIELD = new ShieldTuning(
            (int) FULL_CHARGE, 8, 1500, 25, 30, 2, 1, 60, 120, 200, true,
            40, 10, 25, 2_000, 4_000, 100, 200, 4, 2, 10, 6, 8);
    private static final int MISMATCHED_FREQUENCY_DECI_GHZ = 950;

    /** What the presentation sent, read back through the wire. */
    private record Told(PunchThroughPacket.Payload payload, WorldPoint hullInWorld) {
    }

    private static final class Rig {
        final AtomicReference<CascadeHarness> harness = new AtomicReference<>();
        final List<Told> told = new ArrayList<>();
        final List<DamageOutcome> outcomes = new ArrayList<>();
        final PunchThroughPresentation looks = new PunchThroughPresentation(new PunchThroughPresentation.Port() {
            @Override
            public Optional<Long> engineIdFor(ShipKey ship) {
                return Optional.of(ship.value());
            }

            @Override
            public Optional<ShipFrame> frameOf(ShipKey ship) {
                return Optional.of(harness.get().world.frameOf(ship));
            }

            @Override
            public void send(ShipFrame frame, WorldPoint strike, WorldPoint hull, PunchThroughPacket.Payload sent) {
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                PunchThroughPacket.write(buf, sent);
                told.add(new Told(PunchThroughPacket.read(buf), hull));
            }
        });

        void listen(CascadeHarness live) {
            harness.set(live);
            live.damage.addOutcomeObserver(looks);
            live.damage.addOutcomeObserver(outcomes::add);
        }
    }

    @Test
    @DisplayName("a torpedo that collapses the starboard face yields exactly one punch-through, at her hull")
    void aCollapsingTorpedoYieldsOne() {
        Rig rig = new Rig();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, rig::listen);
        rig.looks.tick();

        assertTrue(run.impact().orElseThrow().collapsed(), "the canonical torpedo breaks her starboard face");
        assertEquals(1, rig.told.size(), "one carried hit, one packet: " + rig.told);
        DamageOutcome carried = rig.outcomes.stream().filter(o -> o.carriedTo().isPresent()).findFirst()
                .orElseThrow();
        PunchThroughPacket.Payload payload = rig.told.get(0).payload();
        System.out.println("PUNCH-CHAIN " + payload + " energy=" + run.energy());
        ModelPoint hull = carried.carriedTo().orElseThrow();
        ModelPoint strike = carried.queued().localImpact();
        assertEquals(run.harness.ship.value(), payload.shipId());
        assertEquals(List.of(strike.x(), strike.y(), strike.z()),
                List.of(payload.strikeX(), payload.strikeY(), payload.strikeZ()), "the strike on her bubble");
        assertEquals(List.of(hull.x(), hull.y(), hull.z()), List.of(payload.hullX(), payload.hullY(), payload.hullZ()),
                "the cell her path met");
        assertEquals(CascadeShip.IMPACT_ARMOUR_CELL.centreInModel(), hull, "which is the armour cell it was aimed at");
        double apart = Math.sqrt(Math.pow(strike.x() - hull.x(), 2) + Math.pow(strike.y() - hull.y(), 2)
                + Math.pow(strike.z() - hull.z(), 2));
        assertTrue(apart > 1.0, "the strike stands off her plating: " + strike + " to " + hull);
        EnergyAccount energy = run.energy();
        assertEquals((float) energy.residual() / energy.incoming(), payload.share(), 1e-6f,
                "the share left at the hull: " + energy);
        assertTrue(payload.share() > 0.5f, "a one-emitter flank takes little of a torpedo: " + payload.share());
        assertEquals(ShieldHitSource.TORPEDO.wireId(), payload.sourceWireId());
        assertEquals(carried.queued().id(), payload.hitId());
    }

    @Test
    @DisplayName("a face that holds yields none")
    void aHoldingFaceYieldsNone() {
        Rig rig = new Rig();
        CascadeRun run = CascadeRun.armed(CascadeShip.FRAME_ANCHOR, HEAVY_SHIELD, CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> {
                    harness.setStarboardShield(FULL_CHARGE, MISMATCHED_FREQUENCY_DECI_GHZ);
                    rig.listen(harness);
                });
        rig.looks.tick();

        assertTrue(run.detonated(), "the round still went off on her shield");
        assertFalse(run.impact().orElseThrow().collapsed(), "and the face held");
        assertTrue(rig.told.isEmpty(), rig.told.toString());
    }
}
