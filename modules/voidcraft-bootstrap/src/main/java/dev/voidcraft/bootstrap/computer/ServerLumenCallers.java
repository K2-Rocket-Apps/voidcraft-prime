package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.application.computer.ComputerConsoles;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.LumenCallers;
import dev.voidcraft.application.computer.ShipComputerSeats;
import dev.voidcraft.application.station.PhysicalStationHost;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.contract.computer.LumenConsole;
import dev.voidcraft.domain.computer.ShipComputers;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Resolves who is asking the ship computer, from server state alone (ADR-0136 D4, ADR-0141 D1 to D3).
 *
 * <p><b>The ship</b> is the one Valkyrien Skies says carries the player, never a seat they still hold aboard another
 * ship and never distance from a block; a player carried by nothing but seated at a console is on that console's
 * ship. Lumen is not part of Fleet Battle (ADR-0142): a ship a match owns, and a player who crews one wherever they
 * stand, resolve as {@link LumenCaller#inMatch}, and no computer seat is ever opened for them.
 *
 * <p><b>The seat</b> the computer reads and acts through is the ship's own computer seat ({@link ShipComputerSeats}),
 * opened by {@link #prepare}. The speaker's own console or chair aboard her, if any, is {@code own}: the computer may
 * act through it for the controls it holds, as their own key press. A ship with a computer but no Computer Station for
 * it to sit at (a single-seat runabout) has only the speaker's own seat. When the operator switches the shipboard reach
 * off ({@code link=false}), the computer serves only a speaker at a Computer Station or a console.
 *
 * <p><b>What it can reach</b> is its seat's role and claims, the speaker's own seat's, and every console nobody
 * attends, read with the same {@link ComputerConsoles} facts the claim handler decides on; a console a crew member
 * sits at and the Captain's claim are what it cannot reach, each said in words. Nothing here reads a packet.
 */
public final class ServerLumenCallers implements LumenCallers {

    private static final int MAX_REMEMBERED = 256;

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final StationGateway gateway;
    private final StationPermissions permissions;
    private final MatchSideRegistry matchSides;
    private final ShipComputers computers;
    private final ShipComputerSeats seats;
    private final BooleanSupplier anywhereAboard;
    private final Map<ShipKey, String> seatFailures = new LinkedHashMap<>();
    private final Map<ShipKey, String> names = new LinkedHashMap<>();

    /**
     * @param server the live server, to find an online player
     * @param ships the Valkyrien Skies adapter, for the ship carrying a player and her name
     * @param gateway the station protocol's application face
     * @param permissions the server's role table
     * @param matchSides which ships a match owns and who crews them
     * @param computers each ship's computer availability
     * @param seats each ship's own computer seat
     * @param anywhereAboard whether the operator lets a player use the computer from anywhere aboard
     */
    public ServerLumenCallers(MinecraftServer server, ReplicatedShips ships, StationGateway gateway,
            StationPermissions permissions, MatchSideRegistry matchSides, ShipComputers computers,
            ShipComputerSeats seats, BooleanSupplier anywhereAboard) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.matchSides = Objects.requireNonNull(matchSides, "matchSides");
        this.computers = Objects.requireNonNull(computers, "computers");
        this.seats = Objects.requireNonNull(seats, "seats");
        this.anywhereAboard = Objects.requireNonNull(anywhereAboard, "anywhereAboard");
    }

    @Override
    public void prepare(ActorKey actor, TickStamp tick) {
        Optional<ServerPlayer> player = player(actor);
        if (player.isEmpty()) {
            return;
        }
        Optional<StationDescriptor> physical = physicalStation(actor);
        Optional<ShipKey> ship = shipOf(player.get(), physical);
        if (ship.isEmpty() || inMatch(actor, ship)
                || !computers.statusOf(ship.get()).availability().operational()) {
            return;
        }
        if (!anywhereAboard.getAsBoolean() && physical.filter(at -> at.ship().equals(ship.get())).isEmpty()) {
            return;
        }
        ShipComputerSeats.Opened opened = seats.open(ship.get(), tick);
        if (opened.outcome() == ShipComputerSeats.Outcome.OPEN) {
            seatFailures.remove(ship.get());
        } else {
            remember(ship.get(), opened);
        }
    }

    @Override
    public LumenCaller resolve(ActorKey actor) {
        Optional<ServerPlayer> player = player(actor);
        if (player.isEmpty()) {
            return LumenCaller.notAboard(actor, "");
        }
        String name = player.get().getGameProfile().getName();
        Optional<StationDescriptor> physical = physicalStation(actor);
        Optional<ShipKey> carried = shipOf(player.get(), physical);
        if (inMatch(actor, carried)) {
            return LumenCaller.inMatch(actor, name, carried, carried.map(this::displayName).orElse(""));
        }
        if (carried.isEmpty()) {
            return LumenCaller.notAboard(actor, name);
        }
        ShipKey ship = carried.get();
        ComputerStatus status = computers.statusOf(ship);
        Optional<LumenCaller.Seat> own = physical.filter(at -> at.ship().equals(ship))
                .map(at -> seat(PhysicalStationHost.sessionKeyOf(actor), at, actor));
        Optional<ShipComputerSeats.Seat> computer = status.availability().operational() ? seats.seatOf(ship)
                : Optional.empty();
        String seatless = "";
        if (!anywhereAboard.getAsBoolean() && own.isEmpty()) {
            computer = Optional.empty();
            seatless = "This server lets the ship's computer work only for a crew member at a Computer Station or a"
                    + " console; the speaker is at neither.";
        } else if (computer.isEmpty() && own.isEmpty()) {
            seatless = seatFailures.getOrDefault(ship, "This ship has no Computer Station for her computer to work"
                    + " from, and the speaker sits at no console.");
        }
        Optional<LumenCaller.Seat> seat = computer.flatMap(held -> gateway.descriptor(held.station())
                .map(at -> seat(held.session(), at, held.actor())))
                .or(() -> own);
        Set<CommandDomain> reachable = EnumSet.noneOf(CommandDomain.class);
        own.ifPresent(held -> reachable.addAll(held.domains()));
        seat.ifPresent(held -> reachable.addAll(held.domains()));
        Map<CommandDomain, String> unreachable = new EnumMap<>(CommandDomain.class);
        if (computer.isPresent()) {
            reach(ship, computer.get().session(), reachable, unreachable);
        }
        return new LumenCaller(actor, name, Optional.of(ship), status, seat, own, reachable, unreachable,
                LumenCaller.computerIdOf(ship), displayName(ship), seatless);
    }

    @Override
    public List<LumenConsole> consoles(LumenCaller caller) {
        Optional<LumenCaller.Seat> seat = caller.seat().filter(held -> seats.ownsSession(held.session()));
        if (seat.isEmpty() || caller.ship().isEmpty()) {
            return List.of();
        }
        ShipKey ship = caller.ship().get();
        List<LumenConsole> rows = new ArrayList<>();
        for (ComputerConsoles.Console console : new ComputerConsoles(gateway).of(seat.get().session())) {
            if (rows.size() >= LumenConsole.MAX_CONSOLES) {
                break;
            }
            String word = switch (console.state()) {
                case FREE -> "FREE";
                case YOURS -> "COMPUTER";
                case CREWED -> "CREWED";
                case AUTOMATION -> "AUTOMATION";
                case CAPTAIN -> "CAPTAIN";
                case ANOTHER_COMPUTER -> "COMPUTER_STATION";
            };
            String holder = console.state() == ComputerConsoles.State.CREWED
                    ? crewAt(ship, seat.get().session(), console.domains()) : "";
            rows.add(new LumenConsole(console.role().path(), word, holder));
        }
        return List.copyOf(rows);
    }

    @Override
    public List<ActorKey> aboard(ShipKey ship) {
        List<ActorKey> crew = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ActorKey actor = ActorKeys.fromUuid(player.getUUID());
            Optional<ShipKey> on = shipOf(player, physicalStation(actor));
            if (on.filter(ship::equals).isPresent() && !inMatch(actor, on)) {
                crew.add(actor);
            }
        }
        return crew;
    }

    /**
     * The name a ship's crew reads for her: the engine's slug made into words, or her number when she has none.
     *
     * @param ship the ship
     * @return her name, never empty
     */
    String displayName(ShipKey ship) {
        String named = names.get(ship);
        if (named != null) {
            return named;
        }
        return ships.nameOf(ship).map(ServerLumenCallers::unprefixed).filter(slug -> !slug.isBlank())
                .map(ServerLumenCallers::words).orElse("Ship " + ship.value());
    }

    /**
     * Names a ship to her crew for this server run: the name a scenario or a spawn built her under (ADR-0141 D4).
     *
     * @param ship the ship
     * @param name her name, in words
     */
    public void name(ShipKey ship, String name) {
        String words = name == null ? "" : name.strip();
        if (words.isEmpty()) {
            return;
        }
        names.remove(ship);
        names.put(ship, words);
        if (names.size() > MAX_REMEMBERED) {
            names.remove(names.keySet().iterator().next());
        }
    }

    /** A slug Voidcraft's own builds give, without its bookkeeping: {@code voidcraft-spawn-1-endeavour}. */
    static String unprefixed(String slug) {
        return slug.replaceFirst("^voidcraft-(spawn|match|vessel|scenario)-[0-9a-z]*?-?[0-9]+-", "")
                .replaceFirst("^voidcraft-(spawn|match|vessel|scenario)-", "");
    }

    /** {@code uss-endeavour-2} reads "USS Endeavour 2". */
    static String words(String slug) {
        StringBuilder out = new StringBuilder();
        for (String word : slug.trim().split("[-_\\s]+")) {
            if (word.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            String lower = word.toLowerCase(Locale.ROOT);
            if (Set.of("uss", "iss", "hms", "ss", "ncc").contains(lower)) {
                out.append(lower.toUpperCase(Locale.ROOT));
            } else {
                out.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
            }
        }
        return out.length() == 0 ? slug : out.toString();
    }

    /** Adds what the computer's seat may take without displacing anybody, and says why it may not take the rest. */
    private void reach(ShipKey ship, SessionKey computer, Set<CommandDomain> reachable,
            Map<CommandDomain, String> unreachable) {
        for (ComputerConsoles.Console console : new ComputerConsoles(gateway).of(computer)) {
            String named = consoleName(console.role());
            String why = null;
            switch (console.state()) {
                case FREE, YOURS, AUTOMATION -> reachable.addAll(console.domains());
                case CREWED -> why = crewAt(ship, computer, console.domains()) + " is at the " + named
                        + " console, so the computer leaves those controls to them.";
                case CAPTAIN -> why = "The Captain has claimed the " + named + " controls from the command"
                        + " chair; the computer cannot use them until the Captain hands them back.";
                case ANOTHER_COMPUTER -> why = "A crew member at a Computer Station holds the " + named
                        + " controls.";
            }
            if (why != null) {
                for (CommandDomain domain : console.domains()) {
                    if (!reachable.contains(domain)) {
                        unreachable.putIfAbsent(domain, why);
                    }
                }
            }
        }
    }

    private String crewAt(ShipKey ship, SessionKey computer, Set<CommandDomain> domains) {
        for (StationSession attending : gateway.attending(ship, computer, domains)) {
            if (!gateway.yieldingSeat(attending.key())) {
                return player(attending.actor()).map(crew -> crew.getGameProfile().getName())
                        .orElse("A crew member");
            }
        }
        return "A crew member";
    }

    private static String consoleName(StationRole role) {
        return role.equals(StationRoles.DAMAGE_CONTROL) ? "Damage Control"
                : words(role.path());
    }

    private LumenCaller.Seat seat(SessionKey session, StationDescriptor station, ActorKey operator) {
        Set<CommandDomain> domains = EnumSet.noneOf(CommandDomain.class);
        domains.addAll(permissions.commandRoles().getOrDefault(station.role(), Set.of()));
        domains.addAll(gateway.claimsOf(session, station.ship()));
        return new LumenCaller.Seat(session, station.id(), station.role(), domains, operator);
    }

    /**
     * The console the player holds a session at, while they are within its reach. A console's session outlives the
     * player's walking away by its lease, and the ship's own seat skips the proximity check a key press passes: a
     * session they left must not keep them aboard, or make them a crew member at a console, for that long.
     */
    private Optional<StationDescriptor> physicalStation(ActorKey actor) {
        return gateway.stationOfSession(PhysicalStationHost.sessionKeyOf(actor)).flatMap(gateway::descriptor)
                .filter(station -> withinReach(actor, station));
    }

    private boolean withinReach(ActorKey actor, StationDescriptor station) {
        ShipResult<ShipHandle> handle = ships.directory().resolve(station.ship());
        if (!handle.isAvailable()) {
            return false;
        }
        ShipResult<ProximityVerdict> verdict = ships.proximity().evaluate(new ProximityQuery(actor,
                handle.orElseThrow(), station.cell(), StationPolicy.standard().proximityMetres()));
        return verdict.isAvailable() && verdict.orElseThrow() == ProximityVerdict.WITHIN;
    }

    /** The ship that carries the player; their own console's ship only when nothing carries them. */
    private Optional<ShipKey> shipOf(ServerPlayer player, Optional<StationDescriptor> physical) {
        return ships.shipCarrying(player).or(() -> physical.map(StationDescriptor::ship));
    }

    private void remember(ShipKey ship, ShipComputerSeats.Opened opened) {
        String why = switch (opened.outcome()) {
            case NO_STATION -> "This ship has no Computer Station for her computer to work from; a crew member at a"
                    + " console can still give orders through it.";
            case FULL -> "This server is running as many ship computers as it allows; try again shortly.";
            case REFUSED -> "The ship's computer could not take its seat at the Computer Station ("
                    + opened.fault().map(Enum::name).orElse("refused") + ").";
            default -> "The ship's computer is not available here right now.";
        };
        seatFailures.remove(ship);
        seatFailures.put(ship, why);
        if (seatFailures.size() > MAX_REMEMBERED) {
            seatFailures.remove(seatFailures.keySet().iterator().next());
        }
    }

    /**
     * Whether a Fleet Battle holds this player (ADR-0142): the ship carrying them is a match ship, or they crew one.
     * Either way Lumen is off for them, whoever's ship it is.
     */
    private boolean inMatch(ActorKey actor, Optional<ShipKey> carried) {
        return carried.flatMap(matchSides::sideOf).isPresent() || matchSides.crewShipOf(actor).isPresent();
    }

    private Optional<ServerPlayer> player(ActorKey actor) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (ActorKeys.fromUuid(player.getUUID()).equals(actor)) {
                return Optional.of(player);
            }
        }
        return Optional.empty();
    }
}
