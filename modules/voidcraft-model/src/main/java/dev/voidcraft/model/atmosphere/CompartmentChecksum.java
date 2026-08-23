package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Canonical fingerprint of one compartment partition and its connections.
 *
 * <p>Ids are session-stable and differ across algorithms and reloads, so correctness compares
 * this fingerprint instead: sorted member groups, plus every conducting connection by kind,
 * state, cluster cells, and endpoint anchors. An endpoint is named by its compartment's minimum
 * member cell, which every correct algorithm agrees on without agreeing on ids.
 *
 * @param fingerprint canonical encoding of the partition and connections
 */
public record CompartmentChecksum(String fingerprint) {

    /** Canonical cell order: x, then y, then z. */
    public static final Comparator<BlockCell> CELL_ORDER =
            Comparator.comparingInt(BlockCell::x)
                    .thenComparingInt(BlockCell::y)
                    .thenComparingInt(BlockCell::z);

    public CompartmentChecksum {
        Objects.requireNonNull(fingerprint, "fingerprint");
    }

    /** A builder collecting groups and connections in any order. */
    public static Builder builder() {
        return new Builder();
    }

    /** Accumulates compartments and connections, then encodes them canonically. */
    public static final class Builder {

        private final List<String> compartments = new ArrayList<>();
        private final List<String> connections = new ArrayList<>();

        private Builder() {
        }

        /**
         * Add one compartment: members plus the aggregates Issue #29 consumes. Volume is the
         * member count, so encoding boundary and breach state alongside the cells puts the whole
         * per-compartment contract inside the correctness gate — a boundary-face or breach-flag
         * defect diverges the fingerprint even when membership is right.
         *
         * @param members the member cells, in any order
         * @param boundaryFaces member faces touching anything but the same compartment's air
         * @param breached whether any open connection reaches vacuum
         * @return this builder
         */
        public Builder compartment(
                Collection<BlockCell> members, int boundaryFaces, boolean breached) {
            Objects.requireNonNull(members, "members");
            if (members.isEmpty()) {
                throw new IllegalArgumentException("a compartment cannot be empty");
            }
            compartments.add(
                    encodeCells(members) + "/b" + boundaryFaces + (breached ? "/open" : ""));
            return this;
        }

        /**
         * Add one conducting connection.
         *
         * @param kind the connection kind
         * @param open whether it currently conducts
         * @param cells the cluster's connector cells, in any order
         * @param endpointAnchors each endpoint compartment's minimum member cell, in any order
         * @param vacuum whether the cluster touches exterior air
         * @return this builder
         */
        public Builder connection(
                ConnectionKind kind,
                boolean open,
                Collection<BlockCell> cells,
                Collection<BlockCell> endpointAnchors,
                boolean vacuum) {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(cells, "cells");
            Objects.requireNonNull(endpointAnchors, "endpointAnchors");
            if (cells.isEmpty()) {
                throw new IllegalArgumentException("a connection cannot have no cells");
            }
            StringBuilder encoded = new StringBuilder();
            encoded.append(kind.name()).append(open ? "+" : "-");
            encoded.append('[').append(encodeCells(cells)).append(']');
            encoded.append('>').append('[').append(encodeCells(endpointAnchors));
            if (vacuum) {
                encoded.append(endpointAnchors.isEmpty() ? "" : ";").append("VACUUM");
            }
            encoded.append(']');
            connections.add(encoded.toString());
            return this;
        }

        /** Encode everything gathered so far. */
        public CompartmentChecksum build() {
            compartments.sort(Comparator.naturalOrder());
            connections.sort(Comparator.naturalOrder());
            return new CompartmentChecksum(
                    String.join("|", compartments) + "#" + String.join("|", connections));
        }

        private static String encodeCells(Collection<BlockCell> cells) {
            List<BlockCell> sorted = new ArrayList<>(cells);
            sorted.sort(CELL_ORDER);
            StringBuilder encoded = new StringBuilder();
            for (int i = 0; i < sorted.size(); i++) {
                BlockCell cell = sorted.get(i);
                if (i > 0) {
                    encoded.append(';');
                }
                encoded.append(cell.x()).append(',').append(cell.y()).append(',').append(cell.z());
            }
            return encoded.toString();
        }
    }
}
