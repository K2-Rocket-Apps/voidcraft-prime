package dev.voidcraft.application.sensor;

import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.SensorObserverSync;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.domain.sensor.SensorSweepResult;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One tick of the sensor subsystem, in the order the stages depend on each other.
 *
 * <p>The order is the whole content of this class, and each step is where it is for a reason.
 *
 * <ol>
 *   <li><b>Reconcile observers.</b> A crew member who sat down this tick has to exist before the
 *       sweep can give them a contact, and one who stood up has to stop existing before anything
 *       else touches their knowledge.
 *   <li><b>Expire electronic warfare.</b> A spoof that ended must not distort this tick's returns,
 *       and expiring after the sweep would apply every effect exactly one tick too long.
 *   <li><b>Sweep.</b> Bounded, round-robin, and the only step that writes new knowledge.
 *   <li><b>Share.</b> After the sweep, because sharing copies first-hand knowledge and a contact
 *       acquired this tick should be shareable this tick rather than next.
 *   <li><b>Age.</b> Last, so a contact refreshed by this tick's sweep is not aged by the same tick
 *       that refreshed it.
 * </ol>
 *
 * <p>Sharing runs on a per-tick contribution budget rather than to completion, because its natural
 * shape is every observer times every crewmate and that is the unbounded per-tick work the
 * architecture rules forbid.
 */
@CalledOn(ThreadRole.GAME)
public final class SensorTickDriver {

    /** How many contacts one tick of sharing may contribute, by default. */
    public static final int DEFAULT_SHARE_BUDGET = 16;

    private final SensorObserverSync observers;
    private final SpoofOverlay spoof;
    private final SensorSweep sweep;
    private final KnowledgeLedger ledger;
    private final int shareBudget;

    /**
     * @param observers keeps the observer set equal to the seated crew
     * @param spoof the electronic-warfare overlay whose effects expire
     * @param sweep the authoritative sweep
     * @param ledger the authoritative knowledge ledger
     */
    public SensorTickDriver(
            SensorObserverSync observers,
            SpoofOverlay spoof,
            SensorSweep sweep,
            KnowledgeLedger ledger) {
        this(observers, spoof, sweep, ledger, DEFAULT_SHARE_BUDGET);
    }

    /**
     * @param observers keeps the observer set equal to the seated crew
     * @param spoof the electronic-warfare overlay whose effects expire
     * @param sweep the authoritative sweep
     * @param ledger the authoritative knowledge ledger
     * @param shareBudget how many contacts one tick of sharing may contribute, non-negative
     */
    public SensorTickDriver(
            SensorObserverSync observers,
            SpoofOverlay spoof,
            SensorSweep sweep,
            KnowledgeLedger ledger,
            int shareBudget) {
        this.observers = Objects.requireNonNull(observers, "observers");
        this.spoof = Objects.requireNonNull(spoof, "spoof");
        this.sweep = Objects.requireNonNull(sweep, "sweep");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        if (shareBudget < 0) {
            throw new IllegalArgumentException(
                    "share budget must not be negative, got " + shareBudget);
        }
        this.shareBudget = shareBudget;
    }

    /**
     * Runs one tick.
     *
     * @param now the current tick
     * @return what the sweep did
     */
    public SensorSweepResult tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        observers.sync(now);
        spoof.expire(now);
        SensorSweepResult result = sweep.tick(now);
        ledger.share(now, shareBudget);
        ledger.tick(now);
        return result;
    }
}
