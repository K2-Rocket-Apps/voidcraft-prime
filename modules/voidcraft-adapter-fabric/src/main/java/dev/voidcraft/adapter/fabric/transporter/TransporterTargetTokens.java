package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.model.transporter.LandingMarkerReason;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What the ship computer may choose as a transporter target (plan section 17.2, ADR-0152 Amendment 25): the console's
 * own view as tokens with labels, never a coordinate or a ship's key. A token is pressed as the console key its row
 * is, so the computer can choose only what the console offers, and is refused where a click would be.
 */
public final class TransporterTargetTokens {

    /**
     * One thing the console offers.
     *
     * @param token what to pass back to choose it, such as {@code ship 2} or {@code marker 5}
     * @param label what it is, in the console's words
     * @param unavailable why it cannot be chosen now, empty when it can
     */
    public record Target(String token, String label, Optional<String> unavailable) {

        public Target {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(unavailable, "unavailable");
        }
    }

    private TransporterTargetTokens() {
    }

    /**
     * @param view the console's view
     * @return the ships, the chosen ship's landing markers, the stations, the chosen station's sites and the beacons
     */
    public static List<Target> of(TransporterConsoleView view) {
        Objects.requireNonNull(view, "view");
        List<Target> out = new ArrayList<>();
        for (int i = 0; i < view.ships().size(); i++) {
            TransporterConsoleView.ShipRow row = view.ships().get(i);
            StringBuilder label = new StringBuilder(switch (row.relation()) {
                case OWN -> "this ship";
                case FRIENDLY -> "friendly ship";
                case HOSTILE -> "hostile ship";
            });
            if (row.bearingDegrees() >= 0) {
                label.append(String.format(Locale.ROOT, ", bearing %03d", row.bearingDegrees()));
                if (row.bearingSpanDegrees() > 0) {
                    label.append(" give or take ").append(row.bearingSpanDegrees() / 2);
                }
            }
            if (row.distanceMetres() >= 0) {
                label.append(", ").append(row.distanceMetres()).append(" m");
            } else if (row.rangeBands() > 0) {
                label.append(", range band ").append(row.rangeBand() + 1).append(" of ").append(row.rangeBands());
            }
            if (row.chosen()) {
                label.append(" (chosen)");
            }
            out.add(new Target("ship " + (i + 1), label.toString(),
                    row.unavailable().map(TransporterTargetTokens::why)));
        }
        for (int i = 0; i < view.markers().size(); i++) {
            TransporterConsoleView.Marker marker = view.markers().get(i);
            String room = marker.room() >= 0 && marker.room() < view.rooms().size() ? view.rooms().get(marker.room())
                    : "unnamed room";
            Optional<String> reason = LandingMarkerReason.of(marker.reasons()).stream().findFirst()
                    .map(found -> found.name().toLowerCase(Locale.ROOT).replace('_', ' '));
            String colour = marker.colour().name().toLowerCase(Locale.ROOT);
            out.add(new Target("marker " + (i + 1), "landing site in " + room + ", " + colour
                    + (marker.id() == view.selectedMarker() ? " (chosen)" : ""),
                    "red".equals(colour) ? Optional.of(reason.orElse("blocked")) : Optional.empty()));
        }
        for (int i = 0; i < view.stations().rows().size(); i++) {
            TransporterConsoleView.StationRow row = view.stations().rows().get(i);
            out.add(new Target("station " + (i + 1), row.name() + ", " + row.distanceMetres() + " m"
                    + (row.ready() ? "" : ", not built yet") + (row.chosen() ? " (chosen)" : ""), Optional.empty()));
        }
        for (int i = 0; i < view.stations().sites().size(); i++) {
            TransporterConsoleView.StationSite site = view.stations().sites().get(i);
            String colour = site.colour().name().toLowerCase(Locale.ROOT);
            out.add(new Target("site " + (i + 1), "landing site " + (i + 1) + " of the chosen station, " + colour
                    + (i == view.stations().selectedSite() ? " (chosen)" : ""),
                    "red".equals(colour) ? Optional.of("blocked or occupied") : Optional.empty()));
        }
        for (int i = 0; i < view.beacons().size(); i++) {
            TransporterConsoleView.BeaconRow row = view.beacons().get(i);
            out.add(new Target("beacon " + (i + 1), "transport beacon on " + row.label().toLowerCase(Locale.ROOT)
                    + ", " + row.distanceMetres() + " m, cell " + row.cellPermille() / 10 + "%"
                    + (row.chosen() ? " (chosen)" : ""), row.state().usable() ? Optional.empty()
                    : Optional.of(row.state().name().toLowerCase(Locale.ROOT).replace('_', ' '))));
        }
        return out;
    }

    /**
     * @param view the console's view
     * @param token a token {@link #of} gave
     * @return the console key that chooses it, empty when the view has no such row
     */
    public static OptionalInt button(TransporterConsoleView view, String token) {
        Objects.requireNonNull(view, "view");
        String[] parts = Objects.requireNonNull(token, "token").trim().toLowerCase(Locale.ROOT).split("\\s+");
        if (parts.length != 2) {
            return OptionalInt.empty();
        }
        int n;
        try {
            n = Integer.parseInt(parts[1]) - 1;
        } catch (NumberFormatException notANumber) {
            return OptionalInt.empty();
        }
        if (n < 0) {
            return OptionalInt.empty();
        }
        return switch (parts[0]) {
            case "ship" -> n < view.ships().size() ? OptionalInt.of(TransporterConsoles.BUTTON_SHIP_BASE + n)
                    : OptionalInt.empty();
            case "marker" -> n < view.markers().size() ? OptionalInt.of(TransporterConsoles.BUTTON_MARKER_BASE + n)
                    : OptionalInt.empty();
            case "station" -> n < view.stations().rows().size()
                    ? OptionalInt.of(TransporterConsoles.BUTTON_STATION_BASE + n) : OptionalInt.empty();
            case "site" -> n < view.stations().sites().size()
                    ? OptionalInt.of(TransporterConsoles.BUTTON_STATION_SITE_BASE + n) : OptionalInt.empty();
            case "beacon" -> n < view.beacons().size() ? OptionalInt.of(TransporterConsoles.BUTTON_BEACON_BASE + n)
                    : OptionalInt.empty();
            default -> OptionalInt.empty();
        };
    }

    private static String why(TransportFaultCode fault) {
        return fault.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
