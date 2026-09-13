package dev.voidcraft.model.sensor;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one sensor array, persisted with its component.
 *
 * <p>One field, and the omissions are the design. Placement and health live on the component
 * record. The tuning belongs to the registered type, so retuning sensors is a catalog change
 * rather than a migration over every saved array. And the array's heat and revisit countdown are
 * deliberately <em>not</em> here: they change every tick, and persisting them would mean a
 * component mutation — and therefore a revision bump and a dirty ship — twenty times a second for
 * every dish on every hull. They live in {@code SensorArrayRuntime} instead, which means a restart
 * starts every array cold and ready. That is both cheap and physically sensible: a server that was
 * down is a server whose dishes cooled.
 *
 * <p>Mode does persist, because Science commanded it. A crew that set an array to survey a bearing
 * and logged off should find it still surveying, and re-deriving that from nothing would silently
 * undo an operator's decision.
 *
 * @param typeId which registered sensor type this payload belongs to
 * @param mode what the array has been commanded to do
 */
public record SensorExtension(ComponentTypeId typeId, SensorMode mode)
        implements ComponentExtension {

    /** Schema version 1: the mode ordinal, one byte. */
    public static final int SCHEMA_VERSION = 1;

    public SensorExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(mode, "mode");
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT, "sensor:mode=%s", mode);
    }

    /**
     * This extension in a different mode.
     *
     * @param next the commanded mode
     * @return the updated payload
     */
    public SensorExtension inMode(SensorMode next) {
        return new SensorExtension(typeId, next);
    }
}
