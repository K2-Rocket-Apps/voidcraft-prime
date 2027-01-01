package dev.voidcraft.bootstrap.navigation;

import java.util.Locale;
import java.util.Optional;

/**
 * ADR-0095 Amendment 1's operator switch: {@code -Dvoidcraft.helm.silhouetteStandoff=off} (or {@code false}) draws
 * every ORBIT circle round the target's hull box again, as before the amendment, for a before-and-after. Read once,
 * when the server wires its Helm.
 */
public final class SilhouetteStandoffSwitch {

    /** The system property. */
    public static final String PROPERTY = "voidcraft.helm.silhouetteStandoff";

    private SilhouetteStandoffSwitch() {
    }

    /** @return whether circles are drawn round a seat's silhouette of a hull */
    public static boolean enabled() {
        return enabled(Optional.ofNullable(System.getProperty(PROPERTY)));
    }

    /**
     * @param value the property's value, if set
     * @return false only for {@code off} or {@code false}, in any case, with spaces round it
     */
    static boolean enabled(Optional<String> value) {
        return value.map(v -> v.trim().toLowerCase(Locale.ROOT))
                .map(v -> !v.equals("off") && !v.equals("false"))
                .orElse(true);
    }
}
