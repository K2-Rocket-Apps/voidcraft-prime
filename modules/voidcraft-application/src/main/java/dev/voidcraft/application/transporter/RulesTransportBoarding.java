package dev.voidcraft.application.transporter;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.transporter.InteriorDisclosure;
import dev.voidcraft.domain.transporter.TransportBoarding;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransporterRules;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Who may board whom, by the server's rules and the match sides (ADR-0152 Amendment 9, plan section 11.1, D-12).
 * During a match the match rule applies, else the general one: OFF never, ON any ship that is not friendly,
 * OPPOSING_SIDES only a ship of another side. A room is known to boarders when it is exposed: open to space through a
 * breach, by the published compartment topology (plan section 10.4, rule 2), or when {@link InteriorDisclosure} holds
 * it for their side: a crew member of that side stood in it, a deep transporter scan reached it, or a recon beacon of
 * that side stands in it (rules 1 and 3, ADR-0155 D3). Every other room of a hostile ship stays unknown.
 *
 * <p>Even a known room is no boarder's landing when it is a reactor room the rules mark {@code no_transport}, or,
 * during a LIVE match, within 2 cells of one of her stations, where her crew are put back aboard when they respawn
 * (plan section 11.2, D-12, ADR-0152 Amendment 15).
 */
public final class RulesTransportBoarding implements TransportBoarding {

    private final Supplier<TransporterRules> rules;
    private final MatchSides sides;
    private final BooleanSupplier matchLive;
    private final Function<ShipKey, Optional<CompartmentPublishedView>> topology;
    private final InteriorDisclosure disclosure;
    private final Function<ShipKey, Optional<ShipHandle>> handles;
    private Function<ShipKey, java.util.List<BlockCell>> reactors = ship -> java.util.List.of();
    private Function<ShipKey, java.util.List<BlockCell>> stations = ship -> java.util.List.of();
    private final java.util.Map<ShipKey, ReactorRooms> reactorRooms = new java.util.HashMap<>();

    /** How close to one of her stations a boarder may not land during a LIVE match, cells (plan section 11.2). */
    public static final int SPAWN_CLEARANCE = 2;

    /**
     * @param rules the server's rules
     * @param sides the match sides
     * @param matchLive whether a match is LIVE now
     * @param topology each ship's published compartment topology
     */
    public RulesTransportBoarding(Supplier<TransporterRules> rules, MatchSides sides, BooleanSupplier matchLive,
            Function<ShipKey, Optional<CompartmentPublishedView>> topology) {
        this(rules, sides, matchLive, topology, null, ship -> Optional.empty());
    }

    /**
     * @param rules the server's rules
     * @param sides the match sides
     * @param matchLive whether a match is LIVE now
     * @param topology each ship's published compartment topology
     * @param disclosure which rooms each side knows, or null for exposure alone
     * @param handles each live ship's handle, with her epoch
     */
    public RulesTransportBoarding(Supplier<TransporterRules> rules, MatchSides sides, BooleanSupplier matchLive,
            Function<ShipKey, Optional<CompartmentPublishedView>> topology, InteriorDisclosure disclosure,
            Function<ShipKey, Optional<ShipHandle>> handles) {
        this.rules = Objects.requireNonNull(rules, "rules");
        this.sides = Objects.requireNonNull(sides, "sides");
        this.matchLive = Objects.requireNonNull(matchLive, "matchLive");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.disclosure = disclosure;
        this.handles = Objects.requireNonNull(handles, "handles");
    }

    /**
     * @param reactorCells each ship's reactor cores' cells, in her model space
     * @return this policy
     */
    public RulesTransportBoarding useReactors(Function<ShipKey, java.util.List<BlockCell>> reactorCells) {
        this.reactors = Objects.requireNonNull(reactorCells, "reactorCells");
        reactorRooms.clear();
        return this;
    }

    /**
     * @param stationCells each ship's station cells (her consoles and seats, where a match puts her crew back aboard)
     * @return this policy
     */
    public RulesTransportBoarding useStations(Function<ShipKey, java.util.List<BlockCell>> stationCells) {
        this.stations = Objects.requireNonNull(stationCells, "stationCells");
        return this;
    }

    @Override
    public Optional<TransportFaultCode> forbidden(ShipKey from, ShipKey to, BlockCell floor) {
        BlockCell feet = new BlockCell(floor.x(), floor.y() + 1, floor.z());
        if (rules.get().noTransportReactorRooms()) {
            Optional<CompartmentPublishedView> view = topology.apply(to);
            if (view.isPresent()) {
                Optional<CompartmentId> room = view.get().lookup().compartmentAt(feet);
                if (room.isPresent() && reactorRoomsOf(to, view.get()).contains(room.get())) {
                    return Optional.of(TransportFaultCode.NO_TRANSPORT_ROOM);
                }
            }
        }
        if (matchLive.getAsBoolean()) {
            for (BlockCell station : stations.apply(to)) {
                if (Math.abs(station.x() - feet.x()) <= SPAWN_CLEARANCE
                        && Math.abs(station.y() - feet.y()) <= SPAWN_CLEARANCE
                        && Math.abs(station.z() - feet.z()) <= SPAWN_CLEARANCE) {
                    return Optional.of(TransportFaultCode.PROTECTED_SPAWN);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * A ship's reactor rooms: a room any reactor core faces into. Kept for one version of her topology and one lookup,
     * because a version can be published twice with its rooms numbered differently (Issue #473).
     */
    private java.util.Set<CompartmentId> reactorRoomsOf(ShipKey ship, CompartmentPublishedView view) {
        ReactorRooms cached = reactorRooms.get(ship);
        if (cached != null && cached.version() == view.topologyVersion() && cached.lookup() == view.lookup()) {
            return cached.rooms();
        }
        java.util.Set<CompartmentId> rooms = new java.util.HashSet<>();
        int[][] sides = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (BlockCell reactor : reactors.apply(ship)) {
            for (int[] side : sides) {
                view.lookup().compartmentAt(new BlockCell(reactor.x() + side[0], reactor.y() + side[1],
                        reactor.z() + side[2])).ifPresent(rooms::add);
            }
        }
        java.util.Set<CompartmentId> kept = java.util.Set.copyOf(rooms);
        reactorRooms.put(ship, new ReactorRooms(view.topologyVersion(), view.lookup(), kept));
        return kept;
    }

    private record ReactorRooms(long version, CompartmentLookup lookup, java.util.Set<CompartmentId> rooms) {
    }

    /** @param ship a ship gone: nothing of her rooms is kept */
    public void forget(ShipKey ship) {
        reactorRooms.remove(ship);
    }

    @Override
    public boolean allows(ShipKey from, ShipKey to) {
        TransporterRules current = rules.get();
        TransporterRules.Boarding policy = matchLive.getAsBoolean() ? current.matchBoarding() : current.boarding();
        return switch (policy) {
            case OFF -> false;
            case ON -> true;
            case OPPOSING_SIDES -> {
                var fromSide = sides.sideOf(from);
                var toSide = sides.sideOf(to);
                yield fromSide.isPresent() && toSide.isPresent() && !fromSide.equals(toSide);
            }
        };
    }

    @Override
    public boolean disclosed(ShipKey from, ShipKey to, BlockCell floor) {
        Optional<CompartmentPublishedView> view = topology.apply(to);
        if (view.isEmpty()) {
            return false;
        }
        Optional<CompartmentId> room = view.get().lookup()
                .compartmentAt(new BlockCell(floor.x(), floor.y() + 1, floor.z()));
        if (room.isEmpty()) {
            return false;
        }
        CompartmentAggregates aggregates = view.get().compartments().get(room.get());
        if (aggregates != null && aggregates.breached()) {
            return true;
        }
        if (disclosure == null) {
            return false;
        }
        Optional<ShipHandle> handle = handles.apply(to);
        return handle.isPresent() && disclosure.disclosed(from, handle.get(), room.get());
    }
}
