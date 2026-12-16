package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.ContactTrace;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Formats retained collision state on request; it does not solve physics or query hull blocks. */
public final class CollisionInspector {
    private CollisionInspector() { }

    /** Inspect one ship's current or retained contact against a configuration with every gate off. */
    public static List<String> inspect(ContactEpisodeBook book, ShipKey ship, Optional<String> requested,
            long nowNanos) {
        return inspect(book, ship, requested, nowNanos, CollisionConfig.GATES_OFF);
    }

    /** The configuration is the current server setting; stored slices retain their own calibration version. */
    public static List<String> inspect(ContactEpisodeBook book, ShipKey ship, Optional<String> requested,
            long nowNanos, CollisionConfig config) {
        return inspect(book, ship, requested, nowNanos, config, witness -> Optional.empty());
    }

    /**
     * As {@link #inspect(ContactEpisodeBook, ShipKey, Optional, long, CollisionConfig)}, naming a ground contact's
     * surface (Issue #650, B3) from the world cell's material, read on the game thread when asked.
     */
    public static List<String> inspect(ContactEpisodeBook book, ShipKey ship, Optional<String> requested,
            long nowNanos, CollisionConfig config,
            java.util.function.Function<CollisionWitness, Optional<CollisionMaterialPort.Sample>> terrain) {
        List<EpisodeRecord> matchingOpen = book.snapshot().open().stream()
                .filter(e -> e.id().a().equals(ship) || e.id().b().map(ship::equals).orElse(false)).toList();
        List<EpisodeRecord> open = matchingOpen.subList(0,
                Math.min(matchingOpen.size(), ContactEpisodeBook.MAX_OPEN_PER_SHIP));
        List<EpisodeRecord> recent = book.recentOf(ship);
        List<EpisodeRecord> available = new ArrayList<>(open);
        available.addAll(recent);
        List<String> lines = new ArrayList<>();
        lines.add("collision " + ship + ": open=" + matchingOpen.size() + " shown=" + open.size()
                + " cap=" + ContactEpisodeBook.MAX_OPEN_PER_SHIP
                + " closed=" + recent.size() + " cap=" + ContactEpisodeBook.MAX_RECENT_PER_SHIP
                + " history-ships-cap=" + ContactEpisodeBook.MAX_HISTORY_SHIPS);
        book.latestWitness(ship).ifPresent(result -> lines.add("last delivered witness #645: step=" + result.callback()
                + " classification=" + result.classification() + " reason=" + result.reason()
                + " (discovery, not episode admission) witness-ships-cap=" + ContactEpisodeBook.MAX_WITNESS_SHIPS));
        for (EpisodeRecord item : available) {
            lines.add("  episode-index #647: " + item.id().text() + " state=" + item.state() + " first="
                    + item.first().callback() + " last=" + item.last().callback());
        }
        Optional<EpisodeRecord> selected = requested.isPresent()
                ? available.stream().filter(e -> e.id().text().equals(requested.get())).findFirst()
                : open.isEmpty() ? recent.stream().reduce((a, b) -> b) : Optional.of(open.get(open.size() - 1));
        if (selected.isEmpty()) {
            lines.add(requested.isPresent() ? "episode not retained for this ship: " + requested.get()
                    : "no contact episode retained (#645 witness, #647 episodes)");
            return lines;
        }
        EpisodeRecord episode = selected.get();
        var diagnostic = book.diagnostic(episode.id());
        if (diagnostic.isPresent()) {
            var evidence = diagnostic.get();
            var witness = evidence.witness();
            var cellB = witness.bodyB() instanceof CollisionWitness.Body body ? body.cell()
                    : ((CollisionWitness.Terrain) witness.bodyB()).cell();
            long age = nowNanos - witness.bodyA().after().capturedNanos();
            lines.add("witness #645: step=" + witness.bodyA().after().callback() + " age-ns="
                    + (age < 0 ? "unavailable" : age) + " confidence=" + witness.confidence()
                    + " provenance=" + witness.provenance() + " refusal="
                    + evidence.refusal().map(r -> r.refusal() + ":" + r.detail()).orElse("none")
                    + " selected-cell-A=" + witness.bodyA().cell() + " selected-cell-B=" + cellB
                    + " selected-point=" + witness.point());
        } else {
            lines.add("witness #645: unavailable (not retained across restart or evicted)");
        }
        lines.add("episode #647: " + episode.id().text() + " " + episode.a().ship() + " vs "
                + episode.b().map(b -> b.ship().toString()).orElse("terrain") + " state=" + episode.state()
                + " pulses=" + episode.pulses() + " first=" + episode.first().callback() + " last="
                + episode.last().callback() + " continuing=" + episode.continuing());
        lines.add("authorization #664: " + episode.authorization().describe());
        if (episode.b().isEmpty()) {
            lines.add("ground #650: " + diagnostic.map(evidence -> GroundContactPolicy.classify(evidence.witness(),
                    evidence.trace(), episode.authorization(), terrain.apply(evidence.witness())).describe())
                    .orElse("unavailable (opening evidence not retained)"));
        }
        var grants = book.authorizations().grantsOf(ship, book.snapshot().tick());
        lines.add("grants #664: " + (grants.isEmpty() ? "none held by " + ship : grants.size() + " held, cap="
                + ContactAuthorizations.MAX_GRANTS_PER_SHIP));
        for (var grant : grants) {
            lines.add("  grant " + grant.cause() + " (" + grant.cause().kind() + ") scope=" + grant.scope()
                    + " tolerance=" + grant.tolerance() + " m/s until-tick=" + grant.untilTick());
        }
        book.snapshot().events().stream().filter(event -> event.episode().map(episode.id()::equals).orElse(false))
                .reduce((first, last) -> last).ifPresent(event -> lines.add("last book event #647: " + event.kind()
                        + " tick=" + event.tick() + " detail=" + event.detail() + " event-cap="
                        + ContactEpisodeBook.MAX_EVENTS));
        if (diagnostic.isPresent() && diagnostic.get().trace().isPresent()) {
            ContactTrace trace = diagnostic.get().trace().get();
            lines.add(String.format(Locale.ROOT,
                    "kinematics #646: velocityA=%s velocityB=%s normal=%s closing=%.3f sliding=%.3f"
                            + " effective-mass=%.3f kg", trace.bodyA().pointVelocity(), trace.bodyB().pointVelocity(),
                    trace.normalBToA(), trace.closingSpeed(), trace.slipSpeed(), trace.effectiveNormalMassKg()));
            lines.add(String.format(Locale.ROOT,
                    "physics J #646: available=%.3f ideal-rebound=%.3f ideal-dissipated=%.3f authorized=%d basis=%s",
                    trace.ledger().priorNormalEnergy(), trace.ledger().idealRebound(),
                    trace.ledger().idealDissipated(), trace.ledger().authorizedJoules().value(),
                    trace.ledger().basis()));
            var budget = ImpactBudget.measure(diagnostic.get());
            lines.add(String.format(Locale.ROOT,
                    "response J: relative-pre=%.3f relative-post=%.3f external=%.3f loss=%d slide=%d normal=%d",
                    budget.before(), budget.after(), budget.external(), budget.loss(), budget.slide(),
                    budget.normal()));
            trace.ledger().observed().ifPresent(observed -> lines.add(String.format(Locale.ROOT,
                    "measured J #646: pre=%.3f post=%.3f external=%.3f dissipated=%.3f unattributed=%.3f",
                    observed.preKinetic(), observed.postKinetic(), observed.externalWork(),
                    observed.observedDissipated(), observed.unattributed())));
        } else {
            lines.add("kinematics #646: original solve unavailable");
        }
        WorkLedger ledger = episode.ledger();
        long error = ledger.generated() - ledger.pending() - ledger.reserved() - ledger.consumed()
                - ledger.releasedTotal();
        lines.add("work J #647: generated=" + ledger.generated() + " pending=" + ledger.pending()
                + " reserved=" + ledger.reserved() + " consumed=" + ledger.consumed() + " released="
                + ledger.releasedTotal() + " reasons=" + ledger.released() + " error=" + error);
        lines.add("conversion #660: configured-calibration="
                + config.calibration().map(c -> Integer.toString(c.version())).orElse("none")
                + " slices=" + episode.slices().size() + " cap=" + EpisodeRecord.MAX_SLICES);
        for (var slice : episode.slices()) {
            lines.add("  slice=" + slice.sequence() + " state=" + slice.state() + " calibration="
                    + slice.calibrationVersion() + " EU-A=" + slice.euA() + " EU-B=" + slice.euB()
                    + " consumed-A=" + slice.consumedA() + " consumed-B=" + slice.consumedB()
                    + " refused=" + slice.refused());
        }
        lines.add("patches #647: retained=" + episode.patches().size() + " cap=" + EpisodeRecord.MAX_PATCHES
                + " received=" + diagnostic.map(d -> Integer.toString(d.totalPatches())).orElse("unavailable"));
        for (var patch : episode.patches()) {
            lines.add("  A=" + patch.cellA() + " B=" + patch.cellB() + " point=" + patch.world()
                    + " normal=" + patch.normal());
        }
        long slide = episode.entries().stream().filter(entry -> entry.type() == EpisodeRecord.EntryType.SLIDE)
                .mapToLong(EpisodeRecord.Entry::joules).sum();
        lines.add("generated J before caps #647: impact=" + (ledger.generated() - slide) + " slide=" + slide
                + " separated=" + episode.separated());
        lines.add("pending J is a balance, not a scheduled slice. See collision stats for ground #651 and ram #669"
                + " commits, cursors and refusals.");
        String reason = episode.history().isEmpty() ? "none retained"
                : episode.history().get(episode.history().size() - 1).reason().toString();
        lines.add("closure #647: state=" + episode.state() + " reason=" + reason + " transitions="
                + episode.history().size() + " cap=" + EpisodeRecord.MAX_HISTORY);
        return List.copyOf(lines);
    }
}
