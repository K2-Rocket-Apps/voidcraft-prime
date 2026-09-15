package dev.voidcraft.client.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Pure derivation behind the Science HUD: joining one observer's disclosed contacts with their own
 * scan progress, and reading their own designated solution — nothing here touches rendering, so it
 * is exercised directly rather than through a real screen.
 */
public final class ScienceHudPresentation {

    private ScienceHudPresentation() {
    }

    /**
     * One contact's base picture, joined with its own scan progress.
     *
     * @param token the observer's opaque handle on the contact
     * @param confidencePermille how far the disclosed values may have drifted
     * @param ageTicks ticks since the observation these values came from
     * @param factCount how many facts are disclosed about this contact
     * @param tier the depth currently held
     * @param deepestReachable the deepest tier this observer's own arrays can ever earn
     * @param progressPermille how far towards the next tier this observer is, 0 to 1000
     * @param uncertaintyBand which band the plot's uncertainty falls in
     * @param uncertaintyBandCount how many bands the scale has
     */
    public record ContactRow(
            ContactToken token,
            int confidencePermille,
            int ageTicks,
            int factCount,
            ScanTier tier,
            ScanTier deepestReachable,
            int progressPermille,
            int uncertaintyBand,
            int uncertaintyBandCount) {
    }

    /**
     * The observer's own designated firing solution.
     *
     * @param qualityPermille what guidance can do with it, 0 to 1000
     * @param ageTicks how old the observation behind it is
     * @param hasSubsystem whether a subsystem, rather than the whole hull, is designated
     * @param staleSubsystem whether the designated subsystem's analysis has aged past its window
     */
    public record SolutionRow(int qualityPermille, int ageTicks, boolean hasSubsystem, boolean staleSubsystem) {
    }

    /**
     * Every contact this observer holds, joined with its own scan progress.
     *
     * <p>A contact with no matching progress entry is omitted rather than shown with a guessed
     * progress — {@code ScienceProjector} produces one progress entry per projectable contact, so
     * a missing entry means the report itself is inconsistent, and the HUD is not the place to
     * paper over that.
     *
     * @param report the observer's whole Science picture
     * @return one row per contact that has a matching progress entry
     */
    public static List<ContactRow> rowsOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        List<ContactRow> rows = new ArrayList<>(report.knowledge().contacts().size());
        for (ContactProjection contact : report.knowledge().contacts()) {
            progressFor(report, contact.token()).ifPresent(progress -> rows.add(new ContactRow(
                    contact.token(),
                    contact.confidence().permille(),
                    contact.ageTicks(),
                    contact.fields().size(),
                    progress.tier(),
                    progress.deepestReachable(),
                    progress.progressPermille(),
                    progress.uncertaintyBand(),
                    progress.uncertaintyBandCount())));
        }
        return List.copyOf(rows);
    }

    /**
     * This observer's own designated solution, if they hold one.
     *
     * @param report the observer's whole Science picture
     * @return the solution row, empty when nothing is designated
     */
    public static Optional<SolutionRow> solutionRowOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        return report.solution().map(solution -> new SolutionRow(
                solution.qualityPermille(),
                solution.ageTicks(),
                solution.subsystemIndex().isPresent(),
                solution.staleSubsystem()));
    }

    private static Optional<ScanProgressProjection> progressFor(ScienceProjection report, ContactToken token) {
        for (ScanProgressProjection progress : report.progress()) {
            if (progress.contact().equals(token)) {
                return Optional.of(progress);
            }
        }
        return Optional.empty();
    }
}
