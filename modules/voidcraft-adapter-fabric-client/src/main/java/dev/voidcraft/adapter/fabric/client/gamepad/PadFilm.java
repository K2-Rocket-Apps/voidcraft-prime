package dev.voidcraft.adapter.fabric.client.gamepad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Filming only, as {@code WarpFilm} is: a controller played from a file, through everything a real one goes through.
 * Each line of {@code warp-pad.txt} holds for its own time: milliseconds, buttons as a mask, then the six axes. It also
 * says how evenly the view turned, which no still shows.
 */
final class PadFilm {

    static final int DEVICE = 15;

    /** One line of the file: what is pushed, and until when. */
    record Held(long until, int buttons, double[] axes) {
    }

    private static final boolean ON = Boolean.getBoolean("voidcraft.warp.film");
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/pad-film");
    private static final Held REST = new Held(Long.MAX_VALUE, 0, new double[6]);

    private static List<Held> lines = List.of();
    private static long start;
    private static boolean used;
    private static float yaw;
    private static int frames;
    private static int turned;
    private static double least;
    private static double most;
    private static double sum;

    private PadFilm() {
    }

    /** Reads the file's lines. */
    static List<Held> parse(List<String> text) {
        List<Held> out = new ArrayList<>();
        long until = 0;
        for (String line : text) {
            String[] words = line.trim().split("\\s+");
            if (words.length < 2) {
                continue;
            }
            until += Long.parseLong(words[0]) * 1_000_000L;
            double[] axes = new double[6];
            for (int i = 0; i < axes.length && i + 2 < words.length; i++) {
                axes[i] = Double.parseDouble(words[i + 2]);
            }
            out.add(new Held(until, Integer.decode(words[1]), axes));
        }
        return out;
    }

    /** @return what the filmed controller does now, or null when there is none */
    static Held now(Minecraft client) {
        if (!ON) {
            return null;
        }
        Path cue = client.gameDirectory.toPath().resolve("warp-pad.txt");
        if (lines.isEmpty() && Files.exists(cue)) {
            try {
                lines = parse(Files.readAllLines(cue));
                Files.delete(cue);
                start = System.nanoTime();
                used = true;
                frames = 0;
                turned = 0;
                least = Double.MAX_VALUE;
                most = 0;
                sum = 0;
                yaw = client.player == null ? 0 : client.player.getYRot();
            } catch (IOException | NumberFormatException busy) {
                LOGGER.warn("WARP-PAD could not read the file", busy);
            }
        }
        if (lines.isEmpty()) {
            return used ? REST : null;
        }
        long at = System.nanoTime() - start;
        for (Held each : lines) {
            if (at < each.until()) {
                return each;
            }
        }
        LOGGER.info(String.format(Locale.ROOT, "WARP-PAD done: screen=%s active=%s frames=%d turned=%d least=%.3f "
                + "most=%.3f sum=%.1f", client.screen == null ? "none" : client.screen.getClass().getSimpleName(),
                Gamepad.active(), frames, turned, turned == 0 ? 0 : least, most, sum));
        lines = List.of();
        return REST;
    }

    /** One drawn frame, after the view was turned. */
    static void frame(Minecraft client) {
        if (!ON || lines.isEmpty() || client.player == null) {
            return;
        }
        double step = Math.abs(client.player.getYRot() - yaw);
        yaw = client.player.getYRot();
        frames++;
        if (step > 0) {
            turned++;
            least = Math.min(least, step);
            most = Math.max(most, step);
            sum += step;
        }
    }
}
