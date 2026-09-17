package dev.voidcraft.model.ewar;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * One electronic-warfare emitter's saved state: the mode an operator commanded it into.
 *
 * <p>The mode is here because Science decided it and it should survive a restart. The emitter's
 * live heat, its duty countdown, and the strength it is currently radiating are deliberately not:
 * they change every tick, and persisting them would mean a component mutation — and therefore a
 * revision bump and a dirty ship — twenty times a second for every emitter on every hull. They live
 * in the domain's emitter runtime instead, and a server that was down is a server whose emitters
 * cooled.
 *
 * @param typeId the emitter type this payload belongs to
 * @param mode the commanded mode
 */
public record EwarExtension(ComponentTypeId typeId, EwarMode mode) implements ComponentExtension {

    /** The schema version of this payload. */
    public static final int SCHEMA_VERSION = 1;

    public EwarExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(mode, "mode");
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT, "ewar:mode=%s", mode);
    }

    /**
     * The same emitter in another mode.
     *
     * @param next the commanded mode
     * @return a copy carrying the new mode
     */
    public EwarExtension inMode(EwarMode next) {
        Objects.requireNonNull(next, "next");
        return new EwarExtension(typeId, next);
    }
}
