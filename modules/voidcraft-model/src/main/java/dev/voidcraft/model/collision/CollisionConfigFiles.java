package dev.voidcraft.model.collision;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Loads a {@link CollisionConfig} from already-read text, deciding what the kill switch and a bad file mean. */
public final class CollisionConfigFiles {

    /** The file's name, in the server's config directory. */
    public static final String FILE = "voidcraft-collision.properties";
    /** The kill switch's system property. */
    public static final String PROPERTY = "voidcraft.collision";

    private CollisionConfigFiles() {
    }

    /**
     * @param property the value of {@code -Dvoidcraft.collision}, or null
     * @param file the file's keys and values, or null when there is no file
     * @param fileName what to call the file in messages
     * @param implemented the gates whose behaviour exists in this build
     * @return the configuration, off whenever the override says so or the file cannot be trusted
     */
    public static CollisionConfigLoad load(String property, Map<String, String> file, String fileName,
            Set<CollisionGate> implemented) {
        if (property != null && !property.isBlank()) {
            String word = property.trim().toLowerCase(Locale.ROOT);
            if (word.equals("off") || word.equals("false") || word.equals("0") || word.equals("no")) {
                return new CollisionConfigLoad(CollisionConfig.OFF, CollisionConfigLoad.Outcome.KILL_SWITCH,
                        "-D" + PROPERTY + "=" + property.trim(), Set.of());
            }
            if (!word.equals("on") && !word.equals("true") && !word.equals("1") && !word.equals("yes")) {
                return refused("-D" + PROPERTY + "=" + property.trim() + " is not on or off; collisions stay off");
            }
        }
        if (file == null) {
            return new CollisionConfigLoad(CollisionConfigParser.parse(Map.of(), implemented),
                    CollisionConfigLoad.Outcome.NO_FILE, "", Set.of());
        }
        try {
            CollisionConfig config = CollisionConfigParser.parse(file, implemented);
            Set<String> keys = Set.copyOf(file.keySet().stream().map(String::trim).toList());
            return new CollisionConfigLoad(config, CollisionConfigLoad.Outcome.FILE, fileName, keys);
        } catch (IllegalArgumentException bad) {
            return refused(fileName + " was refused, collisions are off: " + bad.getMessage());
        }
    }

    /**
     * @param reason why the file could not be used
     * @return the load that keeps collisions off for that reason
     */
    public static CollisionConfigLoad refused(String reason) {
        return new CollisionConfigLoad(CollisionConfig.OFF, CollisionConfigLoad.Outcome.REFUSED, reason, Set.of());
    }
}
