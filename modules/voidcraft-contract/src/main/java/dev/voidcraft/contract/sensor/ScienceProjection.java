package dev.voidcraft.contract.sensor;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One observer's whole Science picture for one tick: their disclosed contacts, their own scan
 * progress on each, and — only when they hold one — their designated firing solution.
 *
 * <p>The three parts are bundled rather than sent as three independent streams because they are
 * always read together by the same console and must never disagree about which tick they describe.
 * {@link #progress} is a narrowing of {@link #knowledge}'s own contacts (every entry is one this
 * observer's own {@code ScienceProjector} produced from a contact they already hold), and
 * {@link #solution} is present only for the observer who actually holds the designation it
 * describes — {@code TargetSolutionProjection}'s own javadoc is the reason nothing here can name a
 * target or component.
 *
 * @param knowledge the observer's disclosed contact set
 * @param progress scan progress for the projectable contacts in {@code knowledge}
 * @param solution this observer's own designated firing solution, empty when they hold none
 */
public record ScienceProjection(
        KnowledgeProjection knowledge,
        List<ScanProgressProjection> progress,
        Optional<TargetSolutionProjection> solution) {

    public ScienceProjection {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(progress, "progress");
        Objects.requireNonNull(solution, "solution");
        progress = List.copyOf(progress);
        if (progress.size() > ContactPayloadCodec.MAXIMUM_CONTACTS) {
            throw new IllegalArgumentException(
                    "progress count is outside the permitted range, got " + progress.size());
        }
    }
}
