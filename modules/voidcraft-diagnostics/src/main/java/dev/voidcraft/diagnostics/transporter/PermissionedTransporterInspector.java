package dev.voidcraft.diagnostics.transporter;

import dev.voidcraft.diagnostics.component.InspectionAuthority;
import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The only way to read a ship's transport operations from the developer suite (plan section 13.5): an operation view
 * names its target ship, landing pad and lock factors, more than any crew of another ship is shown. So it follows
 * {@code PermissionedLockInspector}'s rules exactly: permission is checked before any rate state is allocated or any
 * lookup made; reads are limited per operator per tick, and a tick earlier than the operator's last is
 * {@link InspectionRefusal#STALE_TICK}; the number of operators holding rate state is bounded; and every admitted read
 * costs an entry in a bounded, drop-oldest audit ring. A ship with no transporter is an empty answer, not a refusal.
 */
@CalledOn(ThreadRole.GAME)
public final class PermissionedTransporterInspector {

    private final TransportOperations operations;
    private final InspectionAuthority authority;
    private final int operationsPerRead;
    private final int readsPerTick;
    private final int maximumPrincipals;
    private final int auditCapacity;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();
    private final Deque<Audit> audit = new ArrayDeque<>();

    /**
     * @param operations the authoritative transport operations
     * @param authority the server-owned permission check
     * @param operationsPerRead how many operation rows one read may return, positive
     * @param readsPerTick how many reads one operator may make per tick, positive
     * @param maximumPrincipals how many operators may hold rate state, positive
     * @param auditCapacity how many audit entries are retained, positive
     */
    public PermissionedTransporterInspector(TransportOperations operations, InspectionAuthority authority,
            int operationsPerRead, int readsPerTick, int maximumPrincipals, int auditCapacity) {
        this.operations = Objects.requireNonNull(operations, "operations");
        this.authority = Objects.requireNonNull(authority, "authority");
        if (operationsPerRead < 1 || readsPerTick < 1 || maximumPrincipals < 1 || auditCapacity < 1) {
            throw new IllegalArgumentException("inspection limits must be positive");
        }
        this.operationsPerRead = operationsPerRead;
        this.readsPerTick = readsPerTick;
        this.maximumPrincipals = maximumPrincipals;
        this.auditCapacity = auditCapacity;
    }

    /**
     * One ship's transport operations.
     *
     * @param ship the ship inspected
     * @param operations its installations' operations, capped
     * @param count how many installations it has
     * @param cap the row cap
     */
    public record Inspection(ShipKey ship, List<TransportOperations.OperationView> operations, int count, int cap) {
        public Inspection {
            Objects.requireNonNull(ship, "ship");
            operations = List.copyOf(operations);
        }

        /** @return whether rows were cut */
        public boolean truncated() {
            return count > operations.size();
        }
    }

    /**
     * One admitted read, for the audit ring.
     *
     * @param principal who read
     * @param ship what was read
     * @param tick when
     * @param rows how many rows were returned
     */
    public record Audit(String principal, ShipKey ship, long tick, int rows) {
        public Audit {
            Objects.requireNonNull(principal, "principal");
            Objects.requireNonNull(ship, "ship");
        }
    }

    /**
     * Reads one ship's transport operations.
     *
     * @param principal the authenticated operator
     * @param ship the ship
     * @param now the current tick
     * @return the inspection, or a refusal that discloses nothing about the ship
     */
    public InspectionResponse<Inspection> inspect(String principal, ShipKey ship, TickStamp now) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(now, "now");
        if (!authority.mayInspect(principal)) {
            return InspectionResponse.refused(InspectionRefusal.UNAUTHORIZED);
        }
        InspectionRefusal limited = admit(principal, now);
        if (limited != null) {
            return InspectionResponse.refused(limited);
        }
        List<TransportOperations.OperationView> all = operations.viewsOf(ship);
        List<TransportOperations.OperationView> shown = all.subList(0, Math.min(all.size(), operationsPerRead));
        if (audit.size() >= auditCapacity) {
            audit.removeFirst();
        }
        audit.addLast(new Audit(principal, ship, now.tick(), shown.size()));
        return InspectionResponse.allowed(new Inspection(ship, shown, all.size(), operationsPerRead));
    }

    /** @return the retained audit entries, oldest first */
    public List<Audit> audit() {
        return List.copyOf(audit);
    }

    /** @return how many operators currently hold rate state */
    public int trackedPrincipals() {
        return windows.size();
    }

    private InspectionRefusal admit(String principal, TickStamp now) {
        RateWindow existing = windows.get(principal);
        if (existing == null) {
            if (windows.size() >= maximumPrincipals) {
                return InspectionRefusal.TOO_MANY_PRINCIPALS;
            }
            windows.put(principal, new RateWindow(now.tick(), 1));
            return null;
        }
        if (now.tick() < existing.tick()) {
            return InspectionRefusal.STALE_TICK;
        }
        if (now.tick() > existing.tick()) {
            windows.put(principal, new RateWindow(now.tick(), 1));
            return null;
        }
        if (existing.count() >= readsPerTick) {
            return InspectionRefusal.RATE_LIMITED;
        }
        windows.put(principal, new RateWindow(existing.tick(), existing.count() + 1));
        return null;
    }

    private record RateWindow(long tick, int count) {
    }
}
