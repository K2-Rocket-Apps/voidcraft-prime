package dev.voidcraft.diagnostics.component;

/** Server-owned permission check for developer component inspection. */
@FunctionalInterface
public interface InspectionAuthority {

    /** Returns true only for an authenticated operator allowed to inspect hidden component state. */
    boolean mayInspect(String principal);
}
