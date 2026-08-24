package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;

/**
 * The type-owned state of one life-support unit: whether the crew has it switched on.
 *
 * <p>One field, for the same reason {@link DoorExtension} has one. Everything else about a unit is
 * either physical — where it stands, whether it is intact, whether watts reach it — or policy that
 * belongs in {@code AtmosphereTuning} rather than on a per-block payload. In particular the target
 * pressure and mix are <em>not</em> here: a per-unit target would let one crew member set a room to
 * a mix that kills, which is a gameplay decision nobody has made.
 *
 * @param enabled whether the unit runs when it has both a compartment to serve and watts to serve
 *     it with
 */
public record LifeSupportExtension(boolean enabled) implements ComponentExtension {

    /** Schema version 1: one state byte. */
    public static final int SCHEMA_VERSION = 1;

    /** A freshly placed unit: running, because a life-support unit nobody switched on is a trap. */
    public static final LifeSupportExtension ENABLED = new LifeSupportExtension(true);

    @Override
    public ComponentTypeId typeId() {
        return AtmosphereTypes.LIFE_SUPPORT;
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT, "lifeSupport:%s", enabled ? "on" : "off");
    }

    /**
     * This unit with a different commanded switch position.
     *
     * @param nextEnabled the commanded position
     * @return the updated payload
     */
    public LifeSupportExtension withEnabled(boolean nextEnabled) {
        return enabled == nextEnabled ? this : new LifeSupportExtension(nextEnabled);
    }
}
