package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.TrackedVessel;
import dev.voidcraft.model.content.VesselBinding;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The vessels a server declares, the ships they are bound to, and which of them resolve right now (ADR-0109 D11).
 *
 * <p>A vessel is a <b>tracked reference to a ship that already exists</b>. The binding (vessel key to
 * {@link ShipKey}) is durable and survives a restart, an unloaded ship and a ship coming back; tracking is what the
 * Ship API says this pass, supplied by the runtime through {@link #update}: a bound ship the runtime could not
 * resolve (unloaded, destroyed, retired, in another dimension) is simply not tracked, its binding kept, and it is
 * tracked again when it resolves. Nothing here holds an engine type or writes a ship, and nothing here spawns one
 * (Issue #414).
 *
 * <p>A binding refers to a <i>declared</i> vessel, and a ship is bound to at most one vessel, so a hull is never
 * projected twice. A pack edit that drops a declaration keeps the binding (inert, reported by {@link #status}) so
 * putting the declaration back finds the ship again. Bindings count against the durable {@link RecordCap}; a
 * {@link #restore} keeps every record.
 *
 * <p>Thread ownership: the server game thread.
 */
public final class VesselRegistry implements VesselView {

    /** What binding did. */
    public enum Bind {
        /** The vessel is now bound to the ship. */
        BOUND,
        /** It already was, and nothing changed. */
        ALREADY_BOUND,
        /** No such vessel is declared. */
        UNDECLARED,
        /** The vessel is bound to a different ship: unbind it first. */
        VESSEL_BOUND_ELSEWHERE,
        /** The ship is bound to a different vessel, and a hull is one vessel. */
        SHIP_BOUND_ELSEWHERE,
        /** The durable cap is full, so the binding was not made. */
        STATE_CAP
    }

    /**
     * One line of the registry's status.
     *
     * @param vessel the vessel's key
     * @param declared whether content declares it now
     * @param ship the ship it is bound to
     * @param resolved whether that ship resolved on the last pass
     * @param pose where it is, when it resolved
     */
    public record VesselStatus(CelestialKey vessel, boolean declared, Optional<ShipKey> ship, boolean resolved,
            Optional<VesselPose> pose) {

        public VesselStatus {
            Objects.requireNonNull(vessel, "vessel");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(pose, "pose");
        }
    }

    private final RecordCap cap;
    private final Map<CelestialKey, VesselDeclaration> declared = new LinkedHashMap<>();
    /** Kept in the order the file is written in, so a snapshot is a copy and not a sort. */
    private final Map<CelestialKey, ShipKey> bindings = new TreeMap<>(CelestialKey.TEXT_ORDER);
    private final Map<ShipKey, CelestialKey> vesselOfShip = new HashMap<>();
    private final Map<ShipKey, VesselPose> poses = new HashMap<>();
    private List<TrackedVessel> tracked = List.of();
    private Set<CelestialKey> trackedKeys = Set.of();
    private long version;
    private long trackingVersion;

    /**
     * @param cap the durable cap this registry counts against; the registry registers its own size with it
     */
    public VesselRegistry(RecordCap cap) {
        this.cap = Objects.requireNonNull(cap, "cap");
        cap.add(bindings::size);
    }

    /**
     * Replace the declarations, now and after every reload. Bindings are kept, including for a vessel no longer
     * declared.
     *
     * @param declarations what content declares
     */
    public void install(Collection<VesselDeclaration> declarations) {
        Objects.requireNonNull(declarations, "declarations");
        declared.clear();
        declarations.forEach(declaration -> declared.putIfAbsent(declaration.key(), declaration));
        retrack();
    }

    /**
     * Bind a declared vessel to a ship that exists. The caller has checked that it does.
     *
     * @param vessel the vessel's key
     * @param ship the ship's key
     * @return what happened
     */
    public Bind bind(CelestialKey vessel, ShipKey ship) {
        Objects.requireNonNull(vessel, "vessel");
        Objects.requireNonNull(ship, "ship");
        if (!declared.containsKey(vessel)) {
            return Bind.UNDECLARED;
        }
        ShipKey bound = bindings.get(vessel);
        if (ship.equals(bound)) {
            return Bind.ALREADY_BOUND;
        }
        if (bound != null) {
            return Bind.VESSEL_BOUND_ELSEWHERE;
        }
        if (vesselOfShip.containsKey(ship)) {
            return Bind.SHIP_BOUND_ELSEWHERE;
        }
        if (!cap.hasRoom()) {
            return Bind.STATE_CAP;
        }
        // Built only now: a declared vessel's key is one a client can be told, so only a reserved ship can refuse it.
        VesselBinding binding = new VesselBinding(vessel, ship);
        bindings.put(binding.vessel(), binding.ship());
        vesselOfShip.put(binding.ship(), binding.vessel());
        version++;
        retrack();
        return Bind.BOUND;
    }

    /**
     * @param vessel a vessel's key, declared or not
     * @return whether a binding was removed
     */
    public boolean unbind(CelestialKey vessel) {
        ShipKey ship = bindings.remove(Objects.requireNonNull(vessel, "vessel"));
        if (ship == null) {
            return false;
        }
        vesselOfShip.remove(ship);
        poses.remove(ship);
        version++;
        retrack();
        return true;
    }

    /**
     * @param vessel a vessel's key
     * @return the ship it is bound to, if any
     */
    public Optional<ShipKey> boundTo(CelestialKey vessel) {
        return Optional.ofNullable(bindings.get(Objects.requireNonNull(vessel, "vessel")));
    }

    /**
     * @return every ship a <i>declared</i> vessel is bound to, which is what the runtime must try to resolve each
     *     pass. A binding kept for a vessel no longer declared can never be tracked, so its ship is not read; the
     *     binding stays, and {@link #status} still reports it
     */
    public Set<ShipKey> boundShips() {
        Set<ShipKey> ships = new HashSet<>();
        vesselOfShip.forEach((ship, vessel) -> {
            if (declared.containsKey(vessel)) {
                ships.add(ship);
            }
        });
        return Set.copyOf(ships);
    }

    /**
     * Replace the bindings with what a file held, every record kept, whether or not the vessel is declared.
     *
     * @param saved the bindings
     * @throws IllegalArgumentException when a vessel or a ship appears twice
     */
    public void restore(Collection<VesselBinding> saved) {
        Objects.requireNonNull(saved, "saved");
        Map<CelestialKey, ShipKey> restored = new TreeMap<>(CelestialKey.TEXT_ORDER);
        Map<ShipKey, CelestialKey> byShip = new HashMap<>();
        for (VesselBinding binding : saved) {
            if (restored.putIfAbsent(binding.vessel(), binding.ship()) != null) {
                throw new IllegalArgumentException("two bindings for one vessel: " + binding.vessel());
            }
            if (byShip.putIfAbsent(binding.ship(), binding.vessel()) != null) {
                throw new IllegalArgumentException("two vessels bound to one ship: " + binding.ship());
            }
        }
        bindings.clear();
        bindings.putAll(restored);
        vesselOfShip.clear();
        vesselOfShip.putAll(byShip);
        poses.clear();
        version++;
        retrack();
    }

    /** @return an immutable copy of every binding, sorted by vessel key: what a write persists */
    public List<VesselBinding> snapshot() {
        List<VesselBinding> all = new ArrayList<>(bindings.size());
        bindings.forEach((vessel, ship) -> all.add(new VesselBinding(vessel, ship)));
        return List.copyOf(all);
    }

    /**
     * The result of this pass's resolution: the poses of the bound ships that resolve now. A bound ship absent
     * from {@code resolved} is unresolved; a pose for a ship nothing is bound to is ignored.
     *
     * @param resolved each resolving ship and where it is
     */
    public void update(Map<ShipKey, VesselPose> resolved) {
        Objects.requireNonNull(resolved, "resolved");
        poses.clear();
        resolved.forEach((ship, pose) -> {
            if (vesselOfShip.containsKey(ship)) {
                poses.put(ship, Objects.requireNonNull(pose, "pose"));
            }
        });
        retrack();
    }

    @Override
    public List<TrackedVessel> tracked() {
        return tracked;
    }

    @Override
    public long trackingVersion() {
        return trackingVersion;
    }

    /** @return a number that grows with every bind, unbind and restore, which is how the runtime knows to write */
    public long version() {
        return version;
    }

    /** @return how many bindings there are, declared or not */
    public int size() {
        return bindings.size();
    }

    /**
     * @return every declared vessel in declaration order, then every bound key that is not declared sorted by key,
     *     each with its binding and what the last pass found
     */
    public List<VesselStatus> status() {
        List<VesselStatus> lines = new ArrayList<>();
        for (CelestialKey vessel : declared.keySet()) {
            lines.add(statusOf(vessel, true));
        }
        bindings.keySet().stream().filter(vessel -> !declared.containsKey(vessel))
                .sorted(Comparator.comparing(CelestialKey::toString))
                .forEach(vessel -> lines.add(statusOf(vessel, false)));
        return List.copyOf(lines);
    }

    private VesselStatus statusOf(CelestialKey vessel, boolean isDeclared) {
        Optional<ShipKey> ship = Optional.ofNullable(bindings.get(vessel));
        Optional<VesselPose> pose = ship.map(poses::get);
        return new VesselStatus(vessel, isDeclared, ship, pose.isPresent(), pose);
    }

    /** Rebuild the tracked list, and move the tracking version when the set of tracked vessels is not the same. */
    private void retrack() {
        List<TrackedVessel> now = new ArrayList<>();
        for (Map.Entry<CelestialKey, ShipKey> binding : bindings.entrySet()) {
            VesselDeclaration declaration = declared.get(binding.getKey());
            VesselPose pose = poses.get(binding.getValue());
            if (declaration != null && pose != null) {
                now.add(new TrackedVessel(binding.getKey(), binding.getValue(), pose, declaration.appearance()));
            }
        }
        now.sort(Comparator.comparing(TrackedVessel::key, CelestialKey.TEXT_ORDER));
        Set<CelestialKey> keys = new HashSet<>();
        now.forEach(vessel -> keys.add(vessel.key()));
        if (!keys.equals(trackedKeys)) {
            trackingVersion++;
            trackedKeys = Set.copyOf(keys);
        }
        tracked = List.copyOf(now);
    }
}
