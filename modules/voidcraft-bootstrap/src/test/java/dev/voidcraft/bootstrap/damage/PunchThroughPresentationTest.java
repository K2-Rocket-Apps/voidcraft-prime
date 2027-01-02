package dev.voidcraft.bootstrap.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.damage.PunchThroughPacket;
import dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What of a committed outcome becomes a punch-through on the wire, and how many are sent a tick. */
class PunchThroughPresentationTest {

    private static final ShipKey TARGET = new ShipKey(4L);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ModelPoint STRIKE = new ModelPoint(0.5, 14.5, 3.5);
    private static final ModelPoint HULL = new ModelPoint(0.5, 8.5, 3.5);

    private final List<PunchThroughPacket.Payload> sent = new ArrayList<>();
    private final List<WorldPoint[]> where = new ArrayList<>();
    private boolean refuseNextSend;
    private final PunchThroughPresentation looks = new PunchThroughPresentation(new PunchThroughPresentation.Port() {
        @Override
        public Optional<Long> engineIdFor(ShipKey ship) {
            return ship.equals(TARGET) ? Optional.of(900L) : Optional.empty();
        }

        @Override
        public Optional<ShipFrame> frameOf(ShipKey ship) {
            return Optional.of(new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, new WorldPoint(100, 0, 0),
                    Rotation.IDENTITY, 1.0));
        }

        @Override
        public void send(ShipFrame frame, WorldPoint strike, WorldPoint hull, PunchThroughPacket.Payload payload) {
            if (refuseNextSend) {
                refuseNextSend = false;
                throw new IllegalStateException("the wire refused it");
            }
            sent.add(payload);
            where.add(new WorldPoint[] {strike, hull});
        }
    });

    @Test
    @DisplayName("a carried torpedo is sent once, with both points in her space and the share left at the hull")
    void aCarriedTorpedoIsSentOnce() {
        looks.onDamageOutcome(outcome(TARGET, 7L, ShieldHitSource.TORPEDO, 2_000, 1_500, Optional.of(HULL)));
        looks.tick();
        looks.tick();

        assertEquals(1, sent.size(), "once, not again on the next tick");
        PunchThroughPacket.Payload payload = sent.get(0);
        assertEquals(900L, payload.shipId());
        assertEquals(List.of(STRIKE.x(), STRIKE.y(), STRIKE.z()),
                List.of(payload.strikeX(), payload.strikeY(), payload.strikeZ()));
        assertEquals(List.of(HULL.x(), HULL.y(), HULL.z()), List.of(payload.hullX(), payload.hullY(), payload.hullZ()));
        assertEquals(0.75f, payload.share(), 1e-6f);
        assertEquals(ShieldHitSource.TORPEDO.wireId(), payload.sourceWireId());
        assertEquals(7L, payload.hitId());
        assertEquals(new WorldPoint(100.5, 8.5, 3.5), where.get(0)[1], "sent round the hull point in the world");
        assertEquals(1L, looks.sent());
    }

    @Test
    @DisplayName("a missile is sent too, and its own source rides")
    void aMissileIsSentToo() {
        looks.onDamageOutcome(outcome(TARGET, 8L, ShieldHitSource.MISSILE, 800, 200, Optional.of(HULL)));
        looks.tick();

        assertEquals(1, sent.size());
        assertEquals(ShieldHitSource.MISSILE.wireId(), sent.get(0).sourceWireId());
        assertEquals(0.25f, sent.get(0).share(), 1e-6f);
    }

    @Test
    @DisplayName("nothing is sent for a round not carried, one with nothing left, another weapon, or a refusal")
    void nothingElseIsSent() {
        looks.onDamageOutcome(outcome(TARGET, 1L, ShieldHitSource.TORPEDO, 2_000, 1_500, Optional.empty()));
        looks.onDamageOutcome(outcome(TARGET, 2L, ShieldHitSource.TORPEDO, 2_000, 0, Optional.of(HULL)));
        looks.onDamageOutcome(outcome(TARGET, 3L, ShieldHitSource.BEAM, 2_000, 1_500, Optional.of(HULL)));
        looks.onDamageOutcome(outcome(TARGET, 4L, ShieldHitSource.OTHER, 2_000, 1_500, Optional.of(HULL)));
        DamageOutcome any = outcome(TARGET, 5L, ShieldHitSource.TORPEDO, 2_000, 1_500, Optional.empty());
        looks.onDamageOutcome(new DamageOutcome(any.queued(), Optional.empty(), Optional.empty(),
                Optional.of(DamageFaultCode.PROTECTED), any.tick()));
        looks.onDamageOutcome(outcome(new ShipKey(99L), 6L, ShieldHitSource.TORPEDO, 2_000, 1_500,
                Optional.of(HULL)));
        looks.tick();

        assertTrue(sent.isEmpty(), sent.toString());
    }

    @Test
    @DisplayName("at most sixteen are sent for one tick; the rest are dropped and counted, and the next tick is fresh")
    void boundedATick() {
        for (long id = 1; id <= 20; id++) {
            looks.onDamageOutcome(outcome(TARGET, id, ShieldHitSource.TORPEDO, 2_000, 1_000, Optional.of(HULL)));
        }
        looks.tick();
        assertEquals(PunchThroughPresentation.MAX_PER_TICK, sent.size());
        assertEquals(4L, looks.dropped());

        looks.onDamageOutcome(outcome(TARGET, 21L, ShieldHitSource.TORPEDO, 2_000, 1_000, Optional.of(HULL)));
        looks.tick();
        assertEquals(PunchThroughPresentation.MAX_PER_TICK + 1, sent.size());
    }

    @Test
    @DisplayName("a send that throws part-way does not send the tick's punch-throughs again on the next tick")
    void aFailedSendIsNotRepeated() {
        looks.onDamageOutcome(outcome(TARGET, 1L, ShieldHitSource.TORPEDO, 2_000, 1_000, Optional.of(HULL)));
        looks.onDamageOutcome(outcome(TARGET, 2L, ShieldHitSource.TORPEDO, 2_000, 1_000, Optional.of(HULL)));
        refuseNextSend = true;
        assertThrows(IllegalStateException.class, looks::tick);

        looks.tick();
        assertTrue(sent.isEmpty(), "what that tick held is not sent again: " + sent);

        looks.onDamageOutcome(outcome(TARGET, 3L, ShieldHitSource.TORPEDO, 2_000, 1_000, Optional.of(HULL)));
        looks.tick();
        assertEquals(List.of(3L), sent.stream().map(PunchThroughPacket.Payload::hitId).toList(), "the next is fresh");
    }

    private static DamageOutcome outcome(ShipKey ship, long id, ShieldHitSource source, int incoming, int residual,
            Optional<ModelPoint> carriedTo) {
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        DamageRequest request = new DamageRequest(handle, 1, new WorldPoint(100.5, 14.5, 3.5),
                new WorldPoint(100.5, 30, 3.5), Optional.of(new WorldVector(0, -1, 0)), incoming, 10,
                DamageKind.BLAST, DamageIngress.PRIMARY, 4, 0, "projectile:" + id, id, Optional.empty())
                .withShieldSource(source);
        QueuedDamage queued = new QueuedDamage(id, request, STRIKE, new ModelPoint(0.5, 30, 3.5),
                Optional.empty(), Optional.empty(), 10, 0);
        EnergyAccount energy = new EnergyAccount(incoming, incoming - residual, 0, residual, 0, residual, 0, 0);
        DamagePlan plan = new DamagePlan(2, handle, 10, id, DamageKind.BLAST, "projectile:" + id, List.of(),
                List.of(), energy, new SplitObservation(PartitionVerdict.INCONCLUSIVE, 0, 1), List.of(), List.of(),
                false);
        return new DamageOutcome(queued, Optional.of(plan), Optional.empty(), Optional.empty(), new TickStamp(10L),
                carriedTo);
    }
}
