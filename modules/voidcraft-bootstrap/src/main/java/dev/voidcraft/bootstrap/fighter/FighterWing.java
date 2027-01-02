package dev.voidcraft.bootstrap.fighter;

import dev.voidcraft.adapter.fabric.fighter.FighterNetworking;
import dev.voidcraft.adapter.fabric.seat.SeatService;
import dev.voidcraft.contract.fighter.FighterControls;
import dev.voidcraft.contract.fighter.FighterScene;
import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.domain.fighter.FighterArena;
import dev.voidcraft.domain.fighter.HullTracker;
import dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The fighter flight model at work on a real hull: one enrolled Halcyon, one pilot, one arena (ADR-0196).
 *
 * <p>A ship is flown by this only between {@link #enrol} and {@link #release}, and only the {@code halcyon-fighter}
 * scenario enrols one. For every other ship {@link #impulse} is empty, so the shared thrust model, its limits and its
 * numbers are exactly what they were. The enrolled ship's own Helm is kept centred with every assist off, so her
 * engines add nothing of their own.
 *
 * <p>Server thread only.
 */
public final class FighterWing {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/fighter");
    private static final SeatCommand NEUTRAL = new SeatCommand.FlightStick(SeatCommand.Stick.CENTRED, false, false,
            false);
    /** A pilot whose client has said nothing for this long is flying with the controls let go. */
    private static final int SILENT_TICKS = 10;
    private static final int LOG_PERIOD = 100;

    private final boolean verbose = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
    private Flight flight;

    private static final class Flight {
        final ShipKey ship;
        final UUID pilot;
        final BlockPos chair;
        final FighterArena arena;
        final HullTracker tracker = new HullTracker();
        final List<FighterArena.Shot> shots = new ArrayList<>();
        FighterControls controls;
        int silent;
        boolean flying;
        ExternalWrench impulse;
        double worstMiss;
        double worstTurn;

        Flight(ShipKey ship, UUID pilot, BlockPos chair, FighterArena arena) {
            this.ship = ship;
            this.pilot = pilot;
            this.chair = chair;
            this.arena = arena;
        }
    }

    /**
     * Gives a ship the fighter flight model.
     *
     * @param ship the ship
     * @param pilot the only player who may fly her
     * @param chair her Conn seat, in her shipyard
     * @param hull her frame and velocity now
     * @param style the style she starts in
     */
    public void enrol(ShipKey ship, UUID pilot, BlockCell chair, ShipKinematics hull, FighterStyle style) {
        WorldPoint at = hull.frame().toWorld(hull.mass().centreOfMassInModel());
        flight = new Flight(ship, pilot, new BlockPos(chair.x(), chair.y(), chair.z()),
                new FighterArena(at, hull.frame().rotation(), System.nanoTime()));
        flight.arena.style(style);
        LOG.info("{} flies as a fighter for {}", ship, pilot);
    }

    /** Gives a ship back to the shared flight model. Does nothing for a ship that is not enrolled. */
    public void release(MinecraftServer server, ShipKey ship) {
        Flight was = flight;
        if (was == null || !was.ship.equals(ship)) {
            return;
        }
        flight = null;
        ServerPlayer pilot = server.getPlayerList().getPlayer(was.pilot);
        if (pilot != null) {
            FighterNetworking.send(pilot, Optional.empty());
        }
        LOG.info("{} no longer flies as a fighter", ship);
    }

    /** @return the enrolled ship's pilot, while on the server */
    public Optional<ServerPlayer> pilot(MinecraftServer server) {
        return Optional.ofNullable(flight).map(f -> server.getPlayerList().getPlayer(f.pilot));
    }

    /** Forgets everything, when the server stops. */
    public void clear() {
        flight = null;
    }

    /** @return the arena being flown, for the scenario's status line */
    public Optional<FighterArena> arena() {
        return Optional.ofNullable(flight).map(f -> f.arena);
    }

    /** @return whether the pilot is in the seat and flying */
    public boolean flying() {
        return flight != null && flight.flying;
    }

    /** One client tick from a player; ignored unless they are the pilot, in the seat. */
    public void receive(ServerPlayer player, FighterControls controls) {
        Flight f = flight;
        if (f == null || !f.flying || !player.getUUID().equals(f.pilot)) {
            return;
        }
        f.controls = controls;
        f.silent = 0;
        controls.activity().ifPresent(f.arena::activity);
        if (f.shots.size() < 4) {
            controls.shot().ifPresent(way -> f.shots.add(new FighterArena.Shot(controls.viewTick(), way)));
        }
    }

    /** Puts the pilot in her seat. @return whether they sit in it now */
    public boolean seat(ServerPlayer player) {
        Flight f = flight;
        return f != null && SeatService.sit(player, player.serverLevel(), f.chair);
    }

    /**
     * One simulation tick, before the actuator frames are published.
     *
     * @param online the pilot, while on the server ({@link #pilot})
     * @param directory the ships
     * @param state where they are
     * @param now the simulation tick
     */
    public void tick(Optional<ServerPlayer> online, ShipDirectory directory, ShipStatePort state, TickStamp now) {
        Flight f = flight;
        if (f == null) {
            return;
        }
        f.impulse = null;
        Optional<ShipHandle> handle = directory.resolve(f.ship).value();
        Optional<ShipKinematics> seen = handle.flatMap(h -> state.kinematicsOf(h).value());
        ServerPlayer pilot = online.orElse(null);
        boolean seated = pilot != null && seen.isPresent() && sits(pilot, f);
        if (seated != f.flying) {
            f.flying = seated;
            f.controls = null;
            f.shots.clear();
            f.tracker.reset();
            if (!seated && pilot != null) {
                FighterNetworking.send(pilot, Optional.empty());
            }
        }
        if (seen.isEmpty()) {
            return;
        }
        ShipKinematics hull = seen.orElseThrow();
        f.tracker.observe(hull, f.arena.craft());
        List<FighterEvent> events = List.of();
        if (seated) {
            SeatService.handle(pilot, NEUTRAL);
            events = fly(f, hull, now);
        } else {
            f.arena.craft().fly(FighterInput.stop(f.arena.craft().attitude()), 0.05);
        }
        Wrench impulse = f.tracker.follow(hull, f.arena.craft());
        f.impulse = new ExternalWrench(handle.orElseThrow(), now, impulse);
        if (seated) {
            FighterNetworking.send(pilot, Optional.of(scene(f, pilot, hull, now, events)));
        }
        report(f, now);
    }

    private static boolean sits(ServerPlayer pilot, Flight f) {
        return SeatService.chairOf(pilot).filter(chair -> chair.getBlockPos().equals(f.chair)).isPresent();
    }

    private static List<FighterEvent> fly(Flight f, ShipKinematics hull, TickStamp now) {
        FighterInput input = FighterInput.stop(f.arena.craft().attitude());
        if (f.controls != null && f.silent++ < SILENT_TICKS) {
            f.arena.style(f.controls.style());
            input = f.controls.input();
        }
        List<FighterEvent> events = f.arena.tick(now.tick(),
                hull.frame().toWorld(hull.mass().centreOfMassInModel()), hull.linearVelocityMetresPerSecond(),
                hull.frame().rotation(), input, f.shots);
        f.shots.clear();
        return events;
    }

    private static FighterScene scene(Flight f, ServerPlayer pilot, ShipKinematics hull, TickStamp now,
            List<FighterEvent> events) {
        FighterArena a = f.arena;
        List<FighterScene.Drone> drones = a.drones().stream().map(d -> new FighterScene.Drone(d.id(), d.kind(), d.at(),
                d.craft().velocity(), d.craft().attitude(), d.health(), d.craft().boosting())).toList();
        return new FighterScene(now.tick(), a.middle(), hull.frame().toWorld(hull.mass().centreOfMassInModel()),
                a.craft().velocity(), a.craft().attitude(), a.style(), a.activity(), a.craft().energy(),
                a.craft().locked(), a.guns().heat(), a.guns().jammed(), a.shield(), a.hull(), a.safe(), a.outside(),
                new FighterScene.Score(a.kills(), a.deaths(), a.fired(), a.hits(), a.wave(), a.nextRing(),
                        a.lapTicks(), a.bestLap()), drones, events);
    }

    /** Every few seconds, with bridge diagnostics on, how closely the hull kept to her flight. */
    private void report(Flight f, TickStamp now) {
        f.worstMiss = Math.max(f.worstMiss, f.tracker.missed());
        f.worstTurn = Math.max(f.worstTurn, f.tracker.turnedOff());
        if (now.tick() % LOG_PERIOD != 0) {
            return;
        }
        if (verbose && f.flying) {
            FighterArena a = f.arena;
            LOG.info("FIGHTER tick={} style={} activity={} speed={} energy={} missed={} m/s turnedOff={} deg kills={}"
                    + " deaths={} fired={} hits={}", now.tick(), a.style(), a.activity(),
                    Math.round(a.craft().speed()), Math.round(a.craft().energy()),
                    Math.round(f.worstMiss * 100) / 100.0, Math.round(Math.toDegrees(f.worstTurn) * 10) / 10.0,
                    a.kills(), a.deaths(), a.fired(), a.hits());
        }
        f.worstMiss = 0;
        f.worstTurn = 0;
    }

    /** @return this tick's impulse for the enrolled ship; empty for every other ship, always */
    public Optional<ExternalWrench> impulse(ShipHandle ship, TickStamp now) {
        Flight f = flight;
        return f == null || f.impulse == null ? Optional.empty()
                : Optional.of(f.impulse).filter(i -> i.freshFor(ship, now));
    }
}
