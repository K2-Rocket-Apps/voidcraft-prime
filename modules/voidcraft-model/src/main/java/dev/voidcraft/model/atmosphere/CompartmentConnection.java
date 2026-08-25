package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One identified aperture between compartments, or between a compartment and the vacuum.
 *
 * <p>A connection is a maximal face-connected cluster of same-kind connector cells. Its area is
 * the cluster's cell count, which is what Issue #29 scales flow by. A cluster whose faces reach
 * fewer than two sides — counting the vacuum as a side — conducts nothing and is not published.
 *
 * @param id session-stable identity
 * @param kind door, vent, or breach
 * @param open whether gas currently crosses; vents and breaches are always open
 * @param areaCells connector cells in the cluster
 * @param cells exact connector cells, sorted in model-space cell order
 * @param bulkheadCapable whether every cell is a physically graded bulkhead door
 * @param endpoints distinct compartments the cluster touches, ascending by id
 * @param vacuum whether the cluster also touches exterior air
 */
public record CompartmentConnection(
        ConnectionId id,
        ConnectionKind kind,
        boolean open,
        int areaCells,
        List<BlockCell> cells,
        boolean bulkheadCapable,
        List<CompartmentId> endpoints,
        boolean vacuum) {

    public CompartmentConnection {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(endpoints, "endpoints");
        if (areaCells <= 0) {
            throw new IllegalArgumentException("area must be positive, got " + areaCells);
        }
        List<BlockCell> sortedCells = new ArrayList<>(cells);
        sortedCells.sort((a, b) -> {
            int x = Integer.compare(a.x(), b.x());
            if (x != 0) {
                return x;
            }
            int y = Integer.compare(a.y(), b.y());
            return y != 0 ? y : Integer.compare(a.z(), b.z());
        });
        for (int i = 1; i < sortedCells.size(); i++) {
            if (sortedCells.get(i - 1).equals(sortedCells.get(i))) {
                throw new IllegalArgumentException("duplicate connector cell " + sortedCells.get(i));
            }
        }
        cells = List.copyOf(sortedCells);
        if (cells.size() != areaCells) {
            throw new IllegalArgumentException(
                    "area " + areaCells + " does not match " + cells.size() + " connector cells");
        }
        if (bulkheadCapable && kind != ConnectionKind.DOOR) {
            throw new IllegalArgumentException("only a door connection can be bulkhead capable");
        }
        List<CompartmentId> sorted = new ArrayList<>(endpoints);
        sorted.sort((a, b) -> Long.compare(a.value(), b.value()));
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i - 1).equals(sorted.get(i))) {
                throw new IllegalArgumentException("duplicate endpoint " + sorted.get(i));
            }
        }
        endpoints = List.copyOf(sorted);
        int sides = endpoints.size() + (vacuum ? 1 : 0);
        if (sides < 2) {
            throw new IllegalArgumentException(
                    "a connection needs at least two sides, got " + sides);
        }
        if (!open && kind != ConnectionKind.DOOR) {
            throw new IllegalArgumentException(kind + " connections cannot close");
        }
    }
}
