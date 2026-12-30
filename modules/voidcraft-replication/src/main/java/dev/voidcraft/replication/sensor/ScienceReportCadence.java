package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.sensor.Confidence;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * When an observer's Science report is due on the wire.
 *
 * <p>Issue #162's bandwidth measurement found that the report went out whole on every tick an
 * observer held any contact at all, because a contact's age — and with it its confidence, its scan
 * progress, and the solution's age and quality — changes every tick. Equality-based change
 * detection therefore never suppressed anything, and a Tactical seat holding a full contact list
 * was pushed its entire picture twenty times a second: several times ADR-0003's per-observer budget
 * on its own, and exactly the per-tick full push the issue forbids.
 *
 * <p>Two gates, the same shape as {@code BridgeReadoutCoordinator}'s:
 *
 * <ol>
 *   <li>No report goes out within {@link BridgeReadoutCadence#MIN_PUBLISH_INTERVAL_TICKS} of the
 *       last one to the same observer, whatever changed.
 *   <li>A report that differs from the last one <em>only by drift</em> — contact ages and
 *       confidence, scan progress, and the solution's age and quality — waits for
 *       {@link #DRIFT_REFRESH_TICKS}. A contact appearing or leaving, a tier earned or shed, a
 *       disclosed value changing, a lock moving, a designation, the interference band or the
 *       point-defense array changing are all structural and go out at the first gate.
 * </ol>
 *
 * <p>Nothing is withheld: every report is still the observer's whole current picture, and a drift
 * the second gate holds back is carried by the next report, structural or not. What changes is only
 * how often an unchanged picture is re-sent to say it has aged.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance.
 */
public final class ScienceReportCadence {

    /** How often a report that has only aged is re-sent: once a second. */
    public static final int DRIFT_REFRESH_TICKS = BridgeReadoutCadence.SCIENCE_DRIFT_REFRESH_TICKS;

    private final Map<Long, Sent> sent = new LinkedHashMap<>();

    /**
     * Whether this report should be sent now.
     *
     * @param observerId the observer's actor id
     * @param report the observer's current report
     * @param tick the publishing tick
     * @return true when the report is new to this observer and a gate is open
     */
    public boolean due(long observerId, ScienceProjection report, long tick) {
        Objects.requireNonNull(report, "report");
        Sent last = sent.get(observerId);
        if (last == null) {
            return true;
        }
        if (report.equals(last.report())) {
            return false;
        }
        long since = tick - last.tick();
        if (since < 0L) {
            return true;
        }
        if (since < BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS) {
            return false;
        }
        return !settled(report).equals(last.settled()) || since >= DRIFT_REFRESH_TICKS;
    }

    /**
     * Records that a report was queued.
     *
     * @param observerId the observer's actor id
     * @param report what was sent
     * @param tick the tick it was sent on
     */
    public void sent(long observerId, ScienceProjection report, long tick) {
        sent.put(observerId, new Sent(tick, report, settled(report)));
    }

    /**
     * Forgets every observer not in {@code active}.
     *
     * <p>Returns who was forgotten so the caller can tell them: a seat that stood up still holds
     * the last report it was sent, and without a final empty one its client would keep showing a
     * picture the seat no longer has.
     *
     * @param active the observers still holding knowledge
     * @return the observers that had been sent a report and are no longer active
     */
    public Set<Long> retain(Set<Long> active) {
        Set<Long> retired = new LinkedHashSet<>(sent.keySet());
        retired.removeAll(active);
        sent.keySet().retainAll(active);
        return Set.copyOf(retired);
    }

    /**
     * The report with every drifting quantity pinned, so two reports compare equal exactly when they
     * differ by nothing but time passing and re-observation: ages, confidence, scan progress, the
     * solution's age and quality, and the knowledge version a refresh bumps without changing any
     * disclosed value.
     *
     * @param report the report
     * @return the same report with drift removed
     */
    static ScienceProjection settled(ScienceProjection report) {
        List<ContactProjection> contacts = new ArrayList<>(report.knowledge().contacts().size());
        for (ContactProjection contact : report.knowledge().contacts()) {
            contacts.add(new ContactProjection(contact.token(), contact.state(), contact.tier(), Confidence.NONE, 0,
                    contact.provenance(), contact.grants(), contact.fields()));
        }
        List<ScanProgressProjection> progress = new ArrayList<>(report.progress().size());
        for (ScanProgressProjection entry : report.progress()) {
            progress.add(new ScanProgressProjection(entry.contact(), entry.tier(), entry.deepestReachable(), 0,
                    entry.uncertaintyBand(), entry.uncertaintyBandCount()));
        }
        return new ScienceProjection(
                // The version is pinned too: the ledger bumps it on every refresh of a contact, even a
                // refresh that changed nothing disclosed, so comparing it would make every sweep
                // structural. A real change shows in the contacts themselves.
                new KnowledgeProjection(0L, contacts),
                progress,
                report.solution().map(solution -> new TargetSolutionProjection(solution.contact(), solution.tier(), 0,
                        0, solution.subsystemIndex(), solution.subsystemClass(), solution.staleSubsystem(),
                        solution.aim(), solution.surveyVersion())),
                report.locks(),
                report.interference(),
                report.pointDefense());
    }

    private record Sent(long tick, ScienceProjection report, ScienceProjection settled) {
    }
}
