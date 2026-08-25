package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.domain.atmosphere.DecompressionCandidateBatch;
import dev.voidcraft.domain.atmosphere.DecompressionEntityPort;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one collaborator Issue #31's acceptance run is allowed to stand in for: the Minecraft entity
 * index and world-space velocity application ADR-0035 Decision D2 puts behind the Ship API adapter.
 *
 * <p>It is a recorder, not a simulator. Candidates are whatever the scenario staged, the obstruction
 * answer is whatever the scenario staged, and every velocity change the real
 * {@code DecompressionSystem} decides to apply is captured verbatim so the test can assert the
 * authoritative decision rather than a re-derivation of it. No decompression physics is computed
 * here — the force law, the caps, and the category rules all stay in production code.
 */
final class RecordingEntityPort implements DecompressionEntityPort {

    private final List<DecompressionEntitySnapshot> staged = new ArrayList<>();
    private final Map<BlockCell, Boolean> obstructions = new LinkedHashMap<>();
    private final Map<DecompressionEntityKey, ModelVector> applied = new LinkedHashMap<>();

    private int candidateCalls;
    private boolean overflow;

    /** Stages one entity the adapter will report inside every source's radius. */
    void stage(DecompressionEntitySnapshot candidate) {
        staged.add(candidate);
    }

    /** Declares whether a bulkhead cell reads as physically obstructed. */
    void obstruct(BlockCell cell, boolean obstructed) {
        obstructions.put(cell, obstructed);
    }

    /** Every velocity change the authoritative solve applied, keyed by entity. */
    Map<DecompressionEntityKey, ModelVector> applied() {
        return Map.copyOf(applied);
    }

    /** How many times the solve asked the adapter for candidates. */
    int candidateCalls() {
        return candidateCalls;
    }

    void clearApplied() {
        applied.clear();
    }

    @Override
    public DecompressionCandidateBatch candidates(
            ShipHandle ship, ShipFrame frame, ModelPoint source, double radiusMetres, int limit) {
        candidateCalls++;
        List<DecompressionEntitySnapshot> inRadius = new ArrayList<>();
        for (DecompressionEntitySnapshot candidate : staged) {
            if (candidate.position().minus(source).length() <= radiusMetres && inRadius.size() < limit) {
                inRadius.add(candidate);
            }
        }
        return new DecompressionCandidateBatch(List.copyOf(inRadius), overflow);
    }

    @Override
    public boolean bulkheadObstructed(ShipHandle ship, ShipFrame frame, BlockCell cell) {
        return obstructions.getOrDefault(cell, false);
    }

    @Override
    public boolean applyVelocityChange(
            ShipHandle ship,
            ShipFrame frame,
            DecompressionEntityKey entity,
            ModelVector velocityChangeModel) {
        applied.merge(entity, velocityChangeModel, ModelVector::plus);
        return true;
    }
}
