package dev.voidcraft.diagnostics.sensor;

/** Server-owned permission check for reading hidden sensor knowledge. */
@FunctionalInterface
public interface KnowledgeInspectionAuthority {

    /**
     * Whether one operator may read hidden knowledge.
     *
     * @param principal the authenticated operator
     * @return true only for an operator the server has granted this capability
     */
    boolean mayInspect(String principal);
}
