package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a controller block's ship-local position says the lock around it is.
 *
 * <p>ADR-0048 settled the shape of this question for shield emitters: a placed block's
 * <em>position</em> can decide something a {@code ComponentDiscoveryRule} cannot see, so the system
 * that owns the state derives it from live topology rather than the rule deriving it at discovery
 * time. An airlock is the same shape and then one step further — what position decides here is not
 * a region label but a whole little graph: which room is the lock, which aperture is its door to
 * space, which is its door inward, and which room is on the other side of that.
 *
 * <p>The rule is deliberately the one a builder would guess. A controller serves the compartment it
 * is bolted to, and that compartment is an airlock when it has a door to vacuum and a door to
 * somewhere else. Nothing is configured, nothing is paired by hand, and a controller in an ordinary
 * corridor says so rather than pretending.
 *
 * <p>Ambiguity is refused rather than resolved. A lock with two doors to space is not a lock whose
 * second door can be picked by id order — it is a room somebody built wrong, and a cycle that
 * silently chose one of them would open the other one's side of the hull while the crew watched the
 * first.
 *
 * @param lock the compartment the controller serves
 * @param interior the compartment on the other side of the interior door
 * @param interiorDoor the aperture joining the lock to the interior compartment
 * @param exteriorDoor the aperture joining the lock to vacuum
 * @param stall why no layout could be resolved, or {@link AirlockStall#NONE}
 */
public record AirlockLayout(
        Optional<CompartmentId> lock,
        Optional<CompartmentId> interior,
        Optional<CompartmentConnection> interiorDoor,
        Optional<CompartmentConnection> exteriorDoor,
        AirlockStall stall) {

    /** Faces a controller block may serve a room through, in +x, -x, +y, -y, +z, -z order. */
    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    public AirlockLayout {
        Objects.requireNonNull(lock, "lock");
        Objects.requireNonNull(interior, "interior");
        Objects.requireNonNull(interiorDoor, "interiorDoor");
        Objects.requireNonNull(exteriorDoor, "exteriorDoor");
        Objects.requireNonNull(stall, "stall");
    }

    /**
     * A layout nobody tried to resolve: the cycle was parked, or the ship was not readable.
     *
     * @return the empty layout, which reports {@link AirlockStall#NONE} because nothing failed
     */
    public static AirlockLayout unresolved() {
        return new AirlockLayout(
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                AirlockStall.NONE);
    }

    /**
     * Whether this layout names a lock the cycle can actually drive.
     *
     * <p>Asked of the lock rather than of the stall, so {@link #unresolved()} — which nobody
     * <em>tried</em> to resolve, and which therefore reports no failure — does not answer yes.
     */
    public boolean resolved() {
        return lock.isPresent();
    }

    /**
     * Resolve the lock around one controller cell.
     *
     * @param view the published topology
     * @param cell the controller block's ship-local cell
     * @param maximumDoorCellsPerAperture the widest aperture a cycle will drive
     * @return the layout, or the reason there is not one
     */
    public static AirlockLayout resolve(
            CompartmentPublishedView view, BlockCell cell, int maximumDoorCellsPerAperture) {
        return resolve(
                view,
                cell,
                maximumDoorCellsPerAperture,
                doorsByCompartment(Objects.requireNonNull(view, "view")));
    }

    /**
     * The same, against an index a caller has already built.
     *
     * <p>Every lock on a ship resolves against the same apertures, so the pass over them belongs to
     * the tick rather than to each controller. Sixteen locks cycling on a capital hull would
     * otherwise make sixteen passes over three hundred rooms' worth of doors every tick, which is
     * the whole-ship-per-tick shape the working agreement exists to forbid.
     *
     * @param view the published topology
     * @param cell the controller block's ship-local cell
     * @param maximumDoorCellsPerAperture the widest aperture a cycle will drive
     * @param doorIndex every door aperture, by the compartments it touches
     * @return the layout, or the reason there is not one
     */
    public static AirlockLayout resolve(
            CompartmentPublishedView view,
            BlockCell cell,
            int maximumDoorCellsPerAperture,
            Map<CompartmentId, List<CompartmentConnection>> doorIndex) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(doorIndex, "doorIndex");
        List<CompartmentId> candidates = candidates(view, cell);
        if (candidates.isEmpty()) {
            return refused(AirlockStall.NO_COMPARTMENT);
        }
        Map<CompartmentId, List<CompartmentConnection>> doors = doorIndex;
        List<CompartmentId> locks = new ArrayList<>();
        for (CompartmentId candidate : candidates) {
            List<CompartmentConnection> touching = doors.getOrDefault(candidate, List.of());
            if (!exterior(touching).isEmpty() && !interior(touching, candidate).isEmpty()) {
                locks.add(candidate);
            }
        }
        if (locks.isEmpty()) {
            return refused(AirlockStall.NOT_AN_AIRLOCK);
        }
        if (locks.size() > 1) {
            return refused(AirlockStall.AMBIGUOUS_LAYOUT);
        }
        CompartmentId lock = locks.get(0);
        List<CompartmentConnection> touching = doors.getOrDefault(lock, List.of());
        List<CompartmentConnection> outward = exterior(touching);
        List<CompartmentConnection> inward = interior(touching, lock);
        if (outward.size() > 1 || inward.size() > 1) {
            return refused(AirlockStall.AMBIGUOUS_LAYOUT);
        }
        CompartmentConnection exteriorDoor = outward.get(0);
        CompartmentConnection interiorDoor = inward.get(0);
        if (exteriorDoor.areaCells() > maximumDoorCellsPerAperture
                || interiorDoor.areaCells() > maximumDoorCellsPerAperture) {
            // A door this wide is a hangar, and ship-to-ship transfer through one is an explicit
            // non-goal of the issue that built this. Saying so is better than driving it badly.
            return refused(AirlockStall.APERTURE_TOO_WIDE);
        }
        if (exteriorDoor.endpoints().size() != 1 || interiorDoor.endpoints().size() != 2) {
            // A connector cluster is a maximal face-connected run of same-kind cells, so one door
            // in a corner can touch three rooms. The cycle drives two sides and the interlock
            // judges all of them, and those two never agree: the pump would close a gap the
            // interlock is not measuring and the lock would equalise forever against a third room
            // it cannot reach. Refused for the same reason two doors to space are.
            return refused(AirlockStall.AMBIGUOUS_LAYOUT);
        }
        CompartmentId interior = null;
        for (CompartmentId endpoint : interiorDoor.endpoints()) {
            if (!endpoint.equals(lock)) {
                interior = endpoint;
            }
        }
        if (interior == null) {
            return refused(AirlockStall.NOT_AN_AIRLOCK);
        }
        return new AirlockLayout(
                Optional.of(lock),
                Optional.of(interior),
                Optional.of(interiorDoor),
                Optional.of(exteriorDoor),
                AirlockStall.NONE);
    }

    private static AirlockLayout refused(AirlockStall stall) {
        return new AirlockLayout(
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), stall);
    }

    /** The compartment the block is in, or every compartment its six faces touch, ascending. */
    private static List<CompartmentId> candidates(CompartmentPublishedView view, BlockCell cell) {
        LinkedHashSet<CompartmentId> found = new LinkedHashSet<>();
        view.lookup().compartmentAt(cell).ifPresent(found::add);
        for (int[] face : FACES) {
            view.lookup()
                    .compartmentAt(cell.offset(face[0], face[1], face[2]))
                    .ifPresent(found::add);
        }
        List<CompartmentId> ordered = new ArrayList<>(found);
        ordered.sort((a, b) -> Long.compare(a.value(), b.value()));
        return ordered;
    }

    /**
     * One pass over the ship's apertures, indexed by the compartments each one touches.
     *
     * <p>Built once per solve and shared by every lock advanced in it. A caller that wants exactly
     * one layout — a diagnostic — can let {@link #resolve(CompartmentPublishedView, BlockCell, int)}
     * build it and throw it away.
     *
     * @param view the published topology
     * @return every door aperture, by endpoint
     */
    public static Map<CompartmentId, List<CompartmentConnection>> doorsByCompartment(
            CompartmentPublishedView view) {
        Objects.requireNonNull(view, "view");
        Map<CompartmentId, List<CompartmentConnection>> index = new LinkedHashMap<>();
        for (CompartmentConnection connection : view.connections().values()) {
            if (connection.kind() != ConnectionKind.DOOR) {
                continue;
            }
            for (CompartmentId endpoint : connection.endpoints()) {
                index.computeIfAbsent(endpoint, key -> new ArrayList<>()).add(connection);
            }
        }
        return index;
    }

    private static List<CompartmentConnection> exterior(List<CompartmentConnection> touching) {
        List<CompartmentConnection> found = new ArrayList<>();
        for (CompartmentConnection connection : touching) {
            if (connection.vacuum()) {
                found.add(connection);
            }
        }
        return found;
    }

    private static List<CompartmentConnection> interior(
            List<CompartmentConnection> touching, CompartmentId lock) {
        List<CompartmentConnection> found = new ArrayList<>();
        for (CompartmentConnection connection : touching) {
            if (connection.vacuum()) {
                continue;
            }
            for (CompartmentId endpoint : connection.endpoints()) {
                if (!endpoint.equals(lock)) {
                    found.add(connection);
                    break;
                }
            }
        }
        return found;
    }
}
