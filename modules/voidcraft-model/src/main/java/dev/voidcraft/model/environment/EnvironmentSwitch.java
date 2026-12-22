package dev.voidcraft.model.environment;

/**
 * The process kill switch for the environmental engine.
 *
 * <p>{@code -Dvoidcraft.environment=off} (or {@code false}) stops sampling. It is separate from
 * {@link EnvironmentTuning#enabled()}, which is the file. Either one off leaves the engine idle.
 */
public final class EnvironmentSwitch {

    /** The system property. */
    public static final String PROPERTY = "voidcraft.environment";

    private EnvironmentSwitch() {
    }

    /**
     * Whether the property turns the engine off.
     *
     * @param property the property value, null when unset
     * @return true for {@code off} or {@code false}, ignoring case
     */
    public static boolean killed(String property) {
        if (property == null) {
            return false;
        }
        return property.equalsIgnoreCase("off") || property.equalsIgnoreCase("false");
    }
}
