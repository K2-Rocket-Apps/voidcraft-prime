package dev.voidcraft.diagnostics.lock;

/**
 * Server-owned permission check for reading who is locked onto whom.
 *
 * <p>Deliberately not the same capability as {@code InspectionAuthority} or
 * {@code KnowledgeInspectionAuthority}. Reading a component's extension payload, reading an
 * observer's hidden contacts, and reading every lock a hull's crew holds are three different
 * disclosures, and a server that wants to grant one of them should not be forced to grant the
 * others because the three inspectors happened to share an interface.
 */
@FunctionalInterface
public interface LockInspectionAuthority {

    /**
     * Whether one operator may read lock state.
     *
     * @param principal the authenticated operator
     * @return true only for an operator the server has granted this capability
     */
    boolean mayInspect(String principal);
}
