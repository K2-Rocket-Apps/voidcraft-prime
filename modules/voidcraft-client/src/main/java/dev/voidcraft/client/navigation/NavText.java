package dev.voidcraft.client.navigation;

import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Helm map as words (ADR-0169 D7): the text alternative to the drawn map, line for line what the map shows, and
 * every unit and frame named. The screen's list view draws these lines; a screen reader is narrated them; a test
 * reads them. Nothing here knows more than the view: an unknown field says "unknown", a suspected one "suspected".
 */
public final class NavText {

    /** Metres in one light-year (IAU). */
    public static final double METRES_PER_LIGHT_YEAR = 9_460_730_472_580_800.0;

    private NavText() {
    }

    /**
     * @param metres a distance
     * @param frame its frame
     * @return it, in the frame's natural unit
     */
    public static String distance(double metres, NavMapView.Frame frame) {
        return frame == NavMapView.Frame.CELESTIAL ? lightYears(metres) : worldMetres(metres);
    }

    /**
     * @param metres a leg's distance
     * @param frame the leg's frame
     * @return it, in the frame's natural unit
     */
    public static String distance(double metres, DistanceFrame frame) {
        return frame == DistanceFrame.CELESTIAL_METRES ? lightYears(metres) : worldMetres(metres);
    }

    private static String lightYears(double metres) {
        double ly = metres / METRES_PER_LIGHT_YEAR;
        return ly >= 10 ? String.format(Locale.ROOT, "%.1f ly", ly) : String.format(Locale.ROOT, "%.2f ly", ly);
    }

    private static String worldMetres(double metres) {
        if (metres >= 10_000) {
            return String.format(Locale.ROOT, "%,.0f km", metres / 1000.0);
        }
        if (metres >= 1_000) {
            return String.format(Locale.ROOT, "%.1f km", metres / 1000.0);
        }
        return String.format(Locale.ROOT, "%.0f m", metres);
    }

    /**
     * @param seconds a duration
     * @return it, in hours, minutes and seconds
     */
    public static String duration(long seconds) {
        if (seconds >= 3600) {
            return String.format(Locale.ROOT, "%d h %02d min", seconds / 3600, seconds % 3600 / 60);
        }
        if (seconds >= 60) {
            return String.format(Locale.ROOT, "%d min %02d s", seconds / 60, seconds % 60);
        }
        return seconds + " s";
    }

    /**
     * @param frame a view's frame
     * @param worldScale its world scale
     * @return what the frame is, in words
     */
    public static String frame(NavMapView.Frame frame, long worldScale) {
        return switch (frame) {
            case CELESTIAL -> "frame: celestial registry, light-years from the focus";
            case SPACE -> "frame: voidcraft:space world metres from the focus" + (worldScale > 0
                    ? String.format(Locale.ROOT, ", 1 world m = %,d m", worldScale) : "");
            case SURFACE_CHART -> "frame: surface charts, metres from each face's centre";
        };
    }

    /**
     * @param level a chart level
     * @return it, as the map says it
     */
    public static String level(ChartLevel level) {
        return switch (level) {
            case UNCHARTED -> "uncharted";
            case CHARTED -> "charted, not surveyed";
            case SURVEYED -> "surveyed";
            case RESOLVED -> "surveyed, resolved";
        };
    }

    /**
     * @param mode a leg mode
     * @return it, as the map says it
     */
    public static String mode(LegMode mode) {
        return mode.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /**
     * @param fault why there is no route
     * @return it, as the map says it
     */
    public static String fault(RouteFault fault) {
        return switch (fault) {
            case NO_ORIGIN -> "no route: the ship is not in a charted system or surface world";
            case UNKNOWN_DESTINATION -> "no route: not a charted place";
            case NO_ROUTE -> "no route: no charted way there, or every way is blocked";
            case SEARCH_LIMIT -> "no route within the planner's budget";
            case ALREADY_THERE -> "the ship is already there";
            case NEEDS_TRANSWARP -> "no route: the way there is a Transwarp lane, and she has no working"
                    + " Transwarp core";
        };
    }

    /**
     * @param feature a disclosed feature
     * @return it, as the map says it
     */
    public static String feature(DisclosedFeature feature) {
        String category = feature.category().name().toLowerCase(Locale.ROOT);
        return feature.state() == KnowledgeState.UNCERTAIN ? "suspected " + category + " (unidentified)"
                : category + ": " + feature.label() + ", severity " + feature.severity() + "/5"
                        + (feature.blocking() ? ", blocks the way" : "");
    }

    /**
     * The whole view as lines, in the order a reader meets it: where, what is here, what is selected, the routes
     * compared, and the confirmed route.
     *
     * @param view the view
     * @return the lines
     */
    public static List<String> lines(NavMapView view) {
        List<String> lines = new ArrayList<>();
        StringBuilder crumbs = new StringBuilder();
        for (NavMapView.Place place : view.breadcrumb()) {
            crumbs.append(place.name()).append(" > ");
        }
        lines.add(crumbs + view.focus().name() + " (" + tier(view.focus()) + ")");
        lines.add(frame(view.frame(), view.worldScale()));
        view.shipPlace().ifPresent(place -> lines.add("ship: at " + place.name()));
        lines.add(view.children().size() + " charted here" + (view.pages() > 1 ? ", page " + (view.page() + 1)
                + " of " + view.pages() : ""));
        for (NavMapView.MapNode node : view.children()) {
            double from = Math.hypot(node.at().x(), node.at().z());
            lines.add("- " + node.place().name() + " (" + tier(node.place()) + "), " + level(node.place().level())
                    + (view.frame() == NavMapView.Frame.SURFACE_CHART ? ", face " + node.face().map(Enum::name)
                            .orElse("?") : node.ringMetres() > 0 ? ", ring " + worldMetres(node.ringMetres())
                            : ", " + distance(from, view.frame()) + " from centre")
                    + hazards(node) + node.security().map(level -> ", security "
                            + level.name().toLowerCase(Locale.ROOT)).orElse("")
                    + (node.browsable() ? ", has more inside" : ""));
        }
        for (NavMapView.MapLane lane : view.lanes()) {
            lines.add("lane: " + view.children().get(lane.from()).place().name() + " to "
                    + view.children().get(lane.to()).place().name() + ", " + level(lane.level())
                    + (lane.blocked() ? ", blocked" : "")
                    + (lane.requiredDrive().isPresent() ? ", " + laneDrive(lane) : ""));
        }
        view.selection().ifPresent(selection -> selection(lines, selection));
        view.confirmed().ifPresent(confirmed -> {
            lines.add("confirmed route to " + confirmed.destination().name() + " (" + confirmed.preference().name()
                    .toLowerCase(Locale.ROOT) + "): " + confirmed.status().name().toLowerCase(Locale.ROOT)
                    + (confirmed.status() == dev.voidcraft.model.navigation.PlanStatus.STALE ? ", "
                            + confirmed.reason().name().toLowerCase(Locale.ROOT).replace('_', ' ')
                            + "; plan it again" : "") + ", " + duration(confirmed.seconds()));
            confirmed.legs().forEach(leg -> lines.add("  " + leg(leg)));
        });
        return lines;
    }

    /**
     * ADR-0194: the drive a lane needs, as the map says it.
     *
     * @param lane a lane on the map
     * @return {@code "Transwarp only"} for a lane only Transwarp flies; empty for a lane any drive flies
     */
    public static String laneDrive(NavMapView.MapLane lane) {
        return lane.requiredDrive().map(kind -> kind.name().charAt(0)
                + kind.name().substring(1).toLowerCase(Locale.ROOT) + " only").orElse("");
    }

    private static void selection(List<String> lines, NavMapView.Selection selection) {
        lines.add("selected: " + selection.place().name() + " (" + tier(selection.place()) + "), "
                + level(selection.place().level()));
        lines.add("  security: " + (selection.securityState() == KnowledgeState.KNOWN
                ? selection.security().orElseThrow().name().toLowerCase(Locale.ROOT) : "unknown")
                + "; faction: " + selection.faction().orElse("unknown"));
        if (selection.features().isEmpty()) {
            lines.add("  hazards, obstacles, anomalies: " + (selection.place().level() == ChartLevel.SURVEYED
                    ? "none detected" : "unknown until surveyed"));
        }
        selection.features().forEach(feature -> lines.add("  " + feature(feature)));
        if (!selection.routable()) {
            lines.add("  not a place a route ends; open it to look inside");
        }
        for (NavMapView.RouteOption option : selection.options()) {
            String name = option.preference().name().toLowerCase(Locale.ROOT);
            if (option.fault().isPresent()) {
                lines.add("  " + name + ": " + fault(option.fault().get()));
                continue;
            }
            lines.add("  " + name + ": " + option.legs().size() + " legs, " + duration(option.seconds())
                    + (option.warpRequired() ? ", warp required" : ", no warp")
                    + (option.energyJoules().isPresent() ? String.format(Locale.ROOT, ", %.2f GJ",
                            option.energyJoules().getAsDouble() / 1e9) : ""));
            option.legs().forEach(leg -> lines.add("    " + leg(leg)));
        }
    }

    /**
     * @param leg a leg
     * @return it, as the map says it
     */
    public static String leg(NavMapView.Leg leg) {
        return mode(leg.mode()) + " to " + leg.to().name() + ", " + distance(leg.distanceMetres(), leg.frame())
                + ", " + duration(leg.seconds()) + (leg.to().level() == ChartLevel.SURVEYED ? ""
                        : ", unsurveyed") + (leg.knownFeatures() > 0 ? ", " + leg.knownFeatures() + " known hazard"
                        + (leg.knownFeatures() == 1 ? "" : "s") : "") + (leg.suspectedFeatures() > 0 ? ", "
                        + leg.suspectedFeatures() + " suspected" : "");
    }

    private static String hazards(NavMapView.MapNode node) {
        if (node.place().level() != ChartLevel.SURVEYED) {
            return ", hazards unknown";
        }
        if (node.knownFeatures() == 0 && node.suspectedFeatures() == 0) {
            return "";
        }
        return ", " + node.knownFeatures() + " known, " + node.suspectedFeatures() + " suspected";
    }

    private static String tier(NavMapView.Place place) {
        return place.tier().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
