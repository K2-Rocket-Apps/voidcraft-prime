package dev.voidcraft.domain.component;

import dev.voidcraft.model.block.BlockSample;
import java.util.Optional;

/** Constructs component registry input from one authoritative block sample. */
@FunctionalInterface
public interface ComponentDiscoveryRule {

    /**
     * Builds the component represented by {@code sample}, or refuses it.
     *
     * <p><b>A rule may refuse.</b> Returning an empty result means "this sample authors nothing",
     * and discovery then treats the cell exactly as it treats a block with no rule at all: any
     * component it previously managed there is removed. Issue #130 is why the option exists.
     * {@code ThrusterTypes} registers both actuator types with
     * {@code ComponentTypeDescriptor.withRequiredExtension}, so an actuator without a rating is
     * not an actuator — and a thruster block sampled without a facing has no ship-local thrust
     * axis to give one. Refusing is the honest answer; authoring a default-oriented actuator
     * would put thrust on an axis nobody chose, and throwing would take the whole discovery pass
     * down over one bad block.
     *
     * <p>A refusal is a routine answer, not a fault: it must be cheap, deterministic, and
     * side-effect free, because discovery re-evaluates the same cell on every revalidation.
     *
     * @param sample non-air sample whose type was registered with this rule
     * @return registry input whose placement must name the sampled cell, or empty to refuse
     */
    Optional<DiscoveredComponent> discover(BlockSample sample);
}
