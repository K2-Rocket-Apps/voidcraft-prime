package dev.voidcraft.bootstrap.damage;

import dev.voidcraft.adapter.fabric.damage.PunchThroughBroadcast;
import dev.voidcraft.adapter.fabric.damage.PunchThroughPacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;

/**
 * Tells the clients near a hit that a torpedo or missile went through the shield face it broke and struck the hull
 * behind it with what it had left (ADR-0108 Amendment 2), so they can draw it.
 *
 * <p>It reads only the damage engine's own committed outcome: {@link DamageOutcome#carriedTo()} is present exactly
 * when the engine carried the round, and the plan's energy says what reached the hull. A refused request, a commit
 * that rolled back and a round that was not carried reach here without a plan or without that point, so nothing is
 * sent for them. It decides nothing and changes nothing.
 *
 * <p>Outcomes are held until {@link #tick}, at most {@link #MAX_PER_TICK} for one flush; past that they are dropped
 * and counted ({@link #dropped}). {@code VoidcraftBootstrap} flushes in P10 just before the hull impacts are published,
 * so a client hears of the round going through before it hears what it did to the plating.
 */
public final class PunchThroughPresentation implements DamageOutcomeObserver {

    /** The most punch-throughs sent for one tick; a client shows eight at once and draws four. */
    public static final int MAX_PER_TICK = 16;

    /** Where a punch-through is sent: the struck ship's frame and Valkyrien Skies id, and the wire. */
    public interface Port {
        /**
         * @param ship the struck ship
         * @return the id her clients know her by, if she has one
         */
        Optional<Long> engineIdFor(ShipKey ship);

        /**
         * @param ship the struck ship
         * @return her live frame, if it can be read
         */
        Optional<ShipFrame> frameOf(ShipKey ship);

        /**
         * Sends one punch-through.
         *
         * @param frame her frame
         * @param strike the strike on her shield, world space
         * @param hull the hull point, world space
         * @param payload what is sent
         */
        void send(ShipFrame frame, WorldPoint strike, WorldPoint hull, PunchThroughPacket.Payload payload);
    }

    private final Port port;
    private final List<DamageOutcome> pending = new ArrayList<>();
    private long sent;
    private long dropped;

    /**
     * @param port where punch-throughs are sent
     */
    public PunchThroughPresentation(Port port) {
        this.port = Objects.requireNonNull(port, "port");
    }

    /**
     * The production wiring: frames and ids from the engine binding, packets to the players near the hit.
     *
     * @param server the running server
     * @param ships frames and Valkyrien Skies ids
     * @return the presentation
     */
    public static PunchThroughPresentation live(MinecraftServer server, ReplicatedShips ships) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(ships, "ships");
        return new PunchThroughPresentation(new Port() {
            @Override
            public Optional<Long> engineIdFor(ShipKey ship) {
                return ships.engineIdFor(ship);
            }

            @Override
            public Optional<ShipFrame> frameOf(ShipKey ship) {
                var handle = ships.directory().resolve(ship);
                if (!handle.isAvailable()) {
                    return Optional.empty();
                }
                var frame = ships.state().frameOf(handle.orElseThrow());
                return frame.isAvailable() ? Optional.of(frame.orElseThrow()) : Optional.empty();
            }

            @Override
            public void send(ShipFrame frame, WorldPoint strike, WorldPoint hull,
                    PunchThroughPacket.Payload payload) {
                PunchThroughBroadcast.broadcast(server, frame.dimension().namespace(), frame.dimension().path(),
                        new double[] {strike.x(), strike.y(), strike.z()}, new double[] {hull.x(), hull.y(), hull.z()},
                        payload);
            }
        });
    }

    @Override
    public void onDamageOutcome(DamageOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        if (outcome.plan().isEmpty() || outcome.carriedTo().isEmpty()) {
            return;
        }
        if (pending.size() < MAX_PER_TICK) {
            pending.add(outcome);
        } else if (dropped < Long.MAX_VALUE) {
            dropped++;
        }
    }

    /**
     * Sends every punch-through committed since the last call. They are forgotten even when a send throws part-way,
     * so the next tick never sends one again.
     */
    public void tick() {
        try {
            for (DamageOutcome outcome : pending) {
                publish(outcome);
            }
        } finally {
            pending.clear();
        }
    }

    /** @return how many punch-throughs were handed to the wire */
    public long sent() {
        return sent;
    }

    /** @return how many were not sent because a tick already held {@link #MAX_PER_TICK} */
    public long dropped() {
        return dropped;
    }

    private void publish(DamageOutcome outcome) {
        ShipKey ship = outcome.queued().request().ship().ship();
        Optional<Long> engineId = port.engineIdFor(ship);
        if (engineId.isEmpty()) {
            return;
        }
        Optional<PunchThroughPacket.Payload> payload = payloadFor(outcome, engineId.get());
        if (payload.isEmpty()) {
            return;
        }
        Optional<ShipFrame> frame = port.frameOf(ship);
        if (frame.isEmpty()) {
            return;
        }
        port.send(frame.get(), frame.get().toWorld(outcome.queued().localImpact()),
                frame.get().toWorld(outcome.carriedTo().orElseThrow()), payload.get());
        if (sent < Long.MAX_VALUE) {
            sent++;
        }
    }

    /**
     * The wire form of one committed outcome, or empty when it is not a punch-through: not committed, not carried,
     * not a torpedo or a missile, or nothing left at the hull.
     *
     * @param outcome the committed outcome
     * @param engineId the id the struck ship's clients know her by
     * @return the payload
     */
    public static Optional<PunchThroughPacket.Payload> payloadFor(DamageOutcome outcome, long engineId) {
        Objects.requireNonNull(outcome, "outcome");
        Optional<DamagePlan> plan = outcome.plan();
        Optional<ModelPoint> hull = outcome.carriedTo();
        ShieldHitSource source = outcome.queued().request().shieldSource();
        if (plan.isEmpty() || hull.isEmpty()
                || (source != ShieldHitSource.TORPEDO && source != ShieldHitSource.MISSILE)) {
            return Optional.empty();
        }
        // What is left after the shield, her polarization and any breach field: residual already excludes all three.
        EnergyAccount energy = plan.get().energy();
        if (energy.incoming() <= 0 || energy.residual() <= 0) {
            return Optional.empty();
        }
        float share = (float) Math.min(1.0, energy.residual() / (double) energy.incoming());
        ModelPoint strike = outcome.queued().localImpact();
        ModelPoint at = hull.get();
        return Optional.of(new PunchThroughPacket.Payload(engineId, strike.x(), strike.y(), strike.z(),
                at.x(), at.y(), at.z(), share, source.wireId() & 0xFF, outcome.queued().id()));
    }
}
