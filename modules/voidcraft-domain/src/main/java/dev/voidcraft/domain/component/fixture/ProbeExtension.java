package dev.voidcraft.domain.component.fixture;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;

/**
 * Extra state for the Issue #9 probe fixture: a single integer reading.
 *
 * <p>This is a non-gameplay test component. It exists so the registry's extension point can be
 * proved without adding a thruster, conduit, emitter, or any other placeholder class.
 *
 * @param reading an arbitrary integer the probe reports
 */
public record ProbeExtension(int reading) implements ComponentExtension {

    /** The type this payload belongs to. */
    public static final ComponentTypeId TYPE = new ComponentTypeId("voidcraft", "test/probe");

    /** Schema version 1: a single big-endian int. */
    public static final int SCHEMA_VERSION = 1;

    @Override
    public ComponentTypeId typeId() {
        return TYPE;
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return "probe:reading=" + reading;
    }
}
