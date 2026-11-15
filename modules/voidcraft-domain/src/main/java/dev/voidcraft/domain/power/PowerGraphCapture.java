package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Game-thread cursor over a stable graph. Only its immutable pages may be handed to a worker. */
@CalledOn(ThreadRole.GAME)
public final class PowerGraphCapture {
    private final Thread owner = Thread.currentThread();
    private final ShipKey ship;
    private final long version;
    private final long nodeMint;
    private final long edgeMint;
    private final int size;
    private final Iterator<PowerNode> nodes;
    private final Iterator<PowerEdge> edges;
    private final BooleanSupplier current;

    PowerGraphCapture(ShipKey ship, long version, long nodeMint, long edgeMint, int size,
            Iterator<PowerNode> nodes, Iterator<PowerEdge> edges, BooleanSupplier current) {
        this.ship = Objects.requireNonNull(ship, "ship");
        this.version = version; this.nodeMint = nodeMint; this.edgeMint = edgeMint; this.size = size;
        this.nodes = Objects.requireNonNull(nodes, "nodes"); this.edges = Objects.requireNonNull(edges, "edges");
        this.current = Objects.requireNonNull(current, "current");
    }

    public ShipKey ship() { return ship; }
    public long version() { return version; }
    public long nodeMint() { return nodeMint; }
    public long edgeMint() { return edgeMint; }
    public int size() { return size; }
    public boolean valid() { requireOwner(); return current.getAsBoolean(); }
    public boolean exhausted() { requireOwner(); return !nodes.hasNext() && !edges.hasNext(); }

    /** One shared allowance for nodes and edges; zero does no traversal. The caller also owns the per-tick budget. */
    public Page next(int allowance) {
        requireOwner();
        if (allowance < 0 || allowance > 128) { throw new IllegalArgumentException("invalid power page budget"); }
        if (!valid()) { throw new IllegalStateException("power graph changed during capture"); }
        var copiedNodes = new ArrayList<PowerNode>(allowance);
        var copiedEdges = new ArrayList<PowerEdge>(allowance);
        int remaining = allowance;
        while (remaining > 0 && nodes.hasNext()) { copiedNodes.add(nodes.next()); remaining--; }
        while (remaining > 0 && edges.hasNext()) { copiedEdges.add(edges.next()); remaining--; }
        return new Page(copiedNodes, copiedEdges);
    }

    /** An owned page; graph values are immutable records and neither list exposes a live iterator or collection. */
    public record Page(List<PowerNode> nodes, List<PowerEdge> edges) {
        public Page { nodes = List.copyOf(nodes); edges = List.copyOf(edges); }
        public int examined() { return nodes.size() + edges.size(); }
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("power capture requires game thread"); }
    }
}
