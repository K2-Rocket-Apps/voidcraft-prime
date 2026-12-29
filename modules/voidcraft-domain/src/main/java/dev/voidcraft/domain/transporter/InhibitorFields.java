package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.transporter.InhibitorMode;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Every ship's transport inhibitors (plan section 5.8, ADR-0152 Amendment 15): their modes, their watts, and the rooms
 * each protects.
 *
 * <p><b>Rooms, never a sphere.</b> An inhibitor protects the compartment it is mounted in (the room its front face
 * looks into, else the first room beside it) and every compartment within its reach through the published topology's
 * connections: none for a LIGHT inhibitor, one for a STANDARD, two for a CAPITAL. The one predicate,
 * {@link #covers}, is what landing markers, the checks at ENERGIZE and at the commit, and personnel sensing all ask,
 * so a marker can never be green inside a protected room. A point in no compartment (open deck, exterior air) is
 * covered by nothing.
 *
 * <p><b>Modes.</b> {@link InhibitorMode#HOSTILE_ONLY} (the default, and every inhibitor with no extension) refuses
 * an installation of a ship not friendly to the inhibitor's own; {@link InhibitorMode#LOCKDOWN} refuses every
 * transport, the ship's own included; {@link InhibitorMode#OFF} draws nothing and refuses nothing. A mode is asked
 * for in P3 ({@link #request}) and written onto the component's extension in P8 ({@link #commit}), so it survives a
 * restart.
 *
 * <p><b>Bounded.</b> A ship's coverage is computed once per published topology (its version and its lookup, because a
 * version can be published twice with its rooms numbered differently, Issue #473) and inhibitor signature, by a
 * breadth-first walk of at most two connections from each inhibitor's room; a query is one compartment lookup and a
 * set probe per working inhibitor.
 */
@CalledOn(ThreadRole.GAME)
public final class InhibitorFields {

    private final ComponentRegistry components;
    private final TransporterSystem.PowerPort power;
    private Function<ShipKey, Optional<CompartmentPublishedView>> topology = ship -> Optional.empty();
    private BiConsumer<ShipKey, ComponentKey> offline = (ship, inhibitor) -> { };
    private final Map<ShipKey, Coverage> coverage = new HashMap<>();
    private final Map<ShipKey, Map<ComponentKey, InhibitorMode>> requested = new HashMap<>();
    private final Map<ShipKey, Map<ComponentKey, Boolean>> wasWorking = new HashMap<>();

    /**
     * @param components the component index
     * @param power the allocator's reserve and served views
     */
    InhibitorFields(ComponentRegistry components, TransporterSystem.PowerPort power) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
    }

    /**
     * @param topology each ship's published compartment topology
     */
    public void useTopology(Function<ShipKey, Optional<CompartmentPublishedView>> topology) {
        this.topology = Objects.requireNonNull(topology, "topology");
        coverage.clear();
    }

    /**
     * @param offline told when an inhibitor that is not OFF stops working (unserved, inoperative or destroyed), so its
     *     crew can be alerted
     */
    public void onOffline(BiConsumer<ShipKey, ComponentKey> offline) {
        this.offline = Objects.requireNonNull(offline, "offline");
    }

    /**
     * @param inhibitor an inhibitor's component
     * @return its mode: its extension's, {@link InhibitorMode#HOSTILE_ONLY} when it has none
     */
    public static InhibitorMode modeOf(ComponentRecord inhibitor) {
        return inhibitor.extension().filter(InhibitorExtension.class::isInstance)
                .map(extension -> ((InhibitorExtension) extension).mode()).orElse(InhibitorMode.HOSTILE_ONLY);
    }

    /**
     * P3: reserves each in-service inhibitor's watts unless it is OFF.
     *
     * @param ship the incarnation
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    void declareDemand(ShipHandle ship) {
        for (ComponentRecord inhibitor : components.byCapability(ship.ship(), TransporterTypes.INHIBITION)) {
            if (TransporterInstallations.inService(inhibitor) && modeOf(inhibitor) != InhibitorMode.OFF) {
                power.reserve(ship, inhibitor.key(), TransporterTypes.inhibitorWatts(inhibitor.grade()));
            }
        }
    }

    /**
     * @param ship the ship
     * @param inhibitor an inhibitor of hers
     * @return whether it is in service, not OFF, and was served its watts in the last solve
     */
    public boolean working(ShipKey ship, ComponentRecord inhibitor) {
        if (!TransporterInstallations.inService(inhibitor) || modeOf(inhibitor) == InhibitorMode.OFF) {
            return false;
        }
        OptionalDouble served = power.served(ship, inhibitor.key());
        return served.isPresent()
                && served.getAsDouble() >= TransporterTypes.inhibitorWatts(inhibitor.grade()) - 0.5;
    }

    /**
     * Whether a transport into or out of a point of a ship is refused by one of her inhibitors.
     *
     * @param ship the ship
     * @param at a point in her model space (a passenger's feet, a landing slot)
     * @param friendly whether the installation doing the transport is the ship's own or friendly to her
     * @return whether a working inhibitor covering the point refuses it
     */
    public boolean covers(ShipKey ship, ModelPoint at, boolean friendly) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(at, "at");
        return coveringInhibitor(ship, at, friendly).isPresent();
    }

    /**
     * @param ship the ship
     * @param at a point in her model space
     * @param friendly whether the transport is friendly to her
     * @return the first inhibitor (in key order) that refuses a transport at the point, if any
     */
    public Optional<ComponentRecord> coveringInhibitor(ShipKey ship, ModelPoint at, boolean friendly) {
        List<ComponentRecord> inhibitors = components.byCapability(ship, TransporterTypes.INHIBITION);
        if (inhibitors.isEmpty()) {
            return Optional.empty();
        }
        Coverage covered = coverageOf(ship, inhibitors);
        if (covered == null) {
            return Optional.empty();
        }
        Optional<CompartmentId> room = covered.view.lookup().compartmentAt(at.containingCell());
        if (room.isEmpty()) {
            return Optional.empty();
        }
        for (ComponentRecord inhibitor : inhibitors) {
            Set<CompartmentId> rooms = covered.rooms.get(inhibitor.key());
            if (rooms == null || !rooms.contains(room.get()) || !working(ship, inhibitor)) {
                continue;
            }
            InhibitorMode mode = modeOf(inhibitor);
            if (mode == InhibitorMode.LOCKDOWN || mode == InhibitorMode.HOSTILE_ONLY && !friendly) {
                return Optional.of(inhibitor);
            }
        }
        return Optional.empty();
    }

    /**
     * The mode of the field over one of a ship's rooms (plan section 5.8's wall ripple, ADR-0152 Amendment 18): the
     * strongest of the working inhibitors protecting it, LOCKDOWN over HOSTILE ONLY.
     *
     * @param ship the ship
     * @param room one of her rooms
     * @return the mode, empty when no working inhibitor holds the room or her topology is not published
     */
    public Optional<InhibitorMode> activeIn(ShipKey ship, CompartmentId room) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(room, "room");
        List<ComponentRecord> inhibitors = components.byCapability(ship, TransporterTypes.INHIBITION);
        if (inhibitors.isEmpty()) {
            return Optional.empty();
        }
        Coverage covered = coverageOf(ship, inhibitors);
        if (covered == null) {
            return Optional.empty();
        }
        Optional<InhibitorMode> strongest = Optional.empty();
        for (ComponentRecord inhibitor : inhibitors) {
            Set<CompartmentId> rooms = covered.rooms.get(inhibitor.key());
            InhibitorMode mode = modeOf(inhibitor);
            if (rooms == null || !rooms.contains(room) || mode == InhibitorMode.OFF || !working(ship, inhibitor)) {
                continue;
            }
            if (mode == InhibitorMode.LOCKDOWN) {
                return Optional.of(mode);
            }
            strongest = Optional.of(mode);
        }
        return strongest;
    }

    /**
     * @param ship the ship
     * @param inhibitor one of her inhibitors
     * @return the rooms it protects, empty when its room is not found or her topology is not published
     */
    public Set<CompartmentId> roomsOf(ShipKey ship, ComponentKey inhibitor) {
        Coverage covered = coverageOf(ship, components.byCapability(ship, TransporterTypes.INHIBITION));
        return covered == null ? Set.of() : covered.rooms.getOrDefault(inhibitor, Set.of());
    }

    /**
     * Asks for an inhibitor's mode; it is written in this tick's P8 {@link #commit}.
     *
     * @param ship the ship
     * @param inhibitor one of her inhibitors
     * @param mode the mode wanted
     * @return empty when asked, else why not
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> request(ShipKey ship, ComponentKey inhibitor, InhibitorMode mode) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(inhibitor, "inhibitor");
        Objects.requireNonNull(mode, "mode");
        ComponentResult<ComponentRecord> record = components.get(inhibitor, ship);
        if (!record.isAvailable() || !TransporterTypes.INHIBITOR.equals(record.orElseThrow().typeId())) {
            return Optional.of(TransportFaultCode.NO_INHIBITOR);
        }
        requested.computeIfAbsent(ship, key -> new LinkedHashMap<>()).put(inhibitor, mode);
        return Optional.empty();
    }

    /**
     * P8: writes each asked-for mode onto its inhibitor's extension.
     *
     * @param ship the ship
     * @param tick this tick
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(ShipKey ship, TickStamp tick) {
        Map<ComponentKey, InhibitorMode> asked = requested.remove(ship);
        if (asked == null) {
            return;
        }
        for (Map.Entry<ComponentKey, InhibitorMode> entry : asked.entrySet()) {
            ComponentResult<ComponentRecord> live = components.get(entry.getKey(), ship);
            if (!live.isAvailable() || modeOf(live.orElseThrow()) == entry.getValue()
                    && live.orElseThrow().extension().isPresent()) {
                continue;
            }
            ComponentRecord before = live.orElseThrow();
            components.update(before.key(), ship, before.revision(), before.health(), before.operatingState(),
                    Optional.of(new InhibitorExtension(entry.getValue())), ComponentCause.EXPLICIT_MUTATION, tick);
        }
    }

    /**
     * P6, after the solve: tells {@link #onOffline} about each inhibitor that is not OFF and stopped working since the
     * last step.
     *
     * @param ship the ship
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    void step(ShipKey ship) {
        List<ComponentRecord> inhibitors = components.byCapability(ship, TransporterTypes.INHIBITION);
        if (inhibitors.isEmpty()) {
            wasWorking.remove(ship);
            return;
        }
        Map<ComponentKey, Boolean> before = wasWorking.computeIfAbsent(ship, key -> new HashMap<>());
        Map<ComponentKey, Boolean> now = new HashMap<>();
        for (ComponentRecord inhibitor : inhibitors) {
            boolean working = working(ship, inhibitor);
            now.put(inhibitor.key(), working);
            if (!working && modeOf(inhibitor) != InhibitorMode.OFF
                    && Boolean.TRUE.equals(before.get(inhibitor.key()))) {
                offline.accept(ship, inhibitor.key());
            }
        }
        before.clear();
        before.putAll(now);
    }

    /**
     * Forgets a ship: her coverage, asked-for modes and working states.
     *
     * @param ship the ship
     */
    void forget(ShipKey ship) {
        coverage.remove(ship);
        requested.remove(ship);
        wasWorking.remove(ship);
    }

    private Coverage coverageOf(ShipKey ship, List<ComponentRecord> inhibitors) {
        Optional<CompartmentPublishedView> published = topology.apply(ship);
        if (published.isEmpty()) {
            coverage.remove(ship);
            return null;
        }
        CompartmentPublishedView view = published.get();
        List<Object> signature = new ArrayList<>();
        for (ComponentRecord inhibitor : inhibitors) {
            signature.add(inhibitor.key());
            signature.add(inhibitor.placement().cell());
            signature.add(inhibitor.grade());
        }
        Coverage cached = coverage.get(ship);
        if (cached != null && cached.version == view.topologyVersion() && cached.view.lookup() == view.lookup()
                && cached.signature.equals(signature)) {
            return cached;
        }
        Map<CompartmentId, List<CompartmentId>> adjacent = new HashMap<>();
        for (CompartmentConnection connection : view.connections().values()) {
            List<CompartmentId> ends = connection.endpoints();
            for (CompartmentId end : ends) {
                for (CompartmentId other : ends) {
                    if (!end.equals(other)) {
                        adjacent.computeIfAbsent(end, key -> new ArrayList<>()).add(other);
                    }
                }
            }
        }
        Map<ComponentKey, Set<CompartmentId>> rooms = new HashMap<>();
        for (ComponentRecord inhibitor : inhibitors) {
            Optional<CompartmentId> home = homeRoom(view, inhibitor);
            if (home.isEmpty()) {
                continue;
            }
            int reach = TransporterTypes.inhibitorReach(inhibitor.grade());
            Set<CompartmentId> reached = new HashSet<>();
            reached.add(home.get());
            Deque<CompartmentId> frontier = new ArrayDeque<>(List.of(home.get()));
            for (int hop = 0; hop < reach && !frontier.isEmpty(); hop++) {
                Deque<CompartmentId> next = new ArrayDeque<>();
                for (CompartmentId room : frontier) {
                    for (CompartmentId neighbour : adjacent.getOrDefault(room, List.of())) {
                        if (reached.add(neighbour)) {
                            next.add(neighbour);
                        }
                    }
                }
                frontier = next;
            }
            rooms.put(inhibitor.key(), Set.copyOf(reached));
        }
        Coverage fresh = new Coverage(view, view.topologyVersion(), List.copyOf(signature), Map.copyOf(rooms));
        coverage.put(ship, fresh);
        return fresh;
    }

    private static Optional<CompartmentId> homeRoom(CompartmentPublishedView view, ComponentRecord inhibitor) {
        BlockCell cell = inhibitor.placement().cell();
        ModelVector forward = inhibitor.placement().forward();
        List<BlockCell> probes = new ArrayList<>();
        probes.add(new BlockCell(cell.x() + (int) Math.round(forward.x()), cell.y() + (int) Math.round(forward.y()),
                cell.z() + (int) Math.round(forward.z())));
        int[][] sides = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
        for (int[] side : sides) {
            probes.add(new BlockCell(cell.x() + side[0], cell.y() + side[1], cell.z() + side[2]));
        }
        for (BlockCell probe : probes) {
            Optional<CompartmentId> room = view.lookup().compartmentAt(probe);
            if (room.isPresent()) {
                return room;
            }
        }
        return Optional.empty();
    }

    private record Coverage(CompartmentPublishedView view, long version, List<Object> signature,
            Map<ComponentKey, Set<CompartmentId>> rooms) {
    }
}
