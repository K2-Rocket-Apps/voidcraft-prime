package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.transporter.InhibitorMode;
import java.util.Locale;
import java.util.Objects;

/**
 * A transport inhibitor's mode (plan section 5.8), kept on its component so it survives a restart. An inhibitor with
 * no extension, as every one placed before modes existed, is {@link InhibitorMode#HOSTILE_ONLY}.
 *
 * @param mode what it refuses
 */
public record InhibitorExtension(InhibitorMode mode) implements ComponentExtension {

    /** Schema version 1: one mode byte. */
    public static final int SCHEMA_VERSION = 1;

    public InhibitorExtension {
        Objects.requireNonNull(mode, "mode");
    }

    @Override
    public ComponentTypeId typeId() {
        return TransporterTypes.INHIBITOR;
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return "inhibitor:" + mode.name().toLowerCase(Locale.ROOT);
    }
}
