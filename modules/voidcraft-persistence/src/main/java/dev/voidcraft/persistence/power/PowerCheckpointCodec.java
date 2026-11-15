package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerAllocationCapture;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerGraphCapture;
import dev.voidcraft.domain.power.PowerGraphPersistState;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Retained transfer payloads use the existing power file schemas, with bounded validation before decoding. */
public final class PowerCheckpointCodec {
    private final PowerCodec graphCodec = new PowerCodec();
    private final PowerAllocationFrameCodec allocationCodec = new PowerAllocationFrameCodec();

    /** Owned immutable pages, not a live graph or cursor. Flattening and encoding belong to the storage writer. */
    public record Graph(ShipKey ship, long version, long nodeMint, long edgeMint, List<PowerGraphCapture.Page> pages) {
        public Graph {
            requireShip(ship);
            if (version < 1 || nodeMint < 1 || edgeMint < 1) {
                throw new IllegalArgumentException("invalid graph stamp");
            }
            pages = List.copyOf(pages);
        }

        @CalledOn(ThreadRole.WORKER)
        public PowerGraphPersistState flatten() {
            long bytes = 60;
            for (var page : pages) {
                bytes += 29L * page.nodes().size() + 30L * page.edges().size();
                requireSize(bytes);
            }
            var nodes = new ArrayList<PowerNode>();
            var edges = new ArrayList<PowerEdge>();
            for (var page : pages) { nodes.addAll(page.nodes()); edges.addAll(page.edges()); }
            var state = new PowerGraphPersistState(
                    ship, new PowerGraphSnapshot(version, nodes, edges), nodeMint, edgeMint);
            requireGraphState(state);
            return state;
        }
    }

    /** Stored energy and priority values are independent of a graph's derived connectivity. */
    public record Allocation(ShipKey ship, List<PowerAllocationCapture.Page> pages) {
        public Allocation { requireShip(ship); pages = List.copyOf(pages); }

        @CalledOn(ThreadRole.WORKER)
        public PowerAllocationPersistState flatten() {
            long bytes = 36;
            for (var page : pages) {
                bytes += 12L * page.storedEnergy().size() + 9L * page.priorities().size();
                requireSize(bytes);
            }
            var energy = new LinkedHashMap<PowerNodeId, Integer>();
            var ranks = new LinkedHashMap<PowerNodeId, PowerPriority>();
            for (var page : pages) {
                for (var entry : page.storedEnergy().entrySet()) {
                    if (energy.putIfAbsent(entry.getKey(), entry.getValue()) != null) { throw duplicate(); }
                }
                for (var entry : page.priorities().entrySet()) {
                    if (ranks.putIfAbsent(entry.getKey(), entry.getValue()) != null) { throw duplicate(); }
                }
            }
            return new PowerAllocationPersistState(ship, energy, ranks);
        }
    }

    @CalledOn(ThreadRole.WORKER)
    public Checkpoint graph(PowerGraphPersistState state, long generation) {
        requireGeneration(generation);
        requireGraphState(state);
        requireSize(60L + 29L * state.snapshot().nodes().size() + 30L * state.snapshot().edges().size());
        return new Checkpoint("power", generation, "power/" + state.ship().value(),
                new Bytes(graphCodec.encode(state)));
    }

    @CalledOn(ThreadRole.WORKER)
    public Checkpoint allocation(PowerAllocationPersistState state, long generation) {
        requireGeneration(generation);
        requireShip(state.ship());
        requireSize(36L + 12L * state.storedEnergy().size() + 9L * state.priorities().size());
        return new Checkpoint("power-alloc", generation, "power-alloc/" + state.ship().value(),
                new Bytes(allocationCodec.encode(state)));
    }

    @CalledOn(ThreadRole.WORKER)
    public PowerGraphPersistState graph(Checkpoint checkpoint, ShipKey ship) {
        requireScope(checkpoint, ship, "power");
        return graphFile(checkpoint.payload(), ship);
    }

    PowerGraphPersistState graphFile(Bytes payload, ShipKey ship) {
        requireShip(ship);
        byte[] bytes = payload.copy();
        ByteBuffer frame = frame(bytes, 60);
        int nodes = frame.getInt(52);
        long edgesOffset = 56L + 29L * nodes;
        if (nodes < 0 || edgesOffset > bytes.length - 4L) { throw malformed(); }
        int edges = frame.getInt((int) edgesOffset);
        if (edges < 0 || edgesOffset + 4 + 30L * edges != bytes.length) { throw malformed(); }
        int roles = PowerNodeRole.values().length;
        for (int n = 0; n < nodes; n++) {
            int offset = 56 + 29 * n;
            int role = frame.getInt(offset + 20);
            if (role < 0 || role >= roles || !bit(frame.get(offset + 28))) { throw malformed(); }
        }
        for (int e = 0; e < edges; e++) {
            int offset = (int) edgesOffset + 4 + 30 * e;
            if (!bit(frame.get(offset + 28)) || !bit(frame.get(offset + 29))) { throw malformed(); }
        }
        var state = graphCodec.decode(bytes);
        if (!state.ship().equals(ship)) { throw malformed(); }
        requireGraphState(state);
        return state;
    }

    @CalledOn(ThreadRole.WORKER)
    public PowerAllocationPersistState allocation(Checkpoint checkpoint, ShipKey ship) {
        requireScope(checkpoint, ship, "power-alloc");
        return allocationFile(checkpoint.payload(), ship);
    }

    PowerAllocationPersistState allocationFile(Bytes payload, ShipKey ship) {
        requireShip(ship);
        byte[] bytes = payload.copy();
        ByteBuffer frame = frame(bytes, 36);
        int stored = frame.getInt(28);
        long ranksOffset = 32L + 12L * stored;
        if (stored < 0 || ranksOffset > bytes.length - 4L) { throw malformed(); }
        int ranks = frame.getInt((int) ranksOffset);
        if (ranks < 0 || ranksOffset + 4 + 9L * ranks != bytes.length) { throw malformed(); }
        var state = allocationCodec.decode(bytes);
        if (!state.ship().equals(ship) || state.storedEnergy().size() != stored || state.priorities().size() != ranks) {
            throw malformed();
        }
        return state;
    }

    private static ByteBuffer frame(byte[] bytes, int minimum) {
        requireSize(bytes.length);
        if (bytes.length < minimum) { throw malformed(); }
        ByteBuffer frame = ByteBuffer.wrap(bytes);
        if (frame.getInt(8) != 1 || frame.getInt(16) != 1) {
            throw new UnsupportedPowerSchemaException("unsupported power checkpoint schema");
        }
        return frame;
    }

    private static boolean bit(byte value) { return value == 0 || value == 1; }

    private static void requireGraphState(PowerGraphPersistState state) {
        requireShip(state.ship());
        for (var node : state.snapshot().nodes()) {
            if (!node.ship().equals(state.ship()) || node.id().value() >= state.nodeMint()) { throw malformed(); }
        }
        for (var edge : state.snapshot().edges()) {
            if (edge.id().value() >= state.edgeMint()) { throw malformed(); }
        }
    }

    private static void requireScope(Checkpoint checkpoint, ShipKey ship, String participant) {
        requireShip(ship);
        if (!checkpoint.participant().equals(participant) || checkpoint.generation() <= 0
                || !checkpoint.provenance().equals(participant + "/" + ship.value())) { throw malformed(); }
    }

    private static void requireSize(long bytes) {
        if (bytes > PlanetTransfer.MAX_BUNDLE_BYTES) {
            throw new IllegalArgumentException("power checkpoint exceeds 1 MiB");
        }
    }

    private static void requireShip(ShipKey ship) {
        if (Objects.requireNonNull(ship, "ship").reserved()) {
            throw new IllegalArgumentException("reserved power owner");
        }
    }

    private static void requireGeneration(long generation) {
        if (generation < 1) { throw new IllegalArgumentException("invalid power checkpoint generation"); }
    }

    private static IllegalArgumentException malformed() {
        return new IllegalArgumentException("power checkpoint has invalid ownership, lengths or mint counters");
    }

    private static IllegalArgumentException duplicate() {
        return new IllegalArgumentException("power checkpoint has a repeated allocation entry");
    }
}
