package dev.voidcraft.adapter.fabric.client.warp;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * How strongly the warp moves the view, from {@code config/voidcraft-warp-look.properties}: each a share of the bridge
 * demo Movie's own strength, 1 the Movie's, 0 none, at most 3. The file is written with its defaults the first time and
 * read once at start. The player's reduced-motion setting stops all of them whatever the file says.
 */
final class WarpLook {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-look");
    private static final String FILE = "voidcraft-warp-look.properties";

    private static double sway = 1;
    private static double shake = 1;
    private static double pull = 1;

    private WarpLook() {
    }

    /** How much more than the Movie's a ship sways: the Movie's own strength was too little to feel in the game. */
    private static final double SWAY = 1.4;

    /** @return how much a warping ship sways and rolls, 1 the Movie's */
    static double sway() {
        return sway * SWAY;
    }

    /** @return how hard the view shakes at the snap and the catch, for those aboard */
    static double shake() {
        return shake;
    }

    /** @return how hard the picture is pulled at the snap and the catch */
    static double pull() {
        return pull;
    }

    /** Reads the file, writing it first when there is none. A file that cannot be read leaves the Movie's strengths. */
    static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve(FILE);
        Properties p = new Properties();
        try {
            if (Files.exists(file)) {
                try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    p.load(in);
                }
            } else {
                Files.createDirectories(file.getParent());
                try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                    out.write("# How strongly the warp moves the view: 1 is the Movie's strength, 0 is none, "
                            + "3 the most.\n"
                            + "# sway: the ship drifting and rolling in her bubble. shake: the bridge at "
                            + "the jump and the\n"
                            + "# drop-out. pull: the picture drawn in at the jump.\nsway=1\nshake=1\npull=1\n");
                }
            }
        } catch (IOException | IllegalArgumentException unreadable) {
            LOGGER.warn("{} could not be read; the warp moves at its own strength", FILE, unreadable);
        }
        sway = share(p.getProperty("sway"), 1);
        shake = share(p.getProperty("shake"), 1);
        pull = share(p.getProperty("pull"), 1);
    }

    /** One share: a number clamped to 0 to 3, or the default when it is missing or not a number. */
    static double share(String text, double otherwise) {
        if (text == null) {
            return otherwise;
        }
        try {
            double v = Double.parseDouble(text.trim());
            return Double.isFinite(v) ? Math.max(0, Math.min(3, v)) : otherwise;
        } catch (NumberFormatException notANumber) {
            return otherwise;
        }
    }
}
