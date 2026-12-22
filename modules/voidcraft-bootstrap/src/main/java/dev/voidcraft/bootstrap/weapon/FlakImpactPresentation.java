package dev.voidcraft.bootstrap.weapon;

import dev.voidcraft.adapter.fabric.weapon.FlakTurretBroadcast;
import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.projectile.FlakShotEvent;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;

/**
 * What a client needs to draw a flak hit where it landed (Issue #716, Stage 6): the pepper of flashes on a shield
 * face that absorbed it, and the sparks, ricochets and debris off a hull that took it.
 *
 * <p>Presentation only, and only ever from committed damage. A flak shell's burst submits its bounded requests to
 * the one damage engine with the shell's own cause reference; this listens to that engine's outcomes and, for an
 * outcome whose cause is a flak shell it saw leave a barrel, sends one {@link FlakTurretPackets.Impact}: a shield
 * hit at the anchor the shield system committed for it, a hull hit at the request's impact point, heavy or light by
 * how much of its energy the struck plating's armour spent. A request the engine refused, or a shell this server
 * never fired, draws nothing. Nothing here decides damage.
 *
 * <p>The shield anchor rides the shield system's own impact event, which is published while the engine resolves
 * the request and before its outcome is; both are held and matched at {@link #tick}, by ship, face and tick.
 */
public final class FlakImpactPresentation implements ProjectileEffectHook, ShieldFailureEffectHook,
        DamageOutcomeObserver {

    /** The most shells whose cause is remembered; the oldest is forgotten first. */
    static final int MAX_SHELLS = 1_024;
    /** The most outcomes held for one flush. */
    static final int MAX_PENDING = 256;
    /** The most shield events held for matching. */
    static final int MAX_SHIELD_EVENTS = 256;
    /** How many ticks apart a shield event and its outcome may be. */
    static final long MATCH_TICKS = 2;

    /** Where a hit is sent: the struck ship's frame and VS id, and the wire. */
    interface Port {
        Optional<Long> engineIdFor(ShipKey ship);

        Optional<ShipFrame> frameOf(ShipKey ship);

        void send(ShipFrame frame, WorldPoint at, FlakTurretPackets.Impact impact);
    }

    private record Shell(ComponentGrade grade, long seed) {
    }

    private final Port port;
    private final Map<String, Shell> shells = new LinkedHashMap<>();
    private final List<DamageOutcomeObserver.DamageOutcome> pending = new ArrayList<>();
    private final List<ShieldImpactEvent> shieldEvents = new ArrayList<>();
    private long sent;

    FlakImpactPresentation(Port port) {
        this.port = Objects.requireNonNull(port, "port");
    }

    /**
     * The production wiring: frames from Valkyrien Skies, packets to the players near the hit.
     *
     * @param server the running server
     * @param ships frames and VS ids
     * @return the presentation
     */
    public static FlakImpactPresentation live(MinecraftServer server, ReplicatedShips ships) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(ships, "ships");
        return new FlakImpactPresentation(new Port() {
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
            public void send(ShipFrame frame, WorldPoint at, FlakTurretPackets.Impact impact) {
                FlakTurretBroadcast.impact(server, frame.dimension().namespace(), frame.dimension().path(),
                        at.x(), at.y(), at.z(), impact);
            }
        });
    }

    @Override
    public void onFlakShot(FlakShotEvent event) {
        Objects.requireNonNull(event, "event");
        shells.put(ProjectileSystem.causeRef(event.key()), new Shell(event.grade(), event.key().value()));
        Iterator<String> oldest = shells.keySet().iterator();
        while (shells.size() > MAX_SHELLS && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
    }

    @Override
    public void onShieldFailure(ShieldFailureEvent event) {
        // A collapse or recovery edge is the shield's own presentation; the pepper is drawn from impacts.
    }

    @Override
    public void onShieldImpact(ShieldImpactEvent event) {
        Objects.requireNonNull(event, "event");
        if (shieldEvents.size() >= MAX_SHIELD_EVENTS) {
            shieldEvents.remove(0);
        }
        shieldEvents.add(event);
    }

    @Override
    public void onDamageOutcome(DamageOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        if (!shells.containsKey(outcome.queued().request().causeRef()) || outcome.plan().isEmpty()) {
            return;
        }
        if (pending.size() < MAX_PENDING) {
            pending.add(outcome);
        }
    }

    /** Sends every flak hit committed since the last call, then forgets shield events too old to match. */
    public void tick() {
        for (DamageOutcome outcome : pending) {
            publish(outcome);
        }
        pending.clear();
        long newest = newestShieldTick();
        shieldEvents.removeIf(event -> event.tick().tick() < newest - 10 * MATCH_TICKS);
    }

    /** @return how many hit packets were handed to the wire */
    public long sent() {
        return sent;
    }

    private long newestShieldTick() {
        long newest = Long.MIN_VALUE;
        for (ShieldImpactEvent event : shieldEvents) {
            newest = Math.max(newest, event.tick().tick());
        }
        return newest;
    }

    private void publish(DamageOutcome outcome) {
        DamageRequest request = outcome.queued().request();
        Shell shell = shells.get(request.causeRef());
        DamagePlan plan = outcome.plan().orElse(null);
        if (shell == null || plan == null) {
            return;
        }
        ShipKey ship = request.ship().ship();
        Optional<Long> engineId = port.engineIdFor(ship);
        Optional<ShipFrame> frame = port.frameOf(ship);
        if (engineId.isEmpty() || frame.isEmpty()) {
            return;
        }
        int shellEnergy = shellEnergyOf(shell.grade());
        EnergyAccount energy = plan.energy();
        Optional<ShieldImpactOutcome> shield = outcome.shield().filter(face -> face.absorbedEnergy() > 0);
        if (shield.isPresent()) {
            matchAnchor(ship, shield.get(), outcome.tick().tick()).ifPresent(event -> {
                FlakTurretPackets.Impact impact = shieldImpact(engineId.get(), shell.grade(), shell.seed(), event,
                        intensity(shield.get().absorbedEnergy(), shellEnergy));
                send(frame.get(), frame.get().toWorld(event.anchor().point()), impact);
            });
        }
        if (energy.residual() > 0 || !plan.integrityChanges().isEmpty()) {
            ModelPoint at = frame.get().toModel(request.impact());
            ModelVector back = backAlong(frame.get(), request);
            FlakTurretPackets.Impact impact = hullImpact(engineId.get(), shell.grade(), shell.seed(), at, back,
                    heavyArmour(energy), intensity(Math.max(energy.residual(), energy.incoming() - energy
                            .shieldAbsorbed()), shellEnergy));
            send(frame.get(), request.impact(), impact);
        }
    }

    private void send(ShipFrame frame, WorldPoint at, FlakTurretPackets.Impact impact) {
        port.send(frame, at, impact);
        if (sent < Long.MAX_VALUE) {
            sent++;
        }
    }

    private Optional<ShieldImpactEvent> matchAnchor(ShipKey ship, ShieldImpactOutcome face, long tick) {
        for (int i = shieldEvents.size() - 1; i >= 0; i--) {
            ShieldImpactEvent event = shieldEvents.get(i);
            if (event.ship().equals(ship) && event.region() == face.region()
                    && Math.abs(event.tick().tick() - tick) <= MATCH_TICKS) {
                shieldEvents.remove(i);
                return Optional.of(event);
            }
        }
        return Optional.empty();
    }

    /**
     * The direction a hull hit's sparks leave along: back the way the fragments came, in the struck ship's frame.
     */
    private static ModelVector backAlong(ShipFrame frame, DamageRequest request) {
        WorldVector incoming = request.incoming()
                .orElseGet(() -> request.impact().minus(request.blastCentre().orElse(request.origin())));
        ModelVector local = frame.toModel(incoming).scaled(-1.0);
        double length = local.length();
        return length > 1e-6 ? local.scaled(1.0 / length) : new ModelVector(0, 1, 0);
    }

    /**
     * Whether a hull hit read as heavy armour: the struck plating's armour spent at least as much of the hit as
     * its toughness did, so the fragments mostly glanced off rather than tore in.
     *
     * @param energy the committed plan's energy account
     * @return true for heavy armour
     */
    static boolean heavyArmour(EnergyAccount energy) {
        return energy.armorSpent() > 0 && energy.armorSpent() >= energy.toughnessSpent();
    }

    /**
     * A hit's share of a full shell's energy.
     *
     * @param energy the energy the hit carried
     * @param shellEnergy a full shell's
     * @return 0 to 1
     */
    static float intensity(int energy, int shellEnergy) {
        if (shellEnergy <= 0) {
            return 1f;
        }
        return (float) Math.max(0.0, Math.min(1.0, energy / (double) shellEnergy));
    }

    static int shellEnergyOf(ComponentGrade grade) {
        return ProjectileTuning.flak(grade, 100).warhead().energy();
    }

    static FlakTurretPackets.Impact shieldImpact(long engineId, ComponentGrade grade, long seed,
            ShieldImpactEvent event, float intensity) {
        ShieldSurfaceAnchor anchor = event.anchor();
        return new FlakTurretPackets.Impact(engineId, FlakTurretPackets.IMPACT_SHIELD, grade.ordinal(),
                anchor.point().x(), anchor.point().y(), anchor.point().z(),
                (float) anchor.outward().x(), (float) anchor.outward().y(), (float) anchor.outward().z(),
                anchor.region().ordinal(), event.colour().wireId(), (float) anchor.rippleRadiusCapMetres(),
                (float) anchor.halfExtentU(), (float) anchor.halfExtentV(), intensity, seed);
    }

    static FlakTurretPackets.Impact hullImpact(long engineId, ComponentGrade grade, long seed, ModelPoint at,
            ModelVector back, boolean heavy, float intensity) {
        return new FlakTurretPackets.Impact(engineId,
                heavy ? FlakTurretPackets.IMPACT_HULL_HEAVY : FlakTurretPackets.IMPACT_HULL_LIGHT, grade.ordinal(),
                at.x(), at.y(), at.z(), (float) back.x(), (float) back.y(), (float) back.z(),
                -1, 0, 0f, 0f, 0f, intensity, seed);
    }
}
