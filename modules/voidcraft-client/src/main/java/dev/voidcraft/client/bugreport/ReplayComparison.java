package dev.voidcraft.client.bugreport;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What a replay observed against what the original observed (ADR-0159 D7), action by action.
 *
 * <p>Actions are paired by position among the replayable actions, which is the order the runner performs them in.
 * Each pair's chain signatures are compared: {@code MATCH} when equal, {@code DIVERGED} when not, {@code UNOBSERVED}
 * when the replay never performed that action. The verdict never says deterministic: it names the conditions it
 * could not verify.
 *
 * @param rows one per original action
 * @param gaps the conditions under which the comparison holds that nobody verified
 */
public record ReplayComparison(List<Row> rows, List<String> gaps) {

    /** The verdict of one action. */
    public enum Verdict {
        MATCH,
        DIVERGED,
        UNOBSERVED
    }

    /**
     * One action's comparison.
     *
     * @param index 1-based step
     * @param action the action in words
     * @param verdict match, diverged or unobserved
     * @param expected the original's chain
     * @param observed the replay's chain
     */
    public record Row(int index, String action, Verdict verdict, List<String> expected, List<String> observed) {
    }

    /** Compares a replay with its original. */
    public static ReplayComparison compare(BugRecording original, BugRecording replay) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(replay, "replay");
        List<OutcomeChains.Chain> expected = OutcomeChains.of(original);
        List<OutcomeChains.Chain> observed = OutcomeChains.of(replay);
        List<Row> rows = new ArrayList<>();
        for (OutcomeChains.Chain chain : expected) {
            String action = BugReportText.describe(chain.action(), chain.pressed());
            if (chain.index() > observed.size()) {
                rows.add(new Row(chain.index(), action, Verdict.UNOBSERVED, chain.signature(), List.of()));
                continue;
            }
            OutcomeChains.Chain replayed = observed.get(chain.index() - 1);
            boolean same = replayed.action().kind().equals(chain.action().kind())
                    && replayed.signature().equals(chain.signature());
            rows.add(new Row(chain.index(), action, same ? Verdict.MATCH : Verdict.DIVERGED, chain.signature(),
                    replayed.signature()));
        }
        List<String> gaps = new ArrayList<>(BugReportText.gaps(original));
        if (!replay.hasServerTrace()) {
            gaps.add(0, "The replay received no server trace, so nothing it observed can match a server outcome.");
        }
        return new ReplayComparison(List.copyOf(rows), List.copyOf(gaps));
    }

    /** How many rows matched. */
    public long matched() {
        return rows.stream().filter(row -> row.verdict() == Verdict.MATCH).count();
    }

    /** The comparison as Markdown. */
    public String markdown(String originalId, String replayId) {
        StringBuilder out = new StringBuilder();
        out.append("# Replay comparison\n\n");
        out.append("- Original: ").append(originalId).append('\n');
        out.append("- Replay: ").append(replayId).append("\n\n");
        out.append("Observed outcome chains matched on ").append(matched()).append(" of ").append(rows.size())
                .append(" actions on this run.\n\n");
        out.append("**Determinism: not claimed.** A match on one run is evidence that the steps reproduce the")
                .append(" outcome, not proof that it always happens. Not verified:\n\n");
        for (String gap : gaps) {
            out.append("- ").append(gap).append('\n');
        }
        out.append('\n');
        for (Row row : rows) {
            out.append(row.index()).append(". ").append(row.verdict()).append(" - ").append(row.action())
                    .append('\n');
            if (row.verdict() != Verdict.MATCH) {
                out.append("   - expected: ").append(row.expected().isEmpty() ? "(no server outcome)"
                        : String.join(" | ", row.expected())).append('\n');
                out.append("   - observed: ").append(row.observed().isEmpty() ? "(no server outcome)"
                        : String.join(" | ", row.observed())).append('\n');
            }
        }
        return out.toString();
    }
}
