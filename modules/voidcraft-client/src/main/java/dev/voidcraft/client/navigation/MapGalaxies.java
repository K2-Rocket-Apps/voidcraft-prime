package dev.voidcraft.client.navigation;

import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How the star map shows whole galaxies (ADR-0194): each a small tilted spiral of its own, the lane between two of them
 * in the colour of the drive it needs, and the words under that level.
 */
public final class MapGalaxies {

    /** A lane only Transwarp flies. */
    public static final int TRANSWARP = 0xFF5AD8;

    private static final int STARS = 150;
    private static final CelestialKey ANDROMEDA = new CelestialKey("voidcraft", "andromeda");
    private static final CelestialKey HOME = new CelestialKey("voidcraft", "milky_way");
    private static final Map<CelestialKey, List<Dot>> DOTS = new ConcurrentHashMap<>();

    /**
     * A galaxy's look.
     *
     * @param core its heart's colour
     * @param arm its arms' colour
     * @param arms how many arms
     * @param wind how far an arm winds from the heart to the rim, radians
     * @param lean how flat it is seen, 1 for face on
     * @param turn how its long axis is turned on the map, radians
     */
    public record Look(int core, int arm, int arms, double wind, double lean, double turn) {
    }

    /**
     * A star of a galaxy on the map.
     *
     * @param x across, in the galaxy's radius
     * @param y down, in the galaxy's radius
     * @param light how bright, above 0 and at most 1
     * @param heart how much of the heart's colour it has, 0 to 1
     */
    public record Dot(double x, double y, double light, double heart) {
    }

    private MapGalaxies() {
    }

    /**
     * @param galaxy which galaxy
     * @return its look: home blue round a pale heart, Andromeda violet round a golden one, any other from its name
     */
    public static Look look(CelestialKey galaxy) {
        if (galaxy.equals(HOME)) {
            return new Look(0xFFF2D8, 0x6FB4FF, 4, 4.2, 0.55, -0.30);
        }
        if (galaxy.equals(ANDROMEDA)) {
            return new Look(0xFFC86A, 0xB08CFF, 2, 5.6, 0.38, 0.65);
        }
        long h = ContentRandom.mix(galaxy.toString().hashCode());
        int[] colours = {0x6FE0C8, 0xFF9A7A, 0x9FD070, 0xE0A0E8};
        return new Look(0xFFE8C0, colours[(int) (h >>> 8 & 3)], 2 + (int) (h >>> 16 & 1) * 2,
                4.0 + 2.0 * ContentRandom.unit(ContentRandom.mix(h + 1)),
                0.4 + 0.3 * ContentRandom.unit(ContentRandom.mix(h + 2)),
                Math.PI * ContentRandom.unit(ContentRandom.mix(h + 3)));
    }

    /**
     * @param galaxy which galaxy
     * @return its stars, the same list every time
     */
    public static List<Dot> dots(CelestialKey galaxy) {
        return DOTS.computeIfAbsent(galaxy, MapGalaxies::spiral);
    }

    /**
     * @param index a star's place in {@link #dots}
     * @return whether a cloud of light lies under it: every third, whatever arm it is on
     */
    public static boolean cloud(int index) {
        return index % 3 == 0;
    }

    private static List<Dot> spiral(CelestialKey galaxy) {
        Look look = look(galaxy);
        List<Dot> dots = new ArrayList<>(STARS);
        for (int i = 0; i < STARS; i++) {
            long h = ContentRandom.mix(galaxy.toString().hashCode() * 31L + i);
            // Thickest at the heart; each arm trails as it goes out, and frays.
            double r = Math.pow(ContentRandom.unit(ContentRandom.mix(h + 1)), 1.15) * 0.98;
            double fray = (ContentRandom.unit(ContentRandom.mix(h + 2)) - 0.5) * (0.30 + 0.9 * (1 - r) * (1 - r));
            double angle = 2 * Math.PI * (i % look.arms()) / look.arms() + look.wind() * Math.sqrt(r) + fray;
            double x = r * Math.cos(angle);
            double y = r * Math.sin(angle) * look.lean();
            double light = (0.45 + 0.55 * ContentRandom.unit(ContentRandom.mix(h + 3))) * (1 - 0.55 * r);
            dots.add(new Dot(x * Math.cos(look.turn()) - y * Math.sin(look.turn()),
                    x * Math.sin(look.turn()) + y * Math.cos(look.turn()), light, Math.max(0, 1 - r * 2.4)));
        }
        return List.copyOf(dots);
    }

    /**
     * @param lane a lane on the map
     * @param usual the colour of a lane any drive flies
     * @return the lane's colour
     */
    public static int laneRgb(NavMapView.MapLane lane, int usual) {
        return lane.requiredDrive().filter(drive -> drive == Warp.Kind.TRANSWARP).isPresent() ? TRANSWARP : usual;
    }

    /**
     * @param focus what the map is of
     * @param tier what kind of place that is, in capitals
     * @param level how well it is known
     * @return the words beside the map's title: Known Space holds the galaxies and is none itself
     */
    public static String titleWords(NavMapView.Place focus, String tier, String level) {
        return focus.key().equals(NavMapRequest.KNOWN_SPACE) ? "EVERY GALAXY CHARTED"
                : tier + "  \u2022  " + level.toUpperCase(Locale.ROOT);
    }

    /**
     * @param focus what a level drawn in light-years is of
     * @return what its distances are, for the line under the map
     */
    public static String scaleWords(NavMapView.Place focus) {
        return focus.key().equals(NavMapRequest.KNOWN_SPACE) ? "every galaxy she has charted, in light-years"
                : "light-years from " + focus.name();
    }
}
