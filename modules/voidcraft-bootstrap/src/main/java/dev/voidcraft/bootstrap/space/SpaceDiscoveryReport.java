package dev.voidcraft.bootstrap.space;

import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.replication.space.SpaceSkyService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The text of {@code /voidcraftdev space discoveries} and {@code space vessels}: fixed shapes, because
 * {@code scripts/space-discovery-smoke.sh} reads them and a test pins them. Every name and key in them is text an
 * operator or a player typed, so every one is escaped.
 */
final class SpaceDiscoveryReport {

    /** The most player or vessel lines one reply prints; the rest are counted (an operator's console is not a file). */
    static final int MAX_LISTED = 100;

    private SpaceDiscoveryReport() {
    }

    /**
     * @param report what the service reports about discoveries
     * @param nameOf a player's name, or their actor key when they are not online
     * @param only one player to list in full, or empty for every player and a count each
     * @return a summary line, then a line per player, or a line per object for the one player asked for
     */
    static List<String> discoveries(SpaceSkyService.DiscoveryReport report, Function<ActorKey, String> nameOf,
            Optional<ActorKey> only) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "space discoveries: records=%d players=%d noLongerDeclared=%d "
                        + "refusedAtCap=%d durable=%d/%d", report.records(), report.byPlayer().size(),
                report.noLongerDeclared(), report.refusedAtCap(), report.durableUsed(), report.durableCapacity()));
        if (only.isPresent()) {
            String label = label(only.get(), nameOf);
            List<CelestialKey> found = report.byPlayer().getOrDefault(only.get(), List.of());
            if (found.isEmpty()) {
                lines.add("  " + label + " has discovered nothing");
            }
            for (CelestialKey object : found.subList(0, Math.min(found.size(), MAX_LISTED))) {
                lines.add("  " + label + " discovered " + LogText.safe(object.toString()));
            }
            more(lines, found.size());
            return lines;
        }
        int listed = 0;
        for (Map.Entry<ActorKey, List<CelestialKey>> player : report.byPlayer().entrySet()) {
            if (listed++ == MAX_LISTED) {
                break;
            }
            lines.add("  " + label(player.getKey(), nameOf) + ": " + player.getValue().size() + " discovered");
        }
        more(lines, report.byPlayer().size());
        return lines;
    }

    /**
     * @param key the text a command passed: the game's own resource location, so {@code namespace:path}, and a bare
     *     name arrives as {@code minecraft:name} and is simply not a declared vessel
     * @return the key, or empty for text with no namespace or no path, which the game's parser can still hand over
     *     as {@code namespace:} (an empty path)
     */
    static Optional<CelestialKey> parseKey(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            return Optional.empty();
        }
        return Optional.of(new CelestialKey(key.substring(0, colon), key.substring(colon + 1)));
    }

    private static void more(List<String> lines, int total) {
        if (total > MAX_LISTED) {
            lines.add("  ... and " + (total - MAX_LISTED) + " more");
        }
    }

    private static String label(ActorKey actor, Function<ActorKey, String> nameOf) {
        String name = LogText.safe(nameOf.apply(actor));
        return name.equals(actor.toString()) ? name : name + " (" + actor + ")";
    }

    /**
     * @param status each declared vessel and each bound key that is not declared
     * @param outsideEnvelope how many bound ships the last pass found outside the envelope
     * @param nakedEyeRangeMetres the range within which a tracked vessel is told
     * @return a summary line and a line per vessel
     */
    static List<String> vessels(List<VesselRegistry.VesselStatus> status, long outsideEnvelope,
            int nakedEyeRangeMetres) {
        long declared = status.stream().filter(VesselRegistry.VesselStatus::declared).count();
        long bound = status.stream().filter(line -> line.ship().isPresent()).count();
        long tracked = status.stream().filter(line -> line.declared() && line.resolved()).count();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "space vessels: declared=%d bound=%d tracked=%d outsideEnvelope=%d "
                + "nakedEyeRange=%d", declared, bound, tracked, outsideEnvelope, nakedEyeRangeMetres));
        for (VesselRegistry.VesselStatus line : status.subList(0, Math.min(status.size(), MAX_LISTED))) {
            String key = LogText.safe(line.vessel().toString());
            if (!line.declared()) {
                lines.add("  " + key + " NOT DECLARED " + line.ship().map(ShipKey::toString).orElse("unbound")
                        + " kept, and tracked again if declared");
            } else if (line.ship().isEmpty()) {
                lines.add("  " + key + " declared unbound");
            } else if (line.pose().isEmpty()) {
                lines.add("  " + key + " declared " + line.ship().get() + " does not resolve: not loaded, destroyed, "
                        + "in another dimension or outside the envelope");
            } else {
                var pose = line.pose().get();
                lines.add(String.format(Locale.ROOT, "  %s declared %s resolves at (%.1f, %.1f, %.1f) extent radius "
                        + "%.1f m", key, line.ship().get(), pose.centre().x(), pose.centre().y(), pose.centre().z(),
                        pose.radiusMetres()));
            }
        }
        more(lines, status.size());
        return lines;
    }

    /**
     * @param vessel the vessel asked for
     * @param ship the ship asked for
     * @param outcome what the registry said
     * @param boundTo what the vessel is bound to now, for a refusal that names it
     * @param heldBy which vessel holds the ship now, for a refusal that names it
     * @return one reply line
     */
    static String bind(CelestialKey vessel, ShipKey ship, VesselRegistry.Bind outcome, Optional<ShipKey> boundTo,
            Optional<CelestialKey> heldBy) {
        String key = LogText.safe(vessel.toString());
        return switch (outcome) {
            case BOUND -> "bound " + key + " to " + ship;
            case ALREADY_BOUND -> key + " is already bound to " + ship;
            case UNDECLARED -> "refused: no vessel " + key + " is declared; declare it under \"vessels\" in "
                    + "space-content.json and reload";
            case VESSEL_BOUND_ELSEWHERE -> "refused: " + key + " is bound to "
                    + boundTo.map(ShipKey::toString).orElse("another ship") + "; unbind it first";
            case SHIP_BOUND_ELSEWHERE -> "refused: " + ship + " is already bound to "
                    + heldBy.map(held -> LogText.safe(held.toString())).orElse("another vessel")
                    + ", and a hull is one vessel";
            case STATE_CAP -> "refused: the durable record cap is full (STATE_CAP); nothing was bound";
        };
    }
}
