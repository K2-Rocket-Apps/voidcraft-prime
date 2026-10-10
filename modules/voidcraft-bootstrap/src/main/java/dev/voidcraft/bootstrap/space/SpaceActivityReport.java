package dev.voidcraft.bootstrap.space;

import dev.voidcraft.domain.content.ActivationEvent;
import dev.voidcraft.domain.content.ActivationSnapshot;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationState;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.replication.space.SpaceSkyService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The text of {@code /voidcraftdev space activity} and {@code space objects verify}: fixed shapes, because
 * {@code scripts/space-realization-smoke.sh} reads them and a test pins them.
 */
final class SpaceActivityReport {

    /** The most tracked objects listed: the deferred of a dense field can be hundreds. */
    static final int MAX_ENTRY_LINES = 100;

    private SpaceActivityReport() {
    }

    /**
     * @param snapshot what activation reports
     * @return a summary line, a placer line, a line counting every cause, one line per tracked object, and the
     *     recent events
     */
    static List<String> lines(ActivationSnapshot snapshot) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "space activity: tick=%d held=%d/%d deferred=%d chunks=%d/%d "
                        + "records=%d/%d realized=%d modified=%d unappliedGenerations=%d",
                snapshot.tick(), snapshot.held(), snapshot.maxActiveObjects(), snapshot.deferred(),
                snapshot.ticketedChunks(), snapshot.ticketCap(), snapshot.records(), snapshot.recordCap(),
                snapshot.realized(), snapshot.modified(), snapshot.unappliedGenerations()));
        lines.add(String.format(Locale.ROOT, "space placer: backlog=%d budget=%d maxPerTick=%d placed=%d "
                        + "examined=%d renewalSets=%d", snapshot.placerBacklog(), snapshot.placerBudget(),
                snapshot.placerMaxPerTick(), snapshot.placerTotalPlaced(), snapshot.placerTotalExamined(),
                snapshot.renewalSets()));
        StringBuilder causes = new StringBuilder("space causes:");
        for (ActivationCause cause : ActivationCause.values()) {
            causes.append(' ').append(cause).append('=').append(snapshot.counters().getOrDefault(cause, 0L));
        }
        lines.add(causes.toString());
        // Held objects first, then the deferred, each in key order; a dense field can defer hundreds, and a chat
        // line is cheap to bound where a flood of them is not.
        List<ActivationSnapshot.EntryView> shown = new ArrayList<>(snapshot.entries().stream()
                .filter(entry -> entry.state() != ActivationState.DEFERRED).toList());
        shown.addAll(snapshot.entries().stream().filter(entry -> entry.state() == ActivationState.DEFERRED).toList());
        for (ActivationSnapshot.EntryView entry : shown.subList(0, Math.min(MAX_ENTRY_LINES, shown.size()))) {
            lines.add(String.format(Locale.ROOT,
                    "  %s %s %s %s since=%d chunks=%d resident=%d realized=%b modified=%b job=%s : %s", entry.key(),
                    entry.contentClass().name().toLowerCase(Locale.ROOT), entry.state(), entry.cause(),
                    entry.sinceTick(), entry.chunks(), entry.residentChunks(), entry.realized(), entry.modified(),
                    entry.job().map(job -> job.examined() + "/" + job.total() + " placed=" + job.placed())
                            .orElse("-"), LogText.safe(entry.detail())));
        }
        if (shown.size() > MAX_ENTRY_LINES) {
            lines.add("  ... and " + (shown.size() - MAX_ENTRY_LINES) + " more objects, not listed");
        }
        lines.add("space events: " + snapshot.recentEvents().size() + " recent");
        for (ActivationEvent event : snapshot.recentEvents()) {
            lines.add(String.format(Locale.ROOT, "  %d %s %s->%s %s %s", event.tick(), event.key(), event.from(),
                    event.to(), event.cause(), LogText.safe(event.detail())));
        }
        return lines;
    }

    /**
     * @param key the object asked about
     * @param report what the audit found
     * @return one line: what was expected, present, missing and unloaded, or why it could not be counted
     */
    static String verify(CelestialKey key, SpaceSkyService.AuditReport report) {
        if (report.audit().isEmpty() || report.audit().get().refused()) {
            return "space verify " + key + ": " + LogText.safe(report.note());
        }
        var audit = report.audit().get();
        ObjectState record = report.record().orElseThrow();
        return String.format(Locale.ROOT,
                "space verify %s: expected=%d present=%d missing=%d unloaded=%d realized=%b modified=%b", key,
                audit.expected(), audit.present(), audit.missing(), audit.unloaded(), record.realized(),
                record.modified());
    }
}
