package dev.voidcraft.diagnostics.atmosphere;

import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.DecompressionEntityEffect;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Bounded server-operator diagnostics for Issue #30's full pressure-to-effect chain. */
@CalledOn(ThreadRole.GAME)
public final class DecompressionInspector {

    public static final int DEFAULT_LINE_LIMIT = 128;

    private final DecompressionViewSource views;
    private final DecompressionTuning tuning;
    private final int lineLimit;

    public DecompressionInspector(DecompressionSystem system) {
        this(system, DEFAULT_LINE_LIMIT);
    }

    public DecompressionInspector(DecompressionSystem system, int lineLimit) {
        this(system, Objects.requireNonNull(system, "system").tuning(), lineLimit);
    }

    /** Narrow constructor for adapters and contract tests that already retain the immutable view. */
    public DecompressionInspector(
            DecompressionViewSource views, DecompressionTuning tuning, int lineLimit) {
        this.views = Objects.requireNonNull(views, "views");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        if (lineLimit < 1) {
            throw new IllegalArgumentException("line limit must be positive");
        }
        this.lineLimit = lineLimit;
    }

    public Optional<DecompressionShipView> inspect(ShipKey ship) {
        return views.last(Objects.requireNonNull(ship, "ship"));
    }

    /** Cause, pressure direction, bounded force, bulkhead result, and affected-entity lines. */
    public List<String> describe(ShipKey ship) {
        DecompressionShipView view = inspect(ship).orElse(null);
        if (view == null) {
            return List.of("ship " + ship.value() + " has no decompression view");
        }
        List<String> lines = new ArrayList<>();
        lines.add(String.format(
                Locale.ROOT,
                "decompression state=%d topology=%d degrade=%s sources=%d affected=%d tasks=%d",
                view.stateVersion(),
                view.topologyVersion(),
                view.degrade(),
                view.sources().size(),
                view.entityEffects().size(),
                view.tasks().size()));
        for (DecompressionSource source : view.sources()) {
            if (lines.size() >= lineLimit) {
                break;
            }
            double areaScale = Math.min(
                    tuning.maximumAreaScale(), Math.sqrt(source.areaCells()));
            double force = tuning.maximumSourceForceNewtons()
                    * source.severity() * areaScale;
            lines.add(String.format(
                    Locale.ROOT,
                    "  %s cause=%s from=%s to=%s gradient=%.0fPa area=%d severity=%.3f force<=%.1fN"
                            + " at=(%.2f,%.2f,%.2f)",
                    source.connection(),
                    source.kind(),
                    source.highPressureCompartment(),
                    source.vacuum() ? "vacuum" : source.lowPressureCompartment().orElseThrow(),
                    source.pressureGradientPascals(),
                    source.areaCells(),
                    source.severity(),
                    force,
                    source.position().x(),
                    source.position().y(),
                    source.position().z()));
        }
        for (BulkheadStatus status : view.bulkheads()) {
            if (lines.size() >= lineLimit) {
                break;
            }
            lines.add(String.format(
                    Locale.ROOT,
                    "  bulkhead=%s cell=%s mode=%s position=%s outcome=%s power=%d/%dW connection=%s",
                    status.component(),
                    status.cell(),
                    status.controlMode(),
                    status.open() ? "open" : "closed",
                    status.outcome(),
                    status.servedWatts(),
                    status.demandWatts(),
                    status.connection().map(Object::toString).orElse("none")));
        }
        for (DecompressionEntityEffect effect : view.entityEffects()) {
            if (lines.size() >= lineLimit) {
                break;
            }
            lines.add(String.format(
                    Locale.ROOT,
                    "  entity=%016x:%016x category=%s dv=%.3fm/s sources=%d nearest=%.2fm",
                    effect.entity().mostSignificantBits(),
                    effect.entity().leastSignificantBits(),
                    effect.category(),
                    effect.velocityChangeModel().length(),
                    effect.contributingSources(),
                    effect.nearestSourceDistanceMetres()));
        }
        if (view.sourceBudgetExhausted()
                || view.entityBudgetExhausted()
                || view.bulkheadBudgetExhausted()) {
            lines.add("  BUDGET EXHAUSTED source=" + view.sourceBudgetExhausted()
                    + " entity=" + view.entityBudgetExhausted()
                    + " bulkhead=" + view.bulkheadBudgetExhausted());
        }
        return List.copyOf(lines.subList(0, Math.min(lines.size(), lineLimit)));
    }
}
