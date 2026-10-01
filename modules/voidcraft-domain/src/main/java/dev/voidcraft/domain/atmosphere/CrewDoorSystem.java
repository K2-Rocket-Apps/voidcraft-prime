package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.atmosphere.InterlockVerdict;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Doors for people (Issue #279, ADR-0049 D8): an automatic door opens for a crew member who walks up to
 * it and closes behind them once they have gone, and a crew member's hand on a door works it.
 *
 * <p><b>The same door path.</b> Nothing here moves a door. A walk-up is
 * {@link DecompressionSystem#requestPresence}, a hand on a door is {@link DecompressionSystem#requestDoor},
 * the same P3 intake Damage Control's door key reaches through its station handler; the pressure interlock,
 * the motor's watts and a leaf with somebody standing in it are decided there, in P6, and committed in P8.
 * What this adds is the question the station path answers with a seat and a lease: that a player really is
 * at the door. The adapter says where each player's feet are in the ship's own frame, from the server's own
 * record of them; nothing a client says about a door is read. A door that opens the hull is not a crew
 * member's to open by hand or by walking up to it: that is an airlock's work (ADR-0049 D6).
 *
 * <p><b>Doorways.</b> A doorway is the face-connected cluster of door cells the compartment topology calls
 * one connection, at most {@value #DOORWAY_CELLS} of them. A crew member at any cell of it is at all of it,
 * so a two-high or two-wide doorway opens and closes as one.
 *
 * <p><b>Bounded.</b> A ship's doors are filed by 4-cell bucket once per incarnation, the first time
 * somebody is aboard her, and kept by component events after that. A crew member is checked against the
 * doors in the dozen or so buckets round their feet, and the only doors looked at with nobody near them are
 * the ones a crew member was near that may still need closing. So a ship nobody is aboard costs nothing a
 * tick, and a million-block hull with one crew member aboard costs the doors near that one crew member.
 *
 * <p><b>Policies.</b> A door on {@link DoorControlMode#AUTOMATIC} that is shut opens for anyone within
 * {@value #OPEN_RADIUS_METRES} m of its doorway, and any automatic door a crew member has come within
 * {@value #HOLD_RADIUS_METRES} m of shuts {@value #CLOSE_DELAY_TICKS} ticks after the last of them has
 * gone; its policy never changes. An automatic door nobody has come near keeps whatever position Damage
 * Control left it in, so a bulkhead set open-and-automatic to seal on a breach stays exactly that. A door
 * held open or held shut is left alone by people walking past. A hand on a door (right-click) takes its
 * doorway into manual: shut to held open, open to held shut; with sneak it puts a blast door back on
 * automatic.
 */
@CalledOn(ThreadRole.GAME)
public final class CrewDoorSystem implements ComponentListener, ShipLifecycleListener {

    /** How close to a doorway, horizontally from its nearest cell's centre, a crew member opens it. */
    public static final double OPEN_RADIUS_METRES = 2.0;

    /** How close a crew member keeps an open door open: a little wider, so a door does not chatter. */
    public static final double HOLD_RADIUS_METRES = 2.5;

    /** How long an automatic door stays open after the last crew member near it has gone. */
    public static final int CLOSE_DELAY_TICKS = 20;

    /** How often one door is asked again while it has not yet moved. */
    public static final int RETRY_TICKS = 5;

    /** How often a crew member waiting at a sealed door is told why again. */
    public static final int NOTICE_REPEAT_TICKS = 100;

    /** How far from a door cell's centre a crew member's chest may be to work it by hand. */
    public static final double REACH_METRES = 4.5;

    /** The most door cells one doorway is taken to have. */
    public static final int DOORWAY_CELLS = 16;

    /** Below this, the lower side of a sealed door is vacuum. */
    static final double VACUUM_PASCALS = 5_000.0;

    private static final int BUCKET_SHIFT = 2;

    /** How long past its close delay a door's last-near tick is kept. */
    private static final int HOLD_TICKS_SLACK = 40;

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /**
     * What a crew member is told about a door.
     */
    public enum NoticeKind {
        /** The pressure interlock holds it: vacuum on its lower side. The value is that side in kPa. */
        SEALED_VACUUM,
        /** The pressure interlock holds it: its sides differ. The value is the difference in kPa. */
        SEALED_PRESSURE,
        /** A hand on it: it will be held open. */
        HELD_OPEN,
        /** A hand on it: it will be held shut. */
        LOCKED,
        /** A hand on it with sneak: it runs on automatic. */
        AUTOMATIC,
        /** A hand on it with sneak, but only a blast door can run on automatic. */
        NOT_AUTOMATIC,
        /** Too far from the door to work it. */
        OUT_OF_REACH,
        /** The door path is busy this tick: its queue is full, or its topology is still publishing. */
        BUSY,
        /** The door or its ship is not there to answer. */
        UNAVAILABLE,
        /** The door opens the hull: that is an airlock's work. */
        OPENS_HULL
    }

    /**
     * One thing to tell one crew member.
     *
     * @param player who
     * @param kind what
     * @param kilopascals the pressure the notice names, or zero
     */
    public record Notice(UUID player, NoticeKind kind, double kilopascals) {

        public Notice {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(kind, "kind");
        }
    }

    /**
     * A crew member aboard a ship this tick.
     *
     * @param player who
     * @param feet where their feet are, in the ship's own frame
     */
    public record Crew(UUID player, ModelPoint feet) {

        public Crew {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(feet, "feet");
        }
    }

    private record DoorRef(ComponentKey key, BlockCell cell) {
    }

    /** One incarnation's doors, filed by bucket, and what this system is doing with them. */
    private static final class ShipDoors {
        private final Map<Long, List<DoorRef>> buckets = new HashMap<>();
        private final Map<ComponentKey, BlockCell> cells = new HashMap<>();
        private final Map<BlockCell, ComponentKey> byCell = new HashMap<>();
        /** Automatic doors that are open, kept by component events. */
        private final Set<ComponentKey> openAutomatic = new LinkedHashSet<>();
        /** Doors a crew member has been near that may still need closing behind them. */
        private final Set<ComponentKey> tended = new LinkedHashSet<>();
        private final Map<ComponentKey, Long> nearAt = new HashMap<>();
        private final Map<ComponentKey, Long> askedAt = new HashMap<>();
        private final Map<ComponentKey, Map<UUID, Long>> told = new HashMap<>();
    }

    private final ComponentRegistry registry;
    private final DecompressionSystem doors;
    private final Map<ShipKey, ShipDoors> ships = new HashMap<>();
    private int examined;

    /**
     * @param registry where doors live
     * @param doors the door path Damage Control's station handler reaches
     */
    public CrewDoorSystem(ComponentRegistry registry, DecompressionSystem doors) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.doors = Objects.requireNonNull(doors, "doors");
    }

    /**
     * P3: the crew aboard one ship this tick. Opens the automatic doors they are at, closes the automatic
     * doors nobody is at any more, and says why a door they are at will not open.
     *
     * @param ship the incarnation
     * @param crew who is aboard, with their feet in her frame; empty when nobody is
     * @param tick the tick
     * @return what to tell whom
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public List<Notice> observe(ShipHandle ship, List<Crew> crew, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(crew, "crew");
        Objects.requireNonNull(tick, "tick");
        examined = 0;
        ShipDoors state = crew.isEmpty() ? ships.get(ship.ship()) : doorsOf(ship.ship());
        if (state == null || crew.isEmpty() && state.tended.isEmpty()) {
            return List.of();
        }
        long now = tick.tick();
        List<Notice> notices = new ArrayList<>();
        for (Crew member : crew) {
            ModelPoint feet = member.feet();
            Set<ComponentKey> handled = new HashSet<>();
            int minX = bucket(Math.floor(feet.x() - HOLD_RADIUS_METRES));
            int maxX = bucket(Math.floor(feet.x() + HOLD_RADIUS_METRES));
            int minY = bucket(Math.floor(feet.y() - 1.5));
            int maxY = bucket(Math.floor(feet.y() + 2.5));
            int minZ = bucket(Math.floor(feet.z() - HOLD_RADIUS_METRES));
            int maxZ = bucket(Math.floor(feet.z() + HOLD_RADIUS_METRES));
            for (int bx = minX; bx <= maxX; bx++) {
                for (int by = minY; by <= maxY; by++) {
                    for (int bz = minZ; bz <= maxZ; bz++) {
                        List<DoorRef> refs = state.buckets.get(key(bx, by, bz));
                        if (refs == null) {
                            continue;
                        }
                        for (DoorRef ref : refs) {
                            examined++;
                            if (handled.contains(ref.key()) || reach(feet, ref.cell()) > HOLD_RADIUS_METRES) {
                                continue;
                            }
                            List<DoorRef> way = doorway(state, ref);
                            double reach = Double.POSITIVE_INFINITY;
                            for (DoorRef cell : way) {
                                handled.add(cell.key());
                                state.nearAt.put(cell.key(), now);
                                state.tended.add(cell.key());
                                reach = Math.min(reach, reach(feet, cell.cell()));
                            }
                            if (reach <= OPEN_RADIUS_METRES) {
                                arrive(ship, state, way, member.player(), now, tick, notices);
                            }
                        }
                    }
                }
            }
        }
        for (Iterator<ComponentKey> it = state.tended.iterator(); it.hasNext();) {
            ComponentKey door = it.next();
            examined++;
            long near = state.nearAt.getOrDefault(door, Long.MIN_VALUE / 2);
            if (now - near < CLOSE_DELAY_TICKS) {
                continue;
            }
            if (!state.openAutomatic.contains(door)) {
                // Shut, or taken into manual: nothing is left to close behind anybody.
                it.remove();
                continue;
            }
            if (now - state.askedAt.getOrDefault(door, Long.MIN_VALUE / 2) < RETRY_TICKS) {
                continue;
            }
            state.askedAt.put(door, now);
            doors.requestPresence(ship, door, false, tick);
        }
        state.nearAt.values().removeIf(at -> now - at > CLOSE_DELAY_TICKS + HOLD_TICKS_SLACK);
        state.askedAt.values().removeIf(at -> now - at > RETRY_TICKS);
        state.told.values().forEach(byPlayer -> byPlayer.values().removeIf(at -> now - at > NOTICE_REPEAT_TICKS));
        state.told.values().removeIf(Map::isEmpty);
        return notices;
    }

    /** A crew member at a doorway: ask each automatic, shut cell of it to open. */
    private void arrive(ShipHandle ship, ShipDoors state, List<DoorRef> way, UUID player, long now, TickStamp tick,
            List<Notice> notices) {
        ComponentKey doorway = way.get(0).key();
        for (DoorRef cell : way) {
            DoorExtension extension = extensionOf(ship.ship(), cell.key()).orElse(null);
            if (extension == null || extension.controlMode() != DoorControlMode.AUTOMATIC || extension.open()) {
                continue;
            }
            if (now - state.askedAt.getOrDefault(cell.key(), Long.MIN_VALUE / 2) < RETRY_TICKS) {
                continue;
            }
            state.askedAt.put(cell.key(), now);
            if (doors.opensHull(ship.ship(), cell.key())) {
                tell(state, doorway, now, new Notice(player, NoticeKind.OPENS_HULL, 0.0), notices);
                return;
            }
            DoorRequestResult result = doors.requestPresence(ship, cell.key(), true, tick);
            if (result.fault().filter(fault -> fault == DoorRequestFault.PRESSURE_INTERLOCK).isPresent()) {
                // One doorway is one connection, so every cell of it has the same answer.
                tell(state, doorway, now, sealed(player, doors.interlockOf(ship.ship(), cell.key())), notices);
                return;
            }
        }
    }

    /** Tells a crew member something about a doorway, once in every {@link #NOTICE_REPEAT_TICKS}. */
    private static void tell(ShipDoors state, ComponentKey doorway, long now, Notice notice, List<Notice> notices) {
        Map<UUID, Long> byPlayer = state.told.computeIfAbsent(doorway, key -> new HashMap<>());
        if (byPlayer.containsKey(notice.player())) {
            return;
        }
        byPlayer.put(notice.player(), now);
        notices.add(notice);
    }

    /**
     * A crew member's hand on a door (a right-click, served on the game thread in P3). The adapter says
     * where their feet are and which cell the block they touched stands in, both in the ship's own frame.
     * Every cell of the doorway is asked the same thing, so a two-high doorway does not open by half.
     *
     * @param ship the incarnation
     * @param player who
     * @param feet where their feet are, in her frame
     * @param cell the door's cell, in her frame
     * @param sneaking whether they asked for automatic rather than a toggle
     * @param tick the tick
     * @return what to tell them
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Notice use(ShipHandle ship, UUID player, ModelPoint feet, BlockCell cell, boolean sneaking, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(feet, "feet");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(tick, "tick");
        ShipDoors state = doorsOf(ship.ship());
        ComponentKey door = state.byCell.get(cell);
        if (door == null) {
            return new Notice(player, NoticeKind.UNAVAILABLE, 0.0);
        }
        if (distance(feet, cell) > REACH_METRES) {
            return new Notice(player, NoticeKind.OUT_OF_REACH, 0.0);
        }
        DoorExtension extension = extensionOf(ship.ship(), door).orElse(null);
        if (extension == null) {
            return new Notice(player, NoticeKind.UNAVAILABLE, 0.0);
        }
        if (doors.opensHull(ship.ship(), door)) {
            return new Notice(player, NoticeKind.OPENS_HULL, 0.0);
        }
        if (sneaking && extension.controlMode() == DoorControlMode.AUTOMATIC) {
            return new Notice(player, NoticeKind.AUTOMATIC, 0.0);
        }
        DoorControlCommand command = sneaking ? DoorControlCommand.AUTOMATIC
                : extension.open() ? DoorControlCommand.CLOSE : DoorControlCommand.OPEN;
        DoorRequestResult result = doors.requestDoor(ship, door, command, tick);
        if (!result.isAccepted()) {
            return switch (result.fault().orElseThrow()) {
                case PRESSURE_INTERLOCK -> sealed(player, doors.interlockOf(ship.ship(), door));
                case AUTOMATIC_REQUIRES_BULKHEAD -> new Notice(player, NoticeKind.NOT_AUTOMATIC, 0.0);
                case QUEUE_FULL, TOPOLOGY_UNAVAILABLE -> new Notice(player, NoticeKind.BUSY, 0.0);
                case SHIP_UNKNOWN, SHIP_NOT_ACTIVE, EPOCH_SUPERSEDED, COMPONENT_UNKNOWN, NOT_A_DOOR ->
                        new Notice(player, NoticeKind.UNAVAILABLE, 0.0);
            };
        }
        for (DoorRef other : doorway(state, new DoorRef(door, cell))) {
            if (!other.key().equals(door)) {
                // The same connection, so the same answer; one refused for a full queue waits for the
                // next hand.
                doors.requestDoor(ship, other.key(), command, tick);
            }
        }
        NoticeKind kind = switch (command) {
            case OPEN -> NoticeKind.HELD_OPEN;
            case CLOSE -> NoticeKind.LOCKED;
            case AUTOMATIC -> NoticeKind.AUTOMATIC;
        };
        return new Notice(player, kind, 0.0);
    }

    /** @return how many door entries the last {@link #observe} looked at: the bounded-cost figure */
    public int lastExamined() {
        return examined;
    }

    /**
     * @param ship the ship
     * @return how many of her automatic doors are open, as this system is keeping them
     */
    public int openAutomaticCount(ShipKey ship) {
        ShipDoors state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? 0 : state.openAutomatic.size();
    }

    private static Notice sealed(UUID player, PressureInterlock interlock) {
        if (interlock.verdict() == InterlockVerdict.NOT_EVALUATED) {
            return new Notice(player, NoticeKind.BUSY, 0.0);
        }
        return interlock.lowestPascals() < VACUUM_PASCALS
                ? new Notice(player, NoticeKind.SEALED_VACUUM, interlock.lowestPascals() / 1_000.0)
                : new Notice(player, NoticeKind.SEALED_PRESSURE, interlock.differentialPascals() / 1_000.0);
    }

    // ------------------------------------------------------------------ the index

    /**
     * The doorway a door cell stands in: the face-connected door cells round it, lowest key first, at most
     * {@link #DOORWAY_CELLS} of them.
     */
    private List<DoorRef> doorway(ShipDoors state, DoorRef start) {
        List<DoorRef> way = new ArrayList<>(4);
        Set<BlockCell> seen = new HashSet<>();
        ArrayDeque<BlockCell> frontier = new ArrayDeque<>();
        seen.add(start.cell());
        frontier.add(start.cell());
        while (!frontier.isEmpty() && way.size() < DOORWAY_CELLS) {
            BlockCell cell = frontier.poll();
            ComponentKey key = state.byCell.get(cell);
            if (key == null) {
                continue;
            }
            way.add(new DoorRef(key, cell));
            for (int[] face : FACES) {
                BlockCell next = new BlockCell(cell.x() + face[0], cell.y() + face[1], cell.z() + face[2]);
                if (state.byCell.containsKey(next) && seen.add(next)) {
                    frontier.add(next);
                }
            }
        }
        examined += way.size();
        way.sort(Comparator.comparingLong(ref -> ref.key().value()));
        return way;
    }

    private ShipDoors doorsOf(ShipKey ship) {
        ShipDoors state = ships.get(ship);
        if (state != null) {
            return state;
        }
        ShipDoors built = new ShipDoors();
        for (ComponentRecord record : registry.byCapability(ship, AtmosphereTypes.DOOR_CONTROLLABLE)) {
            file(built, record);
        }
        ships.put(ship, built);
        return built;
    }

    private void file(ShipDoors state, ComponentRecord record) {
        if (!AtmosphereTypes.DOOR.equals(record.typeId())) {
            return;
        }
        BlockCell cell = record.placement().cell();
        state.cells.put(record.key(), cell);
        state.byCell.put(cell, record.key());
        state.buckets.computeIfAbsent(key(bucket(cell.x()), bucket(cell.y()), bucket(cell.z())),
                k -> new ArrayList<>(2)).add(new DoorRef(record.key(), cell));
        keepOpenAutomatic(state, record);
    }

    private static void keepOpenAutomatic(ShipDoors state, ComponentRecord record) {
        if (record.extension().orElse(null) instanceof DoorExtension door
                && door.open() && door.controlMode() == DoorControlMode.AUTOMATIC) {
            state.openAutomatic.add(record.key());
        } else {
            state.openAutomatic.remove(record.key());
        }
    }

    private void unfile(ShipDoors state, ComponentKey key) {
        BlockCell cell = state.cells.remove(key);
        if (cell == null) {
            return;
        }
        state.byCell.remove(cell, key);
        long bucket = key(bucket(cell.x()), bucket(cell.y()), bucket(cell.z()));
        List<DoorRef> refs = state.buckets.get(bucket);
        if (refs != null) {
            refs.removeIf(ref -> ref.key().equals(key));
            if (refs.isEmpty()) {
                state.buckets.remove(bucket);
            }
        }
        state.openAutomatic.remove(key);
        state.tended.remove(key);
        state.nearAt.remove(key);
        state.askedAt.remove(key);
        state.told.remove(key);
    }

    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            forget(transferred.before().ship());
            forget(transferred.after().ship());
            return;
        }
        ShipDoors state = ships.get(event.ship());
        if (state == null) {
            // Not indexed yet: the index is built from the registry when first asked for.
            return;
        }
        if (event instanceof ComponentEvent.Registered registered) {
            file(state, registered.record());
        } else if (event instanceof ComponentEvent.Updated updated) {
            if (!AtmosphereTypes.DOOR.equals(updated.after().typeId())) {
                return;
            }
            if (!updated.before().placement().cell().equals(updated.after().placement().cell())) {
                unfile(state, updated.after().key());
                file(state, updated.after());
            } else {
                // A door that moved keeps who was near it: that is what holds it open, or closes it.
                keepOpenAutomatic(state, updated.after());
            }
        } else if (event instanceof ComponentEvent.Removed removed) {
            unfile(state, removed.record().key());
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() == ShipLifecycleState.DISCOVERED || transition.to() == ShipLifecycleState.RETIRED) {
            forget(transition.after().ship());
        }
    }

    private void forget(ShipKey ship) {
        ships.remove(ship);
    }

    private Optional<DoorExtension> extensionOf(ShipKey ship, ComponentKey door) {
        ComponentResult<ComponentRecord> found = registry.get(door, ship);
        if (!found.isAvailable()) {
            return Optional.empty();
        }
        return found.orElseThrow().extension().filter(DoorExtension.class::isInstance).map(DoorExtension.class::cast);
    }

    /**
     * How near a crew member is to a door cell: horizontally from the cell's centre, and only when the cell
     * stands beside their body (from a step below their feet to a cell above their head).
     */
    private static double reach(ModelPoint feet, BlockCell cell) {
        double dy = cell.y() - feet.y();
        if (dy < -1.5 || dy > 2.5) {
            return Double.POSITIVE_INFINITY;
        }
        double dx = feet.x() - (cell.x() + 0.5);
        double dz = feet.z() - (cell.z() + 0.5);
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** From a crew member's chest to a door cell's centre. */
    private static double distance(ModelPoint feet, BlockCell cell) {
        double dx = feet.x() - (cell.x() + 0.5);
        double dy = feet.y() + 1.0 - (cell.y() + 0.5);
        double dz = feet.z() - (cell.z() + 0.5);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static int bucket(double coordinate) {
        return ((int) Math.floor(coordinate)) >> BUCKET_SHIFT;
    }

    private static int bucket(int coordinate) {
        return coordinate >> BUCKET_SHIFT;
    }

    private static long key(int bx, int by, int bz) {
        return ((long) (bx & 0x1FFFFF) << 42) | ((long) (by & 0x1FFFFF) << 21) | (bz & 0x1FFFFF);
    }

    /**
     * Forgets every ship not in the set.
     *
     * @param active the ships still simulated
     */
    public void retainOnly(Set<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        ships.keySet().removeIf(ship -> !active.contains(ship));
    }
}
