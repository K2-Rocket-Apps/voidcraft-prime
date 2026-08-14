package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Versioned byte codec for a power graph. Derived network ids are not persisted; a reload rebuilds
 * them. Schema version 1.
 */
public final class PowerGraphCodec {

    public static final int SCHEMA_VERSION = 1;
    private static final byte[] MAGIC = "VCPW".getBytes(StandardCharsets.US_ASCII);

    private PowerGraphCodec() {}

    /**
     * Encode one ship's graph.
     *
     * @param graph the live graph
     * @return independent bytes
     */
    public static byte[] encode(PowerGraph graph) {
        Objects.requireNonNull(graph, "graph");
        List<PowerNode> nodes = graph.nodes();
        List<PowerEdge> edges = graph.edges();
        int bytes = 64 + nodes.size() * 40 + edges.size() * 40;
        ByteBuffer buffer = ByteBuffer.allocate(bytes);
        buffer.put(MAGIC);
        buffer.putInt(SCHEMA_VERSION);
        buffer.putLong(graph.ship().value());
        buffer.putLong(graph.version());
        buffer.putLong(graph.nextNodeValue());
        buffer.putLong(graph.nextEdgeValue());
        buffer.putInt(nodes.size());
        for (PowerNode node : nodes) {
            buffer.putLong(node.id().value());
            buffer.putInt(node.cell().x());
            buffer.putInt(node.cell().y());
            buffer.putInt(node.cell().z());
            buffer.putInt(node.role().ordinal());
            buffer.putInt(node.declaredCapacity());
            buffer.put((byte) (node.damaged() ? 1 : 0));
        }
        buffer.putInt(edges.size());
        for (PowerEdge edge : edges) {
            buffer.putLong(edge.id().value());
            buffer.putLong(edge.a().value());
            buffer.putLong(edge.b().value());
            buffer.putInt(edge.capacity());
            buffer.put((byte) (edge.enabled() ? 1 : 0));
            buffer.put((byte) (edge.damaged() ? 1 : 0));
        }
        byte[] encoded = new byte[buffer.position()];
        buffer.flip();
        buffer.get(encoded);
        return encoded;
    }

    /**
     * Decode into a new live graph. Callers must {@code attach} an engine afterwards.
     *
     * @param bytes previously encoded graph
     * @return reconstructed graph
     */
    public static PowerGraph decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < MAGIC.length + 8) {
            throw new IllegalArgumentException("truncated power-graph snapshot");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        byte[] magic = new byte[4];
        try {
            buffer.get(magic);
            if (!java.util.Arrays.equals(magic, MAGIC)) {
                throw new IllegalArgumentException("not a Voidcraft power-graph snapshot");
            }
            int version = buffer.getInt();
            if (version != SCHEMA_VERSION) {
                throw new IllegalArgumentException("unsupported power-graph schema " + version);
            }
            ShipKey ship = new ShipKey(buffer.getLong());
            long topologyVersion = buffer.getLong();
            long nodeMint = buffer.getLong();
            long edgeMint = buffer.getLong();
            int nodeCount = buffer.getInt();
            List<PowerNode> nodes = new ArrayList<>(nodeCount);
            for (int i = 0; i < nodeCount; i++) {
                PowerNodeId id = new PowerNodeId(buffer.getLong());
                BlockCell cell = new BlockCell(buffer.getInt(), buffer.getInt(), buffer.getInt());
                PowerNodeRole role = PowerNodeRole.values()[buffer.getInt()];
                int capacity = buffer.getInt();
                boolean damaged = buffer.get() != 0;
                nodes.add(new PowerNode(id, ship, cell, role, capacity, damaged));
            }
            int edgeCount = buffer.getInt();
            List<PowerEdge> edges = new ArrayList<>(edgeCount);
            for (int i = 0; i < edgeCount; i++) {
                PowerEdgeId id = new PowerEdgeId(buffer.getLong());
                PowerNodeId a = new PowerNodeId(buffer.getLong());
                PowerNodeId b = new PowerNodeId(buffer.getLong());
                int capacity = buffer.getInt();
                boolean enabled = buffer.get() != 0;
                boolean damaged = buffer.get() != 0;
                edges.add(new PowerEdge(id, a, b, capacity, enabled, damaged));
            }
            PowerGraph graph = PowerGraph.fromSnapshot(
                    ship, new PowerGraphSnapshot(topologyVersion, nodes, edges));
            graph.restoreMintCounters(nodeMint, edgeMint);
            return graph;
        } catch (java.nio.BufferUnderflowException truncated) {
            throw new IllegalArgumentException("truncated power-graph snapshot", truncated);
        }
    }
}
