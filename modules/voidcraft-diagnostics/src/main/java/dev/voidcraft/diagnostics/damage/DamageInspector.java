package dev.voidcraft.diagnostics.damage;

import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageQueueMetrics;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic inspection of the last committed damage plan and admission metrics.
 *
 * <p>The inspection never lists every affected cell. It reports counts, energy, partition, and
 * a small number of summary phrases.
 */
@CalledOn(ThreadRole.GAME)
public final class DamageInspector {

    private static final int MAX_PHRASES = 8;

    private final DamagePipeline pipeline;

    /**
     * @param pipeline the live pipeline
     */
    public DamageInspector(DamagePipeline pipeline) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
    }

    /**
     * Inspects one ship's last commit and queue.
     *
     * @param ship the ship
     * @return the inspection, empty when the pipeline is bound to a different ship
     */
    public Optional<ShipInspection> inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!pipeline.hull().handle().ship().equals(ship)) {
            return Optional.empty();
        }
        List<String> phrases = new ArrayList<>(MAX_PHRASES);
        phrases.add("occupied=" + pipeline.hull().occupiedCount());
        phrases.add("samples=" + pipeline.hull().sampleCount());
        DamageQueueMetrics metrics = pipeline.admission().metrics();
        phrases.add("admitted=" + metrics.admitted()
                + ":units=" + metrics.unitsUsed()
                + ":deferred=" + metrics.deferred()
                + ":serverDeferred=" + metrics.serverDeferred()
                + ":truncated=" + metrics.truncated()
                + ":rateLimited=" + metrics.rateLimited());
        phrases.add("serverUnits=" + pipeline.admission().serverBudget().unitsUsed()
                + "/" + pipeline.admission().serverBudget().unitsPerTick());
        pipeline.lastCommit().ifPresent(commit -> phrases.add(summarize(commit)));
        pipeline.lastSplit().ifPresent(split -> phrases.add(summarize(split)));
        List<String> bounded = phrases.size() > MAX_PHRASES
                ? List.copyOf(phrases.subList(0, MAX_PHRASES))
                : List.copyOf(phrases);
        return Optional.of(new ShipInspection(
                ship,
                bounded,
                pipeline.lastCommit(),
                metrics));
    }

    private static String summarize(DamageCommit commit) {
        DamagePlan plan = commit.plan();
        return "commit:seq=" + plan.sequence()
                + ":units=" + plan.mutationUnits()
                + ":incoming=" + plan.energy().incoming()
                + ":residual=" + plan.energy().residual()
                + ":partition=" + plan.partition()
                + ":truncated=" + plan.truncated()
                + ":secondaries=" + plan.secondaryProposals().size()
                + ":topics=" + commit.topics().size();
    }

    private static String summarize(SplitObservation split) {
        return "split:" + split.verdict()
                + ":visited=" + split.cellsVisited()
                + ":budget=" + split.visitBudget();
    }

    /**
     * Bounded per-ship inspection payload.
     *
     * @param ship the ship
     * @param phrases diagnostic phrases, at most eight
     * @param lastCommit the last committed plan, if any
     * @param queue admission metrics for the current tick
     */
    public record ShipInspection(
            ShipKey ship,
            List<String> phrases,
            Optional<DamageCommit> lastCommit,
            DamageQueueMetrics queue) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(phrases, "phrases");
            Objects.requireNonNull(lastCommit, "lastCommit");
            Objects.requireNonNull(queue, "queue");
            phrases = List.copyOf(phrases);
            if (phrases.size() > MAX_PHRASES) {
                throw new IllegalArgumentException("inspection is bounded to " + MAX_PHRASES + " phrases");
            }
        }
    }
}
