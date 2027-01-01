package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Locale;
import java.util.OptionalInt;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * What the tractor movie says under its shots: the films' captions, with this beam's own numbers for the films'. It
 * says nothing a viewer could not see, so she is "she": her name is for the console, which knows what her crew know.
 */
final class TractorCaptions {

    private static final String KEY = "voidcraft.tractor_movie.";
    /** The longest a caption stays up, seconds; a tow's shot may last minutes. */
    private static final double READ = 5.6;
    private static final double TITLE = 5.2;

    /** Two lines; the second, or both, may be empty. */
    record Line(Component first, Component second) {
    }

    private TractorCaptions() {
    }

    /**
     * @param beams how many beams hold her
     * @param metres how long they are
     */
    static Line of(Shot shot, int beams, double metres) {
        int far = (int) Math.round(metres);
        String key = shot.name().toLowerCase(Locale.ROOT);
        return switch (shot) {
            case END, HOME_END -> new Line(Component.empty(), Component.empty());
            case HOLD -> new Line(say(key), beams > 1 ? say("beams", beams, far) : say("beam", far));
            case SECOND, BRAID -> new Line(say(key, Math.max(2, beams)), say(key + ".then"));
            case TOW, REEL, PUSHING -> new Line(say(key), say(key + ".then", far));
            default -> new Line(say(key), say(key + ".then"));
        };
    }

    /** @return how strongly a shot's caption shows, 0 to 1, that long into it */
    static double shows(Shot shot, double age) {
        double until = Math.min(READ, shot.seconds());
        return Math.min(ease(0.1, 0.5, age), 1.0 - ease(until - 0.4, until, age));
    }

    /**
     * @param film the film the viewer started, when it is one
     * @param mode what the beam does as the movie opens; a hold may become anything
     */
    static Component title(@Nullable TractorFilmPicker.Film film, @Nullable TractorMode mode) {
        if (film != null) {
            return say("picker." + film.word());
        }
        if (mode == TractorMode.PUSH || mode == TractorMode.DOCK || mode == TractorMode.TOW) {
            return say("title." + mode.name().toLowerCase(Locale.ROOT));
        }
        return say("title.under");
    }

    /**
     * @param age how long the movie has run, seconds
     * @param trouble how long ago a beam first strained, tripped or broke in it, under 0 when none has
     * @return how strongly the title shows, 0 to 1
     */
    static double titleShows(double age, double trouble) {
        return ease(0.3, 1.3, age) * (1.0 - ease(4.2, TITLE, age)) * (1.0 - ease(0.0, 0.35, trouble));
    }

    static Component mode(TractorMode mode) {
        return Component.translatable("voidcraft.tractor_console.mode." + mode.name().toLowerCase(Locale.ROOT));
    }

    /** @param quick the emitter that starts quickly to help, when it is that */
    static Component charging(OptionalInt quick) {
        return quick.isPresent() ? say("charging.quick", quick.getAsInt()) : say("charging");
    }

    static Component say(String key, Object... args) {
        return Component.translatable(KEY + key, args);
    }

    private static double ease(double from, double to, double at) {
        double k = Math.max(0.0, Math.min(1.0, (at - from) / (to - from)));
        return k * k * (3.0 - 2.0 * k);
    }
}
