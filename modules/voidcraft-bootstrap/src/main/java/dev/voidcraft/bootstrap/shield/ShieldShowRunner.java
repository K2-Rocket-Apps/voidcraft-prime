package dev.voidcraft.bootstrap.shield;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.adapter.fabric.weapon.FlakTurretBroadcast;
import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.devcommand.ShieldShow;
import dev.voidcraft.application.devcommand.ShieldShow.Cue;
import dev.voidcraft.application.devcommand.ShieldShow.CueKind;
import dev.voidcraft.application.devcommand.ShieldShow.Step;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays {@code /voidcraftdev shield show} on the server: each cue of a {@link ShieldShow} schedule sent as the very
 * packets a real hit sends, to the players a real hit reaches, and nothing else.
 *
 * <p><b>A picture only.</b> It reads the struck ship's frame, her Valkyrien Skies id and her committed shield bank
 * (field box and bubble colour), and writes nothing: no damage request, no shield charge, no power, no shield state,
 * and not the broadcast hook's memory of where a face was last struck. A hit is a {@link ShieldImpactPacket} built
 * by {@link ShieldImpactBroadcastHook#payloadFor} and sent through {@link ShieldImpactBroadcast} with the hook's own
 * {@link ShieldImpactBroadcastHook#viewerInterest}; a flak pellet is that and the pepper a real pellet sends through
 * {@link FlakTurretBroadcast#impact}; the fall and the return are what the hook sends for a collapse and a recovery
 * edge.
 *
 * <p>One show per ship: a second replaces the first. A show ends when its schedule does, when it is stopped, or
 * when its ship goes away (unloaded, deleted, or replaced by a later epoch), and is dropped if playing it throws. A
 * fall's return is owed until it is sent: a stop, a replacement or a failure sends it at once, so no client is left
 * drawing a dark, collapsed face. Nothing is persisted, and a server stopping drops every show.
 *
 * <p>Ticked from Fabric's end-of-tick event, which this registers once per process and which reaches only the
 * runner of the server that is ticking.
 */
public final class ShieldShowRunner {

    /** At and above this strength a hit is sent as {@code HEAVY}, below it {@code WEAK}. */
    static final double HEAVY_FROM = 0.5;

    /** The flak class the pepper is drawn for. */
    static final ComponentGrade FLAK_GRADE = ComponentGrade.STANDARD;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/shield-show");
    private static final AtomicBoolean HOOKED = new AtomicBoolean();
    private static volatile ShieldShowRunner live;

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final ShieldSystem shields;
    private final ShieldFeedbackTuning tuning = ShieldFeedbackTuning.defaults();
    private final Map<ShipKey, Show> shows = new LinkedHashMap<>();
    private long pepperSeed;

    private ShieldShowRunner(MinecraftServer server, ReplicatedShips ships, ShieldSystem shields) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    /**
     * The runner of a running server, made on first use.
     *
     * @param server the running server
     * @param ships frames and Valkyrien Skies ids
     * @param shields the committed shield banks, read only
     * @return its runner
     */
    public static ShieldShowRunner of(MinecraftServer server, ReplicatedShips ships, ShieldSystem shields) {
        hookOnce();
        ShieldShowRunner current = live;
        if (current == null || current.server != server) {
            current = new ShieldShowRunner(server, ships, shields);
            live = current;
        }
        return current;
    }

    private static void hookOnce() {
        if (!HOOKED.compareAndSet(false, true)) {
            return;
        }
        ServerTickEvents.END_SERVER_TICK.register(ticking -> {
            ShieldShowRunner current = live;
            if (current != null && current.server == ticking) {
                current.tick();
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(stopping -> {
            ShieldShowRunner current = live;
            if (current != null && current.server == stopping) {
                current.shows.clear();
                live = null;
            }
        });
    }

    /**
     * Starts a show on a ship, replacing one already running there.
     *
     * @param ship the ship
     * @param steps what to show
     * @param energy how hard every hit is, or empty for each weapon's default
     * @param caller who asked
     * @return what was started
     */
    public String start(ShipHandle ship, List<Step> steps, OptionalDouble energy, ShieldShow.Caller caller) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(steps, "steps");
        Objects.requireNonNull(caller, "caller");
        if (target(ship).isEmpty()) {
            throw new DevCommandGatewayException("ship#" + ship.ship().value() + (ships.engineIdFor(ship.ship())
                    .isEmpty() ? " is not loaded" : " has no shield to show"));
        }
        boolean replaced = end(ship.ship());
        shows.put(ship.ship(), new Show(ship, new ShieldShow.Run(ShieldShow.schedule(steps, energy)), caller,
                energy));
        List<String> names = new ArrayList<>();
        for (Step step : steps) {
            names.add(step.word());
        }
        return "shield show on ship#" + ship.ship().value() + ": " + String.join(", ", names)
                + (steps.size() > 1 ? ", " + ShieldShow.SLOT_TICKS / 20 + " s apart" : "")
                + (energy.isPresent() ? String.format(Locale.ROOT, ", energy %.2f", energy.getAsDouble()) : "")
                + (replaced ? " (replaces the show running there)" : "")
                + "; a picture only, nothing on the server changes. 'shield show stop' ends it";
    }

    /**
     * Stops the show on one ship, or every show.
     *
     * @param ship the ship, or empty for all
     * @return what was stopped
     */
    public String stop(Optional<ShipHandle> ship) {
        Objects.requireNonNull(ship, "ship");
        if (ship.isPresent()) {
            return end(ship.get().ship()) ? "shield show on ship#" + ship.get().ship().value() + " stopped"
                    : "no shield show is running on ship#" + ship.get().ship().value();
        }
        int stopped = 0;
        for (ShipKey key : List.copyOf(shows.keySet())) {
            if (end(key)) {
                stopped++;
            }
        }
        return stopped == 0 ? "no shield show is running" : "stopped " + stopped + " shield show(s)";
    }

    /** Ends one ship's show, sending the return a fall it showed still owes; whether one was running. */
    private boolean end(ShipKey ship) {
        Show show = shows.remove(ship);
        if (show == null) {
            return false;
        }
        show.run.stop().ifPresent(owed -> target(show.ship).ifPresent(now -> play(show, now, owed)));
        return true;
    }

    /** Once a server tick. */
    void tick() {
        each(shows.values().iterator(), this::playOn, this::failed);
    }

    /**
     * Plays each running show for one tick, and removes those that are over. It runs inside the server's own tick, so a
     * show that throws is removed and handed to {@code failed}, once, and the tick goes on with the next: one broken
     * cue must not take the integrated server down, nor stop every other ship's show.
     *
     * @param running the running shows; a show is removed through it
     * @param playOn plays one show's tick; whether it goes on
     * @param failed told of a show that threw, after it has been removed
     */
    static <S> void each(Iterator<S> running, Predicate<S> playOn, BiConsumer<S, RuntimeException> failed) {
        while (running.hasNext()) {
            S show = running.next();
            boolean goesOn;
            try {
                goesOn = playOn.test(show);
            } catch (RuntimeException failure) {
                running.remove();
                try {
                    failed.accept(show, failure);
                } catch (RuntimeException again) {
                    LOG.error("shield show: could not wind up a show that failed", again);
                }
                continue;
            }
            if (!goesOn) {
                running.remove();
            }
        }
    }

    /** One show's tick; whether it goes on. */
    private boolean playOn(Show show) {
        Optional<Target> now = target(show.ship);
        if (now.isEmpty()) {
            // Gone: nothing to draw on, and a client that no longer has her draws nothing either.
            return false;
        }
        for (Cue cue : show.run.advance()) {
            play(show, now.get(), cue);
        }
        if (show.run.finished()) {
            show.run.stop().ifPresent(owed -> play(show, now.get(), owed));
            return false;
        }
        return true;
    }

    /**
     * A show that threw, already dropped: logged, its owed return sent so that no client is left with a dark face, and
     * its caller told. A fall whose packet went out before the throw is owed too, even where the schedule had already
     * moved past its return.
     */
    private void failed(Show show, RuntimeException failure) {
        LOG.error("shield show on ship#{} failed and was stopped", show.ship.ship().value(), failure);
        boolean owed = show.run.stop().isPresent() | show.fallen != null;
        if (owed) {
            target(show.ship).ifPresent(now -> play(show, now, new Cue(0, CueKind.RECOVERY, Step.RETURN, 0.0, 0)));
        }
        show.caller.announce("shield show on ship#" + show.ship.ship().value() + " stopped: it failed ("
                + failure.getClass().getSimpleName() + "); see the server log");
    }

    /** The struck ship as it is now: her handle still current, her VS id, frame and committed shield bank. */
    private record Target(long engineId, ShipFrame frame, ShieldBankSnapshot bank) {
    }

    private Optional<Target> target(ShipHandle ship) {
        var current = ships.directory().resolve(ship.ship());
        if (!current.isAvailable() || !current.orElseThrow().equals(ship)) {
            return Optional.empty();
        }
        Optional<Long> engineId = ships.engineIdFor(ship.ship());
        ShipResult<ShipFrame> frame = ships.state().frameOf(ship);
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        if (engineId.isEmpty() || !frame.isAvailable() || !bank.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(new Target(engineId.get(), frame.orElseThrow(), bank.orElseThrow()));
    }

    private void play(Show show, Target now, Cue cue) {
        switch (cue.kind()) {
            case ANNOUNCE -> announce(show, now, cue.step());
            case HIT -> hit(show, now, cue);
            case COLLAPSE -> {
                ShieldSurfaceAnchor anchor = anchorAt(now, show.region, show.aim);
                show.fallen = anchor;
                send(now, anchor, ShieldImpactBroadcastHook.payloadFor(now.engineId(), anchor,
                        ShieldImpactSeverity.COLLAPSE, true, ShieldPresentationTransition.IMPACT, now.bank().colour()));
            }
            case RECOVERY -> {
                ShieldSurfaceAnchor anchor = show.fallen != null ? show.fallen : anchorAt(now, show.region, show.aim);
                show.fallen = null;
                send(now, anchor, ShieldImpactBroadcastHook.payloadFor(now.engineId(), anchor,
                        ShieldImpactSeverity.NONE, false, ShieldPresentationTransition.RECOVERY,
                        now.bank().colour()));
            }
            default -> throw new IllegalStateException("unhandled cue " + cue.kind());
        }
    }

    /** A step starts: aim anew at the side facing the caller, and tell her which step it is. */
    private void announce(Show show, Target now, Step step) {
        if (step != Step.RETURN || show.fallen == null) {
            aim(show, now);
        }
        String what = switch (step) {
            case FALL -> "the shield's fall (collapse)";
            case RETURN -> "the shield's return (recovery)";
            default -> step.word() + String.format(Locale.ROOT, " (energy %.2f)", show.energyOf(step));
        };
        String face = step == Step.RETURN && show.fallen != null ? show.fallen.region().name() : show.region.name();
        show.caller.announce("shield show: " + what + " on " + face.toLowerCase(Locale.ROOT));
    }

    private void aim(Show show, Target now) {
        ModelPoint viewer;
        try {
            viewer = show.caller.dimension().equals(now.frame().dimension())
                    ? now.frame().toModel(show.caller.position())
                    : null;
        } catch (IllegalArgumentException notFinite) {
            viewer = null;
        }
        if (viewer == null) {
            // A caller in another dimension has no side; keep the last one, or the bow.
            if (show.region == null) {
                show.region = ShieldRegion.FORWARD;
                show.aim = ShieldShow.aimPoint(now.bank().geometry(), ShieldRegion.FORWARD,
                        now.bank().geometry().origin().plus(ShieldRegion.FORWARD.outwardAxis().scaled(1_000.0)));
            }
            return;
        }
        show.region = ShieldShow.facingRegion(now.bank().geometry(), viewer);
        show.aim = ShieldShow.aimPoint(now.bank().geometry(), show.region, viewer);
    }

    private void hit(Show show, Target now, Cue cue) {
        if (show.region == null) {
            aim(show, now);
        }
        ShieldHitSource source = cue.step().source();
        ModelPoint point = ShieldShow.pelletPoint(show.region, show.aim, cue.pellet());
        ShieldSurfaceAnchor anchor = anchorAt(now, show.region, point);
        int absorbed = ShieldShow.absorbedEnergyFor(cue.energy());
        ShieldImpactSeverity severity = cue.energy() >= HEAVY_FROM ? ShieldImpactSeverity.HEAVY
                : ShieldImpactSeverity.WEAK;
        send(now, anchor, ShieldImpactBroadcastHook.payloadFor(now.engineId(), anchor, severity, false,
                ShieldPresentationTransition.IMPACT, now.bank().colour(), source, absorbed));
        if (source == ShieldHitSource.FLAK) {
            pepper(now, anchor, absorbed);
        }
    }

    /** The pepper a real flak pellet's committed shield hit sends besides its impact. */
    private void pepper(Target now, ShieldSurfaceAnchor anchor, int absorbed) {
        int shellEnergy = ProjectileTuning.flak(FLAK_GRADE, 100).warhead().energy();
        float intensity = shellEnergy <= 0 ? 1f : (float) Math.max(0.0, Math.min(1.0, absorbed / (double) shellEnergy));
        FlakTurretPackets.Impact impact = new FlakTurretPackets.Impact(now.engineId(),
                FlakTurretPackets.IMPACT_SHIELD, FLAK_GRADE.ordinal(),
                anchor.point().x(), anchor.point().y(), anchor.point().z(),
                (float) anchor.outward().x(), (float) anchor.outward().y(), (float) anchor.outward().z(),
                anchor.region().ordinal(), now.bank().colour().wireId(), (float) anchor.rippleRadiusCapMetres(),
                (float) anchor.halfExtentU(), (float) anchor.halfExtentV(), intensity, ++pepperSeed);
        WorldPoint at = now.frame().toWorld(anchor.point());
        FlakTurretBroadcast.impact(server, now.frame().dimension().namespace(), now.frame().dimension().path(),
                at.x(), at.y(), at.z(), impact);
    }

    private ShieldSurfaceAnchor anchorAt(Target now, ShieldRegion region, ModelPoint point) {
        if (region == null || point == null) {
            return ShieldImpactSurface.faceCentre(now.bank().geometry(), ShieldRegion.FORWARD, tuning);
        }
        return ShieldImpactSurface.anchor(now.bank().geometry(), region, point, tuning);
    }

    /** To the players a real hit there reaches: near the point, or near the struck ship's field. */
    private void send(Target now, ShieldSurfaceAnchor anchor, ShieldImpactPacket.Payload payload) {
        WorldPoint world = now.frame().toWorld(anchor.point());
        ShieldImpactBroadcast.broadcast(server, now.frame().dimension().namespace(), now.frame().dimension().path(),
                world.x(), world.y(), world.z(), payload,
                ShieldImpactBroadcastHook.viewerInterest(now.bank().geometry(), now.frame()));
    }

    /** One ship's running show. */
    private static final class Show {
        final ShipHandle ship;
        final ShieldShow.Run run;
        final ShieldShow.Caller caller;
        final OptionalDouble energy;
        ShieldRegion region;
        ModelPoint aim;
        /** The anchor of a fall whose return has not been sent. */
        ShieldSurfaceAnchor fallen;

        Show(ShipHandle ship, ShieldShow.Run run, ShieldShow.Caller caller, OptionalDouble energy) {
            this.ship = ship;
            this.run = run;
            this.caller = caller;
            this.energy = energy;
        }

        double energyOf(Step step) {
            return Math.max(0.0, Math.min(1.0, energy.orElse(step.defaultEnergy())));
        }
    }
}
