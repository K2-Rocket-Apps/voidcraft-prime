package dev.voidcraft.client.tactical;

import java.util.List;
import java.util.Objects;

/**
 * One piece of console text as a translation key and its arguments, decided without a client.
 *
 * <p>The presentation layer never builds a player-visible string: it names a lang key, and a
 * surface turns that into a {@code Component}. An argument is either another {@code ConsoleText}
 * (translated in turn), or a number the key's own {@code %s} formats. Nothing else is allowed,
 * which is what keeps a raw English word from ever reaching a console through an argument.
 *
 * @param key the translation key
 * @param args the arguments, each a {@link ConsoleText} or a {@link Number}
 */
public record ConsoleText(String key, List<Object> args) {

    public ConsoleText {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(args, "args");
        args = List.copyOf(args);
        for (Object arg : args) {
            if (!(arg instanceof ConsoleText) && !(arg instanceof Number)) {
                throw new IllegalArgumentException(
                        "a console text argument is a key or a number, got " + arg.getClass().getSimpleName());
            }
        }
    }

    /**
     * @param key the translation key
     * @param args its arguments, each a {@link ConsoleText} or a {@link Number}
     * @return the text
     */
    public static ConsoleText of(String key, Object... args) {
        return new ConsoleText(key, List.of(args));
    }
}
