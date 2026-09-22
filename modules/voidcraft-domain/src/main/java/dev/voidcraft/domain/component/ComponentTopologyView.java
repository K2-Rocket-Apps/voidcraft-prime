package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Read-only diagnostic view of discovery provenance and queued consequences. */
public interface ComponentTopologyView {

    Optional<ComponentProvenance> provenanceOf(ComponentKey component);

    Set<InvalidationTopic> dependenciesOf(ComponentKey component);

    List<TopologyInvalidation> queuedInvalidations(ShipKey ship, int limit);

    List<TopologyInvalidation> queuedInvalidationsFor(
            ShipKey ship, ComponentKey component, BlockCell cell, int limit);

    List<CausalEntry> explain(ComponentKey component, int limit);

    boolean ownershipInvalidated(ShipKey ship);

    /**
     * How many sampled cells a registered discovery rule has refused to author for one ship.
     *
     * <p>Here rather than only on the discovery implementation because a refused cell authors no
     * component, so it appears in no component listing and has no provenance to name the block it
     * came from. An inspector that could not report the count could not tell a bank whose blocks
     * were all refused from a bank nobody placed. It is a rate rather than a population — see
     * {@code IncrementalComponentDiscovery#refusedSamples}.
     *
     * @param ship the ship
     * @return the count, or zero for a view that does not track discovery
     */
    long refusedSamples(ShipKey ship);

    /** Empty view used by registry-only callers that do not compose Issue #10 yet. */
    ComponentTopologyView EMPTY = new ComponentTopologyView() {
        @Override
        public Optional<ComponentProvenance> provenanceOf(ComponentKey component) {
            return Optional.empty();
        }

        @Override
        public Set<InvalidationTopic> dependenciesOf(ComponentKey component) {
            return Set.of();
        }

        @Override
        public List<TopologyInvalidation> queuedInvalidations(ShipKey ship, int limit) {
            return List.of();
        }

        @Override
        public List<TopologyInvalidation> queuedInvalidationsFor(
                ShipKey ship, ComponentKey component, BlockCell cell, int limit) {
            return List.of();
        }

        @Override
        public List<CausalEntry> explain(ComponentKey component, int limit) {
            return List.of();
        }

        @Override
        public boolean ownershipInvalidated(ShipKey ship) {
            return false;
        }

        @Override
        public long refusedSamples(ShipKey ship) {
            return 0L;
        }
    };
}
