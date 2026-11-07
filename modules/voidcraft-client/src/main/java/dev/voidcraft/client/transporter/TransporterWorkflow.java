package dev.voidcraft.client.transporter;

import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Where an operator is in a transport and what to do next (the owner's playtest: detect, select, inspect, choose,
 * lock, energize), read from the console's view alone. It decides nothing: every step is the server's, and this only
 * says which one the view shows and the next key that moves it on, including a shield face in the beam's way before
 * ENERGIZE is pressed, which the view's shield path already shows.
 */
public final class TransporterWorkflow {

    /** The steps, in order. */
    public enum Step {
        /** Choose where to: a ship her sensors hold, a station, a beacon, open space or a pad of her own. */
        SELECT,
        /** Choose where on her: a pad, or a landing site. */
        CHOOSE,
        /** Lock on. */
        LOCK,
        /** Energize. */
        ENERGIZE,
        /** The transport is under way. */
        BEAM;

        /** @return its number, from 1 */
        public int number() {
            return ordinal() + 1;
        }
    }

    /**
     * What the console shows.
     *
     * @param step the step, empty when the installation cannot transport at all (offline or on standby)
     * @param hint the translation key of the next action
     * @param args its arguments
     */
    public record Guide(Optional<Step> step, String hint, List<Object> args) {

        public Guide {
            Objects.requireNonNull(step, "step");
            Objects.requireNonNull(hint, "hint");
            args = List.copyOf(args);
        }
    }

    private static final Set<TransportStage> BEAMING = EnumSet.of(TransportStage.ENERGIZING,
            TransportStage.DEMATERIALIZING, TransportStage.COMMIT, TransportStage.MATERIALIZING,
            TransportStage.COMPLETING);

    private static final String PREFIX = "screen.voidcraft.transporter.workflow.";

    private TransporterWorkflow() {
    }

    /**
     * @param view the console's view
     * @return the step it shows and the next action
     */
    public static Guide of(TransporterConsoleView view) {
        Objects.requireNonNull(view, "view");
        if (!view.bound() || !view.online()) {
            return new Guide(Optional.empty(), PREFIX + "offline", List.of());
        }
        if (view.standby()) {
            return new Guide(Optional.empty(), PREFIX + "standby", List.of());
        }
        Optional<TransportStage> stage = view.stage();
        if (stage.filter(BEAMING::contains).isPresent()) {
            return guide(Step.BEAM, "beam");
        }
        if (stage.filter(each -> each == TransportStage.LOCKED).isPresent()) {
            if (view.selfCountdownTicks() >= 0) {
                return new Guide(Optional.of(Step.ENERGIZE), PREFIX + "countdown",
                        List.of((view.selfCountdownTicks() + 19) / 20));
            }
            return guide(Step.ENERGIZE, pathShut(view) ? "window" : "energize");
        }
        if (stage.filter(each -> each == TransportStage.LOCKING).isPresent()) {
            return guide(Step.LOCK, view.lockPermille() < 750 ? "lock_short" : "locking");
        }
        if (stage.isPresent() || somewhereChosen(view)) {
            if (!landingChosen(view)) {
                return guide(Step.CHOOSE, view.stations().rows().stream()
                        .anyMatch(TransporterConsoleView.StationRow::chosen) ? "choose_station" : "choose");
            }
            return guide(Step.LOCK, pathShut(view) ? "lock_window" : "lock");
        }
        long others = view.ships().stream()
                .filter(row -> row.relation() != TransporterConsoleView.Relation.OWN).count();
        long choosable = view.ships().stream().filter(row -> row.relation() != TransporterConsoleView.Relation.OWN
                && row.unavailable().isEmpty()).count();
        if (others == 0) {
            return guide(Step.SELECT, "detect");
        }
        return guide(Step.SELECT, choosable == 0 ? "select_none" : "select");
    }

    /**
     * @param view the console's view
     * @return whether the shield path the view shows crosses a face that is shut
     */
    public static boolean pathShut(TransporterConsoleView view) {
        TransporterConsoleView.ShieldPath path = view.path();
        return path.exit() >= 0 && !path.exitOpen() || path.entry() >= 0 && !path.entryOpen();
    }

    private static boolean somewhereChosen(TransporterConsoleView view) {
        return view.target() != 0 || view.destination() >= 0 || view.deployment().chosen()
                || view.stations().rows().stream().anyMatch(TransporterConsoleView.StationRow::chosen)
                || view.beacons().stream().anyMatch(TransporterConsoleView.BeaconRow::chosen);
    }

    private static boolean landingChosen(TransporterConsoleView view) {
        if (view.deployment().chosen() || view.beacons().stream().anyMatch(TransporterConsoleView.BeaconRow::chosen)) {
            return true;
        }
        if (view.stations().rows().stream().anyMatch(TransporterConsoleView.StationRow::chosen)) {
            return view.stations().selectedSite() >= 0;
        }
        if (view.target() != 0) {
            return view.targetPads() > 0 || view.selectedMarker() >= 0;
        }
        return view.destination() >= 0 || view.selectedMarker() >= 0;
    }

    private static Guide guide(Step step, String hint) {
        return new Guide(Optional.of(step), PREFIX + hint, List.of());
    }
}
