package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Assembles what the server knows about one ship, from the subsystems that authoritatively know it.
 *
 * <p>The assembler owns no facts. It holds the candidate's position, velocity, and size — which
 * the sweep just measured — and then hands the builder to each {@link ShipTruthContributor} in
 * turn. Every disclosed number therefore traces to a live authoritative read, which is what the
 * issue means by discovering subsystem data "from physical indexed state" rather than from a
 * sensor-only mirror that could drift.
 *
 * <p>What is absent is as deliberate as what is present. This issue ships the two contributors
 * whose sources exist and are safe to read here: physical components and the shield bank.
 * {@code HULL_INTEGRITY_BAND}, {@code CARGO_MANIFEST}, {@code CREW_COUNT}, and
 * {@code INTERNAL_LAYOUT} get no contributor, for three different reasons worth stating rather
 * than leaving to inference. There is no cargo system yet, so a manifest would be invented. There
 * is no per-ship hull integrity aggregate yet, and building one inside a sensor issue would be the
 * unrelated scope AGENTS.md forbids. And compartment layout is already behind
 * {@code PermissionedCompartmentInspector} precisely because interior layout is what an enemy must
 * not be able to ask for — so {@code INTERNAL_LAYOUT} has to arrive through that permission
 * boundary rather than around it. Per ADR-0031 Decision D3, a field with no contributor discloses
 * nothing at all, which is the correct answer in all four cases and not a silently reduced one.
 */
public final class PhysicalTruthAssembler {

    private final List<ShipTruthContributor> contributors;

    /**
     * @param contributors the subsystems that describe a ship, in the order they contribute
     */
    public PhysicalTruthAssembler(List<ShipTruthContributor> contributors) {
        Objects.requireNonNull(contributors, "contributors");
        this.contributors = List.copyOf(contributors);
    }

    /**
     * The production assembly: physical components and the shield bank.
     *
     * @param components the component contributor
     * @param shields the shield contributor
     * @return the assembler
     */
    public static PhysicalTruthAssembler of(
            ComponentTruthContributor components, ShieldTruthContributor shields) {
        return new PhysicalTruthAssembler(List.of(
                Objects.requireNonNull(components, "components"),
                Objects.requireNonNull(shields, "shields")));
    }

    /**
     * The production assembly with Issue #312's combat status: physical components, the shield bank,
     * and whether each ship is still in the fight.
     *
     * @param components the component contributor
     * @param shields the shield contributor
     * @param combat the combat status contributor
     * @return the assembler
     */
    public static PhysicalTruthAssembler of(
            ComponentTruthContributor components, ShieldTruthContributor shields, CombatStatusTruthContributor combat) {
        return new PhysicalTruthAssembler(List.of(
                Objects.requireNonNull(components, "components"),
                Objects.requireNonNull(shields, "shields"),
                Objects.requireNonNull(combat, "combat")));
    }

    Optional<SurveyRegion.Partition> partitionOf(ShipKey ship) {
        for (ShipTruthContributor contributor : contributors) {
            if (contributor instanceof ShieldTruthContributor shields) {
                return shields.partitionOf(ship);
            }
        }
        return Optional.empty();
    }

    /**
     * Everything the server knows about one candidate that this sweep could disclose.
     *
     * @param candidate the ship, with the kinematics the sweep measured
     * @param deepest the deepest tier any observer earned against it this sweep
     * @return its truth
     */
    public ShipTruth assemble(SensorCandidate candidate, ScanTier deepest) {
        return assemble(candidate, deepest, Optional.empty());
    }

    ShipTruth assemble(SensorCandidate candidate, ScanTier deepest, Optional<ComponentTruthContributor.Scan> scan) {
        Objects.requireNonNull(candidate, "candidate");
        Objects.requireNonNull(deepest, "deepest");
        ShipKey ship = candidate.ship();
        ShipTruth.Builder builder = ShipTruth.of(
                ship, candidate.position(), candidate.velocity(), candidate.sizeMetres());
        for (ShipTruthContributor contributor : contributors) {
            if (contributor instanceof ComponentTruthContributor components && scan.isPresent()) {
                components.contribute(scan.get(), deepest, builder);
            } else {
                contributor.contribute(ship, deepest, builder);
            }
        }
        return builder.build();
    }
}
