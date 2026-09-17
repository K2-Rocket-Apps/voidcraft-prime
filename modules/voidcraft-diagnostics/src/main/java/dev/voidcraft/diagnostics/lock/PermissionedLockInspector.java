package dev.voidcraft.diagnostics.lock;

import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The only way to read which ship each of a hull's seats is locked onto, and it is permissioned,
 * rate-limited, and audited.
 *
 * <p>Every other reader of lock state goes through a projection, and no projection carries the
 * target's {@code ShipKey} — ADR-0002's module graph is what keeps it off the wire, since the codec
 * that writes bytes cannot name {@code LockRecord}. This inspector bypasses that, so on ADR-0031
 * Decision D16's reasoning it is deliberately awkward: it needs an operator the server has granted
 * the capability to, it is rate-limited per operator so a compromised admin account cannot
 * enumerate the fleet's engagements in a tick, the number of operators that may hold rate state is
 * bounded, and every admitted read costs an entry in a bounded, drop-oldest audit ring.
 *
 * <p>Permission is checked before any rate state is allocated and before any lookup, so an
 * unauthorised caller can neither fill the bounded principal map nor learn from the refusal whether
 * the ship they named exists. The four refusals this surface can produce —
 * {@link InspectionRefusal#UNAUTHORIZED}, {@link InspectionRefusal#RATE_LIMITED},
 * {@link InspectionRefusal#TOO_MANY_PRINCIPALS} and {@link InspectionRefusal#STALE_TICK} — are all
 * facts about the caller, never about the ship. A hull whose crew holds no locks is therefore an
 * empty answer rather than a {@link InspectionRefusal#NOT_FOUND}: "nobody aboard has a solution" is
 * the answer an operator came for, and spending a refusal on it would both hide that answer and put
 * ship state on the refusal channel.
 *
 * <p>The output is capped and the cap is reported rather than the answer being refused; the
 * reasoning is on {@link LockInspection}, which carries both the cap and the true count.
 *
 * <p>Interference is reported here as an exact permille. That distinction is the point of the
 * capability: everywhere else a number about jamming reaches a reader it is an
 * {@code InterferenceBand}, because a precise strength is a range-finder on the emitter. An
 * operator who is already being told which ship every lock is on loses nothing more by being told
 * how hard it is being jammed.
 *
 * <p>The scan is over every live lock rather than an index, which is bounded work: the registry
 * holds at most one lock per seat per target and caps locks per seat, so its size is bounded by
 * seated crew rather than by ships or contacts. A per-ship index would be a second structure to
 * keep consistent with the registry for the benefit of a developer command.
 */
@CalledOn(ThreadRole.GAME)
public final class PermissionedLockInspector {

    private final LockRegistry registry;
    private final ObserverShipIndex seats;
    private final LockInspectionAuthority authority;
    private final int locksPerRead;
    private final int readsPerTick;
    private final int maximumPrincipals;
    private final int auditCapacity;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();
    private final Deque<LockAuditEntry> audit = new ArrayDeque<>();

    /**
     * @param registry the authoritative locks
     * @param seats which hull each seat is aboard
     * @param authority the server-owned permission check
     * @param locksPerRead how many lock rows one read may return, positive
     * @param readsPerTick how many reads one operator may make per tick, positive
     * @param maximumPrincipals how many operators may hold rate state, positive
     * @param auditCapacity how many audit entries are retained, positive
     */
    public PermissionedLockInspector(
            LockRegistry registry,
            ObserverShipIndex seats,
            LockInspectionAuthority authority,
            int locksPerRead,
            int readsPerTick,
            int maximumPrincipals,
            int auditCapacity) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.seats = Objects.requireNonNull(seats, "seats");
        this.authority = Objects.requireNonNull(authority, "authority");
        if (locksPerRead < 1 || readsPerTick < 1 || maximumPrincipals < 1 || auditCapacity < 1) {
            throw new IllegalArgumentException("inspection limits must be positive");
        }
        this.locksPerRead = locksPerRead;
        this.readsPerTick = readsPerTick;
        this.maximumPrincipals = maximumPrincipals;
        this.auditCapacity = auditCapacity;
    }

    /**
     * Reads every lock held by a seat aboard one ship.
     *
     * @param principal the authenticated operator
     * @param ship the hull whose crew's locks to read
     * @param now the current tick
     * @return the inspection, or a refusal that discloses nothing about the ship
     */
    public InspectionResponse<LockInspection> inspect(String principal, ShipKey ship, TickStamp now) {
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
        List<LockInspection.LockRow> rows = new ArrayList<>();
        int held = 0;
        for (LockRecord lock : registry.all()) {
            Optional<ShipKey> aboard = seats.shipOf(lock.observer());
            if (aboard.isEmpty() || !aboard.get().equals(ship)) {
                continue;
            }
            held++;
            if (rows.size() < locksPerRead) {
                rows.add(row(lock, now));
            }
        }
        record(new LockAuditEntry(principal, ship, now.tick(), rows.size()));
        return InspectionResponse.allowed(new LockInspection(ship, rows, held, locksPerRead));
    }

    /**
     * The retained audit entries.
     *
     * @return the entries, oldest first
     */
    public List<LockAuditEntry> audit() {
        return List.copyOf(audit);
    }

    /**
     * Releases rate state when an operator session closes.
     *
     * @param principal the operator
     */
    public void release(String principal) {
        windows.remove(Objects.requireNonNull(principal, "principal"));
    }

    /**
     * How many operators currently hold rate state.
     *
     * @return the count, never above the configured maximum
     */
    public int trackedPrincipals() {
        return windows.size();
    }

    private static LockInspection.LockRow row(LockRecord lock, TickStamp now) {
        LockCycle cycle = lock.cycle();
        return new LockInspection.LockRow(
                lock.observer(),
                lock.target(),
                lock.contact(),
                cycle.state(),
                lock.lastCause(),
                lock.deliveredQualityPermille(),
                cycle.progressPermille(),
                cycle.graceTicksRemaining(),
                cycle.retentionTicksRemaining(),
                lock.interferencePermille(),
                openTicks(lock, now));
    }

    private static int openTicks(LockRecord lock, TickStamp now) {
        long open = now.tick() - lock.openedAt().tick();
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, open));
    }

    private void record(LockAuditEntry entry) {
        if (audit.size() >= auditCapacity) {
            audit.removeFirst();
        }
        audit.addLast(entry);
    }

    /**
     * Admits one read, or names why not.
     *
     * <p>A tick before the one this principal last used is {@link InspectionRefusal#STALE_TICK}
     * rather than a fresh window, because a caller that chooses its own {@code TickStamp} would
     * otherwise reopen an exhausted window by replaying an earlier tick.
     *
     * <p>This note used to record that {@code PermissionedKnowledgeInspector} was the one surface
     * that did not refuse a replay. Issue #145 closed that, so every permissioned inspector in this
     * module now agrees, and {@code PermissionedInspectorRateWindowTest} is what keeps the next one
     * from being written the old way.
     */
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
