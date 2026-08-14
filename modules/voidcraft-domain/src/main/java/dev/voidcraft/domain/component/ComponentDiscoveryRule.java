package dev.voidcraft.domain.component;

import dev.voidcraft.model.block.BlockSample;

/** Constructs component registry input from one authoritative block sample. */
@FunctionalInterface
public interface ComponentDiscoveryRule {

    /**
     * Builds the component represented by {@code sample}.
     *
     * @param sample non-air sample whose type was registered with this rule
     * @return registry input whose placement must name the sampled cell
     */
    DiscoveredComponent discover(BlockSample sample);
}
