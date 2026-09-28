package dev.voidcraft.diagnostics.tractor;

import dev.voidcraft.diagnostics.component.InspectionAuthority;
import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorViews;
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
 * The only way to read which ship each of a hull's tractor beams holds — and it is permissioned,
 * rate-limited, and audited, after {@code PermissionedLockInspector} (ADR-0072 D10).
 *
 * <p>A tractor row names its target's {@code ShipKey} and the exact forces, strain and heat of the
 * beam, which is more than any crew is shown. So it follows the lock inspector's rules exactly:
 * permission is checked before any rate state is allocated or any lookup made; reads are limited per
 * operator per tick, a tick earlier than the operator's last is {@link InspectionRefusal#STALE_TICK}
 * rather than a fresh window; the number of operators holding rate state is bounded; and every
 * admitted read costs an entry in a bounded, drop-oldest audit ring. Every refusal is a fact about
 * the caller, never about the ship: a hull with no emitters is an empty answer, not a
 * {@link InspectionRefusal#NOT_FOUND}.
 *
 * <p>The output is capped at {@code emittersPerRead} rows and says how many there were.
 */
@CalledOn(ThreadRole.GAME)
public final class PermissionedTractorInspector {

    private final TractorSystem tractors;
    private final InspectionAuthority authority;
    private final int emittersPerRead;
    private final int readsPerTick;
    private final int maximumPrincipals;
    private final int auditCapacity;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();
    private final Deque<Audit> audit = new ArrayDeque<>();

    /**
     * @param tractors the authoritative tractor system
     * @param authority the server-owned permission check
     * @param emittersPerRead how many emitter rows one read may return, positive
     * @param readsPerTick how many reads one operator may make per tick, positive
     * @param maximumPrincipals how many operators may hold rate state, positive
     * @param auditCapacity how many audit entries are retained, positive
     */
    public PermissionedTractorInspector(
            TractorSystem tractors,
            InspectionAuthority authority,
            int emittersPerRead,
            int readsPerTick,
            int maximumPrincipals,
            int auditCapacity) {
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.authority = Objects.requireNonNull(authority, "authority");
        if (emittersPerRead < 1 || readsPerTick < 1 || maximumPrincipals < 1 || auditCapacity < 1) {
            throw new IllegalArgumentException("inspection limits must be positive");
        }
        this.emittersPerRead = emittersPerRead;
        this.readsPerTick = readsPerTick;
        this.maximumPrincipals = maximumPrincipals;
        this.auditCapacity = auditCapacity;
    }

    /**
     * One ship's tractor emitters, and every link holding it.
     *
     * @param ship the ship inspected
     * @param emitters its emitters, capped
     * @param emitterCount how many it has
     * @param cap the row cap
     * @param heldBy the links holding this ship, by mode and strain only
     */
    public record Inspection(
            ShipKey ship, List<TractorViews.Emitter> emitters, int emitterCount, int cap,
            List<TractorViews.Held> heldBy) {
        public Inspection {
            Objects.requireNonNull(ship, "ship");
            emitters = List.copyOf(emitters);
            heldBy = List.copyOf(heldBy);
        }

        /** @return whether rows were cut */
        public boolean truncated() {
            return emitterCount > emitters.size();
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
     * Reads one ship's tractor state.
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
        List<TractorViews.Emitter> all = tractors.emittersOf(ship);
        List<TractorViews.Emitter> shown = all.subList(0, Math.min(all.size(), emittersPerRead));
        Inspection inspection = new Inspection(ship, shown, all.size(), emittersPerRead, tractors.heldBy(ship));
        if (audit.size() >= auditCapacity) {
            audit.removeFirst();
        }
        audit.addLast(new Audit(principal, ship, now.tick(), shown.size()));
        return InspectionResponse.allowed(inspection);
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
