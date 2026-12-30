package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.tractor.TractorEmitterPhase;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Tractor v2's group arithmetic (plan 3.2), pure: which emitters a group takes first, how many beams it needs,
 * and each beam's share of the pull.
 */
public final class TractorGroupPlanner {

    private TractorGroupPlanner() {
    }

    /**
     * An emitter a group could take.
     *
     * @param key the component key, the last tie-break
     * @param phase where its cycle stands
     * @param warmOnTarget whether it is WARM on this group's hull
     * @param distanceMetres from the emitter to the hull's held point
     * @param heat its heat
     * @param capNewtons what it could pull with now
     */
    public record Candidate(long key, TractorEmitterPhase phase, boolean warmOnTarget, double distanceMetres,
            double heat, double capNewtons) {
        public Candidate {
            Objects.requireNonNull(phase, "phase");
        }

        int tier() {
            if (phase == TractorEmitterPhase.WARM && warmOnTarget) {
                return 0;
            }
            if (phase == TractorEmitterPhase.READY) {
                return 1;
            }
            return phase == TractorEmitterPhase.COLD ? 2 : 3;
        }
    }

    private static final Comparator<Candidate> ORDER = Comparator.comparingInt(Candidate::tier)
            .thenComparingDouble(Candidate::distanceMetres)
            .thenComparingDouble(Candidate::heat)
            .thenComparingLong(Candidate::key);

    /**
     * Ranks candidates: WARM on this hull, then READY, then COLD, then anything else; then the nearest, the coolest
     * and the lowest key.
     *
     * @param candidates the eligible emitters
     * @return a new list, best first
     */
    public static List<Candidate> rank(List<Candidate> candidates) {
        List<Candidate> ranked = new ArrayList<>(candidates);
        ranked.sort(ORDER);
        return ranked;
    }

    /**
     * The fewest beams, taken best first, whose combined cap covers the need with headroom:
     * the smallest {@code n} with {@code need <= headroom * (cap_1 + ... + cap_n)}, at least 1, at most
     * {@code min(caps.length, max)}.
     *
     * @param needNewtons what the hull asks of the group
     * @param capsRanked each candidate's cap, best first
     * @param headroom the share of the combined cap the need may use, {@code (0, 1]}
     * @param max the most beams on one hull
     * @return how many to link; 0 only when there is nobody
     */
    public static int linkedCount(double needNewtons, double[] capsRanked, double headroom, int max) {
        int limit = Math.min(capsRanked.length, max);
        if (limit <= 0) {
            return 0;
        }
        double sum = 0.0;
        for (int index = 0; index < limit; index++) {
            sum += Math.max(0.0, capsRanked[index]);
            if (needNewtons <= headroom * sum) {
                return index + 1;
            }
        }
        return limit;
    }

    /**
     * Each beam's share of the group's pull: its cap over the sum, so the group pulls like one beam with the
     * combined cap. With no cap anywhere yet the shares are equal.
     *
     * @param caps each linked beam's cap
     * @return the shares, adding to one
     */
    public static double[] shares(double[] caps) {
        double[] shares = new double[caps.length];
        double sum = 0.0;
        for (double cap : caps) {
            sum += Math.max(0.0, cap);
        }
        for (int index = 0; index < caps.length; index++) {
            shares[index] = sum > 0.0 ? Math.max(0.0, caps[index]) / sum : 1.0 / caps.length;
        }
        return shares;
    }

    /**
     * A beam's strain just after another beam of its group snapped (plan 3.3 step 7): the gain since the last tick is
     * scaled by {@code factor}, so the others do not follow it off one after another; strain that falls is not.
     *
     * @param before the strain last tick
     * @param after the strain this tick's step gives
     * @param factor {@link dev.voidcraft.model.tractor.TractorTuning#ANTI_CASCADE_STRAIN_FACTOR}
     * @return the strain to keep
     */
    public static double damped(double before, double after, double factor) {
        return after > before ? before + (after - before) * factor : after;
    }
}
