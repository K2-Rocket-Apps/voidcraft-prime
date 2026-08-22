package dev.voidcraft.diagnostics.sensor;

import dev.voidcraft.model.sensor.ObserverId;
import java.util.Objects;

/**
 * One record that a permitted operator looked at one observer's hidden knowledge.
 *
 * <p>The audit trail exists because the inspector's whole purpose is to disclose what the
 * confidentiality boundary otherwise withholds. A capability that can read every player's contacts
 * and leaves no trace is indistinguishable from a backdoor, however it is spelled in the
 * permission check.
 *
 * @param principal the operator
 * @param observer whose knowledge was read
 * @param tick when
 * @param contacts how many rows were disclosed
 */
public record KnowledgeAuditEntry(
        String principal, ObserverId observer, long tick, int contacts) {

    public KnowledgeAuditEntry {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(observer, "observer");
        if (tick < 0L || contacts < 0) {
            throw new IllegalArgumentException("audit values must not be negative");
        }
    }
}
