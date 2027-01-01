package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.FlakTuning;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #107: fires an installed weapon on a live server through the pipeline a crew member uses.
 *
 * <p><b>What this is not.</b> It is not a call into {@code LauncherSystem} or {@code WeaponSystem}.
 * A developer verb that reached the weapon system directly would prove the weapon system works and
 * prove nothing about the path a crew member's press travels, which is the path a live combat run
 * exists to exercise. So a {@code fire} does exactly what a Tactical console does, through the same
 * {@link StationGateway}:
 *
 * <ol>
 *   <li>seats the command's actor at a station bound on the firing ship whose role the shipped
 *       {@code StationPermissions} table lets issue weapon commands — a placed Tactical console, in
 *       practice — with {@link StationAccessMode#SERVER};
 *   <li>acquires that station's control lease, which an operator already holding it keeps;
 *   <li>submits a {@code launcher.request_launch} or {@code weapon.request_fire} envelope, which
 *       {@code StationCommandBus} runs through stages 0 to 3 now and stages 5 to 10 plus the shipped
 *       handler on the next tick's drain.
 * </ol>
 *
 * <p>The one check {@link StationAccessMode#SERVER} waives is stage 7's proximity query, because a
 * headless server has no body to measure. That is narrower than {@code helm}'s developer grant,
 * which replaces the station lease itself. The mount's own power, heat, ammunition, cooldown, arc,
 * and component state are the launcher's and weapon's to refuse, and they refuse here exactly as
 * they refuse a console; the damage a round does is authorised by the server's configured claims
 * against the station principal the handler mints, never by anything this class supplies.
 *
 * <p><b>Two differences from today's console, both on purpose.</b> The console aims every mount
 * along ship-local {@code +Z} and launches guided rounds with no target, so it cannot launch a
 * guided round at all and cannot fire a mount that faces any other way. This verb aims along the
 * mount's own authored {@code forward} and names the target ship, which is what the payload has
 * always carried; the console's gaps are its own defect rather than a property of the pipeline.
 *
 * <p><b>What a developer learns and when.</b> Submission answers now. Whether the command applied
 * is decided a tick later, so {@link #report} is fed that tick's drain by the composition root and
 * logs the outcome at {@code INFO} — including the handler's own refusal code — and then closes the
 * seat, so a developer seat never lingers holding a lease a crew member might want.
 */
@CalledOn(ThreadRole.GAME)
public final class DevStationCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-dev-commands");

    /**
     * The first transport session id a developer seat is opened under; each ship has her own above it.
     *
     * <p>Not the actor's own value, which is what a physical console keys its session on (ADR-0019
     * D9): opening a later incarnation of a player's own session id would close the seat they are
     * sitting in. One id per ship means one developer seat per ship at a time: a second command to the
     * same ship in the same tick opens the next incarnation of her seat and supersedes the first, whose
     * queued command the bus then reports as invalidated rather than silently dropping, while commands
     * to several ships in one tick (a scenario's convoy arming, confirming and engaging together) are
     * each applied. Clear of the automations' bands (the highest, the ship computers', starts at
     * {@code Long.MAX_VALUE - 2^25}) and of every player's.
     */
    static final long DEV_SESSION_BASE = Long.MAX_VALUE - (1L << 26);

    /** How many ships have developer seats of their own before two share one. */
    static final long DEV_SESSION_SLOTS = 1L << 24;

    /**
     * The transport session id a ship's developer seat is opened under.
     *
     * @param ship the ship the command is for
     * @return her seat's id; two ships whose keys agree modulo {@link #DEV_SESSION_SLOTS} share one
     */
    static long sessionIdOf(ShipKey ship) {
        return DEV_SESSION_BASE + Math.floorMod(ship.value(), DEV_SESSION_SLOTS);
    }

    /** How many fired commands awaiting their drain outcome are remembered. */
    static final int MAX_PENDING = 64;

    private final Map<SessionKey, Pending> pending = new LinkedHashMap<>();
    private final List<String> outcomes = new ArrayList<>();
    private long nextIncarnation = 1L;
    private long nextSequence = 1L;

    /**
     * One developer command whose drain outcome has not arrived yet.
     *
     * @param ship the firing ship
     * @param mount the mount fired
     * @param kind the command kind submitted
     * @param station the station seated at
     */
    private record Pending(ShipHandle ship, ComponentKey mount, StationCommandKind kind, StationDescriptor station) {
    }

    /**
     * Seats, leases, and submits one fire command.
     *
     * @param ctx the dev command context
     * @param ship the firing ship
     * @param actor the actor the seat is opened for
     * @param mount the launcher or weapon mount to fire
     * @param target the ship a guided round is launched at, if any
     * @return the submission-stage outcome
     * @throws DevCommandException with a named fault when the mount, station, seat, or lease is
     *     refused before anything reaches the command bus
     */
    public String fire(
            DevCommandContext ctx,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey mount,
            Optional<ShipHandle> target) {
        Objects.requireNonNull(ctx, "ctx");
        Optional<ModelVector> aim = target.flatMap(at -> flakRecord(ctx.registry(), ship, mount)
                .map(cannon -> flakLine(ctx, ship, cannon, at)));
        return fire(ctx.stationGateway(), ctx.registry(), ctx.stations(),
                ctx.stationProtocol().permissions(), ctx.tick(), ship, actor, mount, target, aim, false);
    }

    /**
     * Issue #716: a Capital flak cannon's Barrage through the same seat, lease and envelope a fire uses,
     * as the console's CAPITAL BARRAGE key sends it ({@code weapon.request_barrage}). With a target ship
     * the payload's line is the line from the cannon to that ship's centre; without one, the cannon's
     * facing. The weapon system refuses it exactly as it refuses the console's: off a capital flak
     * cannon, short of three shots of charge, too hot, cooling, or out of the Barrage's arc.
     *
     * @param ctx the dev command context
     * @param ship the firing ship
     * @param actor the actor the seat is opened for
     * @param mount the flak cannon
     * @param target the ship to aim at, if any
     * @return the submission-stage outcome
     * @throws DevCommandException when the mount is not a flak cannon or no station may fire it
     */
    public String barrage(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey mount,
            Optional<ShipHandle> target) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(target, "target");
        ComponentRecord cannon = flakRecord(ctx.registry(), ship, mount).orElseThrow(() -> new DevCommandException(
                "refused, NOT_A_FLAK_CANNON: component#" + mount.value() + " on ship#" + ship.ship().value()
                        + " is not a flak cannon"));
        Optional<ModelVector> aim = target.map(at -> flakLine(ctx, ship, cannon, at));
        return fire(ctx.stationGateway(), ctx.registry(), ctx.stations(),
                ctx.stationProtocol().permissions(), ctx.tick(), ship, actor, mount, target, aim, true);
    }

    /**
     * Issue #716: where a flak cannon would aim at a ship, read only: the line from the cannon to the
     * target's centre, its range, and how far it lies off the cannon's facing against the class's arc and
     * the Barrage's narrower one. Nothing is fired and nothing changes.
     *
     * @param ctx the dev command context
     * @param ship the ship the cannon is on
     * @param mount the flak cannon
     * @param target the ship to aim at
     * @return one line naming the answer
     * @throws DevCommandException when the mount is not a flak cannon or either ship has no frame
     */
    public String aim(DevCommandContext ctx, ShipHandle ship, ComponentKey mount, ShipHandle target) {
        Objects.requireNonNull(ctx, "ctx");
        ComponentRecord cannon = flakRecord(ctx.registry(), ship, mount).orElseThrow(() -> new DevCommandException(
                "refused, NOT_A_FLAK_CANNON: component#" + mount.value() + " on ship#" + ship.ship().value()
                        + " is not a flak cannon"));
        ModelVector line = flakLine(ctx, ship, cannon, target);
        ModelVector forward = cannon.placement().forward();
        double off = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0,
                line.dot(forward) / (line.length() * forward.length())))));
        double arc = WeaponTuning.forKind(WeaponKind.FLAK, cannon.grade()).arcToleranceMilliDegrees() / 1000.0;
        double barrageArc = arc - FlakTuning.BARRAGE_SPREAD_DEGREES * Math.hypot(1.0, 0.5);
        int fuse = (int) Math.min(Math.round(line.length()), FlakTuning.of(cannon.grade()).maxRangeMetres());
        return String.format(java.util.Locale.ROOT,
                "flak aim: component#%d (%s) on ship#%d at ship#%d: range %.1f m, %.1f deg off its facing"
                        + " (arc %.1f, Barrage %.1f): %s; fuse ~%d m",
                mount.value(), cannon.grade(), ship.ship().value(), target.ship().value(), line.length(), off, arc,
                barrageArc, off <= barrageArc ? "IN_ARC (Barrage too)" : off <= arc ? "IN_ARC (not for a Barrage)"
                        : "OUT_OF_ARC", fuse);
    }

    /** The flak cannon a component is, if it is one. */
    private static Optional<ComponentRecord> flakRecord(ComponentRegistry registry, ShipHandle ship,
            ComponentKey mount) {
        return registry.get(mount, ship.ship()).value()
                .filter(record -> record.extension().orElse(null) instanceof WeaponExtension extension
                        && extension.kind() == WeaponKind.FLAK);
    }

    /** The ship-local line from a cannon to a target ship's centre, both read from the Ship API this tick. */
    private static ModelVector flakLine(DevCommandContext ctx, ShipHandle ship, ComponentRecord cannon,
            ShipHandle target) {
        var own = ctx.shipState().frameOf(ship);
        var theirs = ctx.shipState().frameOf(target);
        if (!own.isAvailable() || !theirs.isAvailable()) {
            throw new DevCommandException("refused, NO_FRAME: ship#"
                    + (own.isAvailable() ? target : ship).ship().value()
                    + " has no frame this tick");
        }
        ShipFrame frame = own.orElseThrow();
        ModelPoint at = frame.toModel(theirs.orElseThrow().worldAnchor());
        ModelVector line = at.minus(cannon.placement().cell().centreInModel());
        if (!(line.length() > 0.5)) {
            throw new DevCommandException("refused, TARGET_IN_MOUNT: ship#" + target.ship().value()
                    + "'s centre is inside the cannon's own cell");
        }
        return line;
    }

    /**
     * {@link #fire(DevCommandContext, ShipHandle, ActorKey, ComponentKey, Optional)} against its
     * collaborators directly, so a composition that is not the dev suite's — Issue #31's cascade —
     * can fire through exactly the same seat, lease, and envelope.
     *
     * @param gateway the station boundary a console uses
     * @param registry the component registry the mount is looked up in
     * @param stations the station index the fire-control seat is chosen from
     * @param permissions the role table that decides which seats may fire
     * @param now the submitting tick
     * @param ship the firing ship
     * @param actor the actor the seat is opened for
     * @param mount the launcher or weapon mount to fire
     * @param target the ship a guided round is launched at, if any
     * @return the submission-stage outcome
     * @throws DevCommandException with a named fault when the mount or station is refused
     */
    public String fire(
            StationGateway gateway,
            ComponentRegistry registry,
            StationRegistry stations,
            StationPermissions permissions,
            TickStamp now,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey mount,
            Optional<ShipHandle> target) {
        return fire(gateway, registry, stations, permissions, now, ship, actor, mount, target, Optional.empty(), false);
    }

    private String fire(
            StationGateway gateway,
            ComponentRegistry registry,
            StationRegistry stations,
            StationPermissions permissions,
            TickStamp now,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey mount,
            Optional<ShipHandle> target,
            Optional<ModelVector> aim,
            boolean barrage) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(permissions, "permissions");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(mount, "mount");
        Objects.requireNonNull(target, "target");
        ComponentResult<ComponentRecord> found = registry.get(mount, ship.ship());
        if (!found.isAvailable()) {
            throw new DevCommandException("refused, MOUNT_NOT_FOUND: ship#" + ship.ship().value()
                    + " has no component#" + mount.value());
        }
        ComponentRecord record = found.orElseThrow();
        var capabilities = registry.capabilitiesOf(record);
        StationCommandKind kind;
        CommandPayload payload;
        if (capabilities.contains(LauncherTypes.LAUNCHER_CAPABILITY)) {
            kind = StationCommandKinds.LAUNCHER_REQUEST_LAUNCH;
            payload = new CommandPayload.LauncherFireRequestPayload(
                    target.map(handle -> new TargetRef(handle.ship())), record.placement().forward());
        } else if (capabilities.contains(WeaponTypes.WEAPON_MOUNT)) {
            // Issue #716: a flak cannon fired at a named ship is aimed at it, a Barrage is its own command.
            kind = barrage ? StationCommandKinds.WEAPON_REQUEST_BARRAGE : StationCommandKinds.WEAPON_REQUEST_FIRE;
            payload = new CommandPayload.WeaponFireRequestPayload(aim.map(line -> line.scaled(1.0 / line.length()))
                    .orElse(record.placement().forward()));
        } else {
            throw new DevCommandException("refused, NOT_A_WEAPON: component#" + mount.value()
                    + " is " + record.typeId() + ", which is neither a launcher nor a weapon mount");
        }
        return submit(gateway, stations, permissions, now, ship, actor, kind, mount, payload,
                "refused, NO_FIRE_CONTROL_STATION", "voidcraft:tactical_console",
                (barrage ? " (Barrage)" : "") + target.map(handle -> " at ship#" + handle.ship().value()).orElse("")
                        + aim.map(line -> String.format(java.util.Locale.ROOT,
                                ", aimed %.1f m along (%.2f, %.2f, %.2f)",
                                line.length(), line.x() / line.length(), line.y() / line.length(),
                                line.z() / line.length())).orElse(""));
    }

    /**
     * Commands one door through the Damage Control station path, from a server seat.
     *
     * <p>Issue #31's live run arms the Deck 6 blast door before the shot, exactly as its in-process
     * gate does through {@code DecompressionSystem.requestDoor} — here through the whole pipeline a
     * Damage Control console uses, so the shipped {@code AtmosphereDoorHandler} decides it.
     *
     * @param ctx the dev command context
     * @param ship the ship the door is on
     * @param actor the actor the seat is opened for
     * @param door the door component
     * @param command what to ask of it
     * @return the submission-stage outcome
     * @throws DevCommandException when no station on the ship may command doors
     */
    public String door(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey door, DoorControlCommand command) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(command, "command");
        return submit(ctx.stationGateway(), ctx.stations(), ctx.stationProtocol().permissions(), ctx.tick(),
                ship, actor, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR, door,
                new CommandPayload.DoorControlPayload(command),
                "refused, NO_DAMAGE_CONTROL_STATION", "voidcraft:damage_control_console", " (" + command + ")");
    }

    /**
     * Commands one tractor emitter's mode through the Tactical station path, from a server seat
     * (ADR-0072, following ADR-0055 D1/D2): the shipped {@code TractorModeHandler} decides it on the
     * next drain, and the engage itself is resolved in that tick's P7.
     *
     * @param ctx the dev command context
     * @param ship the ship the emitter is on
     * @param actor the actor the seat is opened for
     * @param emitter the emitter component
     * @param mode what to ask of it
     * @param aim how an engage finds its target
     * @return the submission-stage outcome
     * @throws DevCommandException when the component is not a tractor emitter or no station may command it
     */
    public String tractorMode(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey emitter,
            dev.voidcraft.model.tractor.TractorMode mode, dev.voidcraft.model.tractor.TractorAim aim) {
        Objects.requireNonNull(ctx, "ctx");
        requireEmitter(ctx.registry(), ship, emitter);
        return submit(ctx.stationGateway(), ctx.stations(), ctx.stationProtocol().permissions(), ctx.tick(),
                ship, actor, StationCommandKinds.TRACTOR_SET_MODE, emitter,
                new CommandPayload.TractorModePayload(mode, aim),
                "refused, NO_FIRE_CONTROL_STATION", "voidcraft:tactical_console", " (" + mode + " " + aim + ")");
    }

    /**
     * Commands one tractor emitter's strength through the Tactical station path, from a server seat.
     *
     * @param ctx the dev command context
     * @param ship the ship the emitter is on
     * @param actor the actor the seat is opened for
     * @param emitter the emitter component
     * @param permille 100..1000
     * @return the submission-stage outcome
     * @throws DevCommandException when the component is not a tractor emitter, the strength is out of
     *     range, or no station may command it
     */
    public String tractorStrength(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey emitter,
            int permille) {
        Objects.requireNonNull(ctx, "ctx");
        requireEmitter(ctx.registry(), ship, emitter);
        CommandPayload.TractorStrengthPayload payload;
        try {
            payload = new CommandPayload.TractorStrengthPayload(permille);
        } catch (IllegalArgumentException outOfRange) {
            throw new DevCommandException("refused, MALFORMED: " + outOfRange.getMessage());
        }
        return submit(ctx.stationGateway(), ctx.stations(), ctx.stationProtocol().permissions(), ctx.tick(),
                ship, actor, StationCommandKinds.TRACTOR_SET_STRENGTH, emitter, payload,
                "refused, NO_FIRE_CONTROL_STATION", "voidcraft:tactical_console", " (strength " + permille + ")");
    }

    /**
     * Sets one tractor emitter's tow length through the Tactical station path, from a server seat
     * (ADR-0081 D2). The server clamps it to the emitter class's standoff and range.
     *
     * @param ctx the dev command context
     * @param ship the ship the emitter is on
     * @param actor the actor the seat is opened for
     * @param emitter the emitter component
     * @param metres the length asked for
     * @return the submission-stage outcome
     * @throws DevCommandException when the component is not a tractor emitter, the length is not one a payload
     *     carries, or no station may command it
     */
    public String tractorLength(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey emitter,
            double metres) {
        Objects.requireNonNull(ctx, "ctx");
        requireEmitter(ctx.registry(), ship, emitter);
        CommandPayload.TractorLengthPayload payload;
        try {
            payload = new CommandPayload.TractorLengthPayload((int) Math.round(metres * 10.0));
        } catch (IllegalArgumentException outOfRange) {
            throw new DevCommandException("refused, MALFORMED: " + outOfRange.getMessage());
        }
        return submit(ctx.stationGateway(), ctx.stations(), ctx.stationProtocol().permissions(), ctx.tick(),
                ship, actor, StationCommandKinds.TRACTOR_SET_LENGTH, emitter, payload,
                "refused, NO_FIRE_CONTROL_STATION", "voidcraft:tactical_console",
                String.format(java.util.Locale.ROOT, " (tow length %.1f m)", metres));
    }

    /**
     * Asks for a planet transition (Issue #41, ADR-0170 D1) through the Helm station path, from a server seat: the
     * same {@code nav.planet_transition} a seated pilot presses, decided by the shipped handler and the planet runtime
     * on the next drain. Automation and any later navigation or warp system use exactly this path.
     *
     * @param ctx the dev command context
     * @param ship the ship asking
     * @param actor the actor the seat is opened for
     * @param payload what is asked
     * @return the submission-stage outcome
     * @throws DevCommandException when no station on the ship may issue navigation commands
     */
    public String planetTransition(DevCommandContext ctx, ShipHandle ship, ActorKey actor,
            CommandPayload.PlanetTransitionPayload payload) {
        Objects.requireNonNull(ctx, "ctx");
        return submit(ctx.stationGateway(), ctx.stations(), ctx.stationProtocol().permissions(), ctx.tick(),
                ship, actor, StationCommandKinds.NAV_PLANET_TRANSITION, null, payload,
                "refused, NO_HELM_STATION", "voidcraft:helm_console",
                " (" + payload.intent().word() + " " + payload.body().path() + ")");
    }

    /**
     * Gives a warp order (Issue #43, ADR-0171 D4) through the ship's own Helm or Engineering station from a server
     * seat: the same {@code warp.helm} or {@code warp.engineering} a seated crew presses, judged by the shipped handler
     * and the warp runtime on the next drain.
     *
     * @param ctx the dev command context
     * @param ship the ship
     * @param actor the actor the seat is opened for
     * @param kind {@code warp.helm}, {@code warp.engineering} or (ADR-0171 Amendment 5's emergency override)
     *     {@code warp.command}
     * @param payload the order: a {@code WarpPayload}, (ADR-0185) a {@code WarpFactorPayload}, or (ADR-0186) an
     *     {@code InterceptPayload} on {@code nav.intercept}, or (ADR-0187) a {@code SlipstreamPayload} or
     *     {@code SlipstreamCancelPayload} on {@code nav.slipstream}
     * @return the submission-stage outcome
     * @throws DevCommandException when no station on the ship may issue the kind's domain
     */
    public String warp(DevCommandContext ctx, ShipHandle ship, ActorKey actor, StationCommandKind kind,
            CommandPayload payload) {
        Objects.requireNonNull(ctx, "ctx");
        String order = payload instanceof CommandPayload.WarpPayload warp ? warp.intent().word()
                : payload instanceof CommandPayload.WarpFactorPayload factor ? "factor " + factor.factor()
                : payload instanceof CommandPayload.InterceptPayload intercept ? "intercept " + intercept.handle()
                : payload instanceof CommandPayload.SlipstreamPayload chase ? "slipstream " + chase.handle() + " "
                        + sideWord(chase.side())
                : payload instanceof CommandPayload.SlipstreamCancelPayload ? "slipstream cancel"
                : null;
        if (order == null) {
            throw new IllegalArgumentException("not a warp order: " + payload);
        }
        boolean engineering = kind.equals(StationCommandKinds.WARP_ENGINEERING);
        boolean captain = kind.equals(StationCommandKinds.WARP_COMMAND);
        return submit(ctx.stationGateway(), ctx.stations(), ctx.stationProtocol().permissions(), ctx.tick(),
                ship, actor, kind, null, payload, engineering ? "refused, NO_ENGINEERING_STATION"
                        : captain ? "refused, NO_CAPTAIN_STATION" : "refused, NO_HELM_STATION",
                engineering ? "voidcraft:engineering_console" : captain ? "voidcraft:captain_console"
                        : "voidcraft:helm_console",
                " (warp " + order + ")");
    }

    /**
     * @param side a chase's side, 0 to 2
     * @return the word the command takes for it
     */
    static String sideWord(int side) {
        return switch (side) {
            case CommandPayload.SlipstreamPayload.BEHIND -> "behind";
            case CommandPayload.SlipstreamPayload.ABOVE -> "above";
            default -> "below";
        };
    }

    private static void requireEmitter(ComponentRegistry registry, ShipHandle ship, ComponentKey emitter) {
        ComponentResult<ComponentRecord> found = registry.get(emitter, ship.ship());
        if (!found.isAvailable()) {
            throw new DevCommandException("refused, EMITTER_NOT_FOUND: ship#" + ship.ship().value()
                    + " has no component#" + emitter.value());
        }
        if (!dev.voidcraft.domain.tractor.TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            throw new DevCommandException("refused, NOT_A_TRACTOR_EMITTER: component#" + emitter.value()
                    + " is " + found.orElseThrow().typeId());
        }
    }

    /**
     * Seats, leases, and submits one envelope at the lowest-numbered station on the ship whose role
     * the role table lets issue {@code kind}'s domain.
     */
    private String submit(
            StationGateway gateway,
            StationRegistry stations,
            StationPermissions permissions,
            TickStamp now,
            ShipHandle ship,
            ActorKey actor,
            StationCommandKind kind,
            ComponentKey component,
            CommandPayload payload,
            String noStationFault,
            String stationBlock,
            String detail) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(permissions, "permissions");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(actor, "actor");
        StationDescriptor station = stations.stationsOf(ship.ship()).stream()
                .filter(candidate -> permissions.allows(candidate.role(), kind.domain()))
                .min(Comparator.comparingLong(candidate -> candidate.id().value()))
                .orElseThrow(() -> new DevCommandException(
                        noStationFault + ": ship#" + ship.ship().value()
                                + " has no bound station whose role may issue " + kind.domain()
                                + " commands; place a " + stationBlock + " on it"));
        // A seat whose command was invalidated rather than drained — its ship fenced, say — is
        // closed by the protocol and never reported; forget it rather than let it hold a slot.
        pending.keySet().removeIf(key -> gateway.stationOfSession(key).isEmpty());
        if (pending.size() >= MAX_PENDING) {
            throw new DevCommandException("refused, RATE_LIMITED: " + MAX_PENDING
                    + " developer station commands are still waiting for their drain");
        }

        SessionKey session = new SessionKey(sessionIdOf(ship.ship()), nextIncarnation++);
        StationResult<StationSession> opened = gateway.openSession(
                session, actor, ship, station.id(), StationAccessMode.SERVER, now);
        if (!opened.isAvailable()) {
            return "refused, " + opened.fault().orElseThrow().code()
                    + " (opening a server seat at " + station.id() + ")";
        }
        StationResult<ControlLease> lease = gateway.acquire(session, now);
        if (!lease.isAvailable()) {
            gateway.closeSession(session, now);
            return "refused, " + lease.fault().orElseThrow().code()
                    + " (taking the control lease of " + station.id() + "; an operator holding it keeps it)";
        }
        CommandAcknowledgement submitted = gateway.submit(
                new CommandEnvelope(session, nextSequence++, kind, ship, station.id(),
                        component == null ? CommandTarget.NONE : new CommandTarget.OnComponent(component), payload),
                now);
        if (submitted.status() != CommandStatus.ACCEPTED) {
            gateway.closeSession(session, now);
            return "refused, " + submitted.reason().map(Enum::name).orElse(submitted.status().name())
                    + " (at submission)";
        }
        pending.put(session, new Pending(ship, component, kind, station));
        return "ACCEPTED " + kind.id() + (component == null ? "" : " for component#" + component.value()) + " on ship#"
                + ship.ship().value() + " at " + station.id() + " (" + station.role() + ")" + detail
                + "; the command bus applies it on the next tick and logs the outcome";
    }

    /**
     * Logs what the drain decided for every developer fire command in it, then closes their seats.
     *
     * <p>Fed by the composition root with the same list {@code StationCommandDiagnostics} reads.
     *
     * <p>A seat at a Helm stands up as a pilot's does: the course keeper is offered its lease first, so an autopilot
     * order the command started (ADR-0181's INTERCEPT, engaged by an accepted orbit entry) flies on instead of ending
     * with the developer's seat (seen live: released {@code CONTROL_LOST} a second after it engaged).
     *
     * @param gateway the station boundary the seats were opened through
     * @param acknowledgements this tick's drain answers
     * @param tick the draining tick
     * @param keeping the course keeper a Helm seat's course is handed to before it closes
     */
    public void report(StationGateway gateway, List<CommandAcknowledgement> acknowledgements, TickStamp tick,
            dev.voidcraft.application.station.CourseKeeping keeping) {
        Objects.requireNonNull(keeping, "keeping");
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(acknowledgements, "acknowledgements");
        Objects.requireNonNull(tick, "tick");
        for (CommandAcknowledgement acknowledgement : acknowledgements) {
            Pending fired = pending.remove(acknowledgement.session());
            if (fired == null) {
                continue;
            }
            String outcome = "voidcraftdev station command: " + fired.kind().id()
                    + (fired.mount() == null ? "" : " for component#" + fired.mount().value())
                    + " on ship#" + fired.ship().ship().value()
                    + " was " + acknowledgement.status()
                    + acknowledgement.reason().map(code -> ", " + code.name()).orElse("")
                    + " by the station command pipeline on tick " + tick.tick()
                    + (acknowledgement.reason().filter(code -> code == StationFaultCode.LIFECYCLE_INVALIDATED)
                            .isPresent()
                            ? " (the ship's developer seat was reopened by a later developer command before"
                                    + " this one drained, or the ship was fenced)"
                            : "");
            outcomes.add(outcome);
            if (outcomes.size() > MAX_PENDING) {
                outcomes.remove(0);
            }
            LOGGER.info(outcome);
            if (fired.station().role().equals(dev.voidcraft.model.station.StationRoles.HELM)) {
                keeping.keep(acknowledgement.session(), tick);
            }
            gateway.closeSession(acknowledgement.session(), tick);
        }
    }

    /**
     * The most recent drain outcomes, oldest first. Bounded.
     *
     * @return the outcome lines
     */
    public List<String> outcomes() {
        return List.copyOf(outcomes);
    }

    /**
     * How many fired commands are still waiting for their drain.
     *
     * @return the count
     */
    public int pendingCount() {
        return pending.size();
    }
}
