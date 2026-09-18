package dev.voidcraft.client.shield;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ShieldImpactPalette;
import dev.voidcraft.client.bridge.ShieldImpactPresentation;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRippleLayers;
import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The client's bounded set of shield impacts that are currently visible, and the one place a
 * committed severity becomes a radius, an opacity, a colour, and a lifetime — for the band, the
 * impact core, and the residual glow alike.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no Valkyrien Skies type — so
 * the whole lifetime/coalescing/cap policy is unit-testable with no game running, and the renderer
 * that does own a transform has nothing left to decide except where the ship is this frame.
 *
 * <p><b>What bounds the work.</b> An effect is keyed by {@code (ship, region)}, so a region under
 * sustained fire has exactly one live ripple no matter how fast the hits arrive: while the band is
 * live and the hits keep coming inside the tuned coalesce window of one another, each new impact
 * raises the running effect's severity without restarting it (which is what stops a strobe at
 * combat rates), and a hit that arrives after a gap longer than the window, or after the band has
 * faded, restarts the effect. The window slides with the latest hit rather than being anchored to
 * the first: anchored, continuous fire would restart the effect every {@code window + 1} ticks and
 * re-fire the bright core at three to four hertz, which is exactly the strobe — and exactly the
 * photosensitive band — the rule exists to keep out. That caps a ship at
 * six effects — one per {@link ShieldRegion} — before the per-ship cap is even consulted, and the
 * total cap then bounds a client watching many ships at once. Per-frame cost is therefore a
 * function of visible impacts, exactly as Issue #22's performance section requires, and never of
 * ship block count or hit rate.
 *
 * <p><b>Three layers, one clock.</b> Issue #150 layered the effect: a bright core at the anchor
 * that decays fastest, the expanding band, and a faint residual glow over the struck region that
 * holds while the band is live and decays after it has gone. All three are driven from one
 * {@code startTick} and one severity through {@link ShieldImpactPresentation}, so the glow tail is
 * part of the same effect rather than a second entry in the store — a region in its glow phase
 * still holds its one {@code (ship, region)} slot, still counts against the caps, and is still
 * restarted by the next hit outside the coalesce window. An effect therefore lives for the band's
 * tuned lifetime plus a severity-scaled tail, which is where "severity changes lifetime" comes
 * from.
 *
 * <p><b>What it may not do.</b> Nothing here decides whether an impact happened, which region it
 * hit, or how severe it was; all three arrive already committed by the server. This class only
 * decides how to show them, and every accessibility damping it applies routes through
 * {@link ShieldImpactPresentation} and {@link ShieldImpactPalette} rather than re-deciding the
 * rules locally.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance. It is not
 * synchronized, and a caller that needs it from another thread must hand the work over rather
 * than lock it.
 */
public final class ShieldImpactEffects {

    private final ShieldFeedbackTuning tuning;
    private final Map<Long, Map<ShieldRegion, Effect>> byShip = new LinkedHashMap<>();

    /**
     * @param tuning the presentation bounds this store enforces
     */
    public ShieldImpactEffects(ShieldFeedbackTuning tuning) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /** A store with the shipped default bounds. */
    public ShieldImpactEffects() {
        this(ShieldFeedbackTuning.defaults());
    }

    /**
     * Records one committed impact and returns the one-shot cue a caller should fire for it.
     *
     * @param shipId the renderer's identity for the struck ship
     * @param anchor the server-computed ship-local face anchor
     * @param severity the committed severity
     * @param collapsed whether the impact collapsed the region
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     * @return the audio/text cue for this impact, empty when the outcome carries no signal at all
     */
    public Optional<ImpactCue> accept(
            long shipId,
            ShieldSurfaceAnchor anchor,
            ShieldImpactSeverity severity,
            boolean collapsed,
            long nowTick,
            AccessibilityConfig config) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        prune(nowTick);
        // A NONE outcome is a hit that reached the shield with nothing to show for it: a full
        // bypass, or a zero-energy stimulus. It produces no effect at all — not a stored one, not
        // a silent one — because every consumer of this store is a feedback surface, and an alarm,
        // a status line, or a live-effect count for "nothing happened" is the fabricated feedback
        // ADR-0002's causal rule and this project's seventh design pillar both forbid. The server
        // does not send one either; this is the second of the two guards.
        if (severity == ShieldImpactSeverity.NONE) {
            return Optional.empty();
        }
        Map<ShieldRegion, Effect> ship =
                byShip.computeIfAbsent(shipId, key -> new EnumMap<>(ShieldRegion.class));
        Effect existing = ship.get(anchor.region());
        if (existing != null && existing.absorbs(nowTick, tuning)) {
            // Inside the window the running ripple absorbs the new hit: it may only get worse,
            // and it does not restart. Restarting here is what would strobe under sustained fire.
            ship.put(anchor.region(),
                    existing.absorbing(anchor, severity, collapsed, nowTick, config));
        } else {
            // A hit that lands in a region's residual-glow tail restarts it: the decaying glow is
            // replaced by the new hit's own held glow, which can step darker for a lighter hit.
            // Accepted rather than blended — the new band and core are what the eye follows, and
            // the glow is the settling of the field behind them, so it settles to the new hit's.
            ship.put(anchor.region(),
                    new Effect(anchor, severity, collapsed, nowTick, config));
        }
        enforceCaps(shipId);
        return Optional.of(new ImpactCue(
                anchor.region(),
                severity,
                collapsed,
                ShieldImpactPresentation.audioVolume(severity, config),
                ShieldImpactPresentation.statusKey(severity),
                ShieldImpactPalette.rgb(severity, config)));
    }

    /**
     * Every ripple a renderer should draw this frame, grouped by ship.
     *
     * <p>Expired effects are dropped first, so a caller never has to prune separately, and a
     * severity that carries no visible signal contributes no ripple rather than a zero-radius one.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return one entry per ship that has at least one visible ripple
     */
    public List<ShipRipples> ripples(long nowTick, double partialTick) {
        if (!Double.isFinite(partialTick) || partialTick < 0.0 || partialTick > 1.0) {
            throw new IllegalArgumentException("partial tick must be in [0, 1], got " + partialTick);
        }
        prune(nowTick);
        List<ShipRipples> out = new ArrayList<>(byShip.size());
        for (Map.Entry<Long, Map<ShieldRegion, Effect>> entry : byShip.entrySet()) {
            List<ShieldRippleSpec> specs = new ArrayList<>(entry.getValue().size());
            for (Effect effect : entry.getValue().values()) {
                effect.spec(nowTick, partialTick, tuning).ifPresent(specs::add);
            }
            if (!specs.isEmpty()) {
                out.add(new ShipRipples(entry.getKey(), List.copyOf(specs)));
            }
        }
        return List.copyOf(out);
    }

    /**
     * The strongest live impact on one ship, for bridge/interior feedback.
     *
     * <p>Interior feedback answers "what is happening to my ship", not "what happened to each
     * face", so the loudest live effect wins rather than six competing shakes. An effect in its
     * residual-glow phase no longer drives the bridge: the glow is the exterior field settling,
     * not a hit still being taken, and a status line that outlived the band would tell the crew a
     * hit was still landing when it was not.
     *
     * @param shipId the ship the viewer is aboard
     * @param nowTick the current client tick
     * @return the feedback to apply, empty when no band is live
     */
    public Optional<BridgeFeedback> bridgeFeedback(long shipId, long nowTick) {
        prune(nowTick);
        Map<ShieldRegion, Effect> ship = byShip.get(shipId);
        if (ship == null || ship.isEmpty()) {
            return Optional.empty();
        }
        Effect worst = null;
        for (Effect candidate : ship.values()) {
            if (!candidate.bandLive(nowTick, tuning)) {
                continue;
            }
            if (worst == null || candidate.severity.ordinal() > worst.severity.ordinal()) {
                worst = candidate;
            }
        }
        return worst == null ? Optional.empty() : Optional.of(worst.feedback(nowTick, tuning));
    }

    /**
     * Drops every effect, for a disconnect, dimension change, or resource reload.
     *
     * <p>A client that reconnects starts from nothing rather than from a ripple anchored to a ship
     * whose identity the server may have re-minted in the meantime.
     */
    public void clear() {
        byShip.clear();
    }

    /**
     * Drops every effect belonging to one ship, for an unload.
     *
     * @param shipId the ship that went away
     */
    public void forget(long shipId) {
        byShip.remove(shipId);
    }

    /**
     * How many effects are live right now, across every ship.
     *
     * @param nowTick the current client tick
     * @return the live count, never above the configured total cap
     */
    public int activeCount(long nowTick) {
        prune(nowTick);
        return liveCount();
    }

    private int liveCount() {
        int total = 0;
        for (Map<ShieldRegion, Effect> ship : byShip.values()) {
            total += ship.size();
        }
        return total;
    }

    private void prune(long nowTick) {
        byShip.values().removeIf(ship -> {
            ship.values().removeIf(effect -> effect.expired(nowTick, tuning));
            return ship.isEmpty();
        });
    }

    private void enforceCaps(long shipId) {
        Map<ShieldRegion, Effect> ship = byShip.get(shipId);
        if (ship != null) {
            while (ship.size() > tuning.maxActivePerShip()) {
                evictOldest(ship);
            }
        }
        int total = liveCount();
        while (total > tuning.maxActiveTotal()) {
            Map<ShieldRegion, Effect> oldestShip = null;
            long oldestStart = Long.MAX_VALUE;
            for (Map<ShieldRegion, Effect> candidate : byShip.values()) {
                for (Effect effect : candidate.values()) {
                    if (effect.startTick < oldestStart) {
                        oldestStart = effect.startTick;
                        oldestShip = candidate;
                    }
                }
            }
            if (oldestShip == null) {
                return;
            }
            evictOldest(oldestShip);
            byShip.values().removeIf(Map::isEmpty);
            total--;
        }
    }

    private static void evictOldest(Map<ShieldRegion, Effect> ship) {
        ShieldRegion oldest = null;
        long oldestStart = Long.MAX_VALUE;
        for (Map.Entry<ShieldRegion, Effect> entry : ship.entrySet()) {
            if (entry.getValue().startTick < oldestStart) {
                oldestStart = entry.getValue().startTick;
                oldest = entry.getKey();
            }
        }
        if (oldest != null) {
            ship.remove(oldest);
        }
    }

    /** One ship's visible ripples this frame. */
    public record ShipRipples(long shipId, List<ShieldRippleSpec> ripples) {

        public ShipRipples {
            Objects.requireNonNull(ripples, "ripples");
            ripples = List.copyOf(ripples);
        }
    }

    /**
     * The one-shot cue for a newly arrived impact: what to play, what to say, and in what colour.
     *
     * @param region the struck face
     * @param severity the committed severity
     * @param collapse whether the region collapsed
     * @param audioVolume the volume an impact sample should play at, already scaled by the
     *     viewer's volume setting
     * @param statusKey the namespaced text status, always present so colour is never the only
     *     channel
     * @param colorRgb the packed opaque colour this severity reads as for this viewer
     */
    public record ImpactCue(
            ShieldRegion region,
            ShieldImpactSeverity severity,
            boolean collapse,
            double audioVolume,
            String statusKey,
            int colorRgb) {

        public ImpactCue {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(statusKey, "statusKey");
        }
    }

    /**
     * Continuous bridge/interior feedback for the ship a viewer is aboard.
     *
     * @param region the face driving the feedback
     * @param severity the committed severity
     * @param shakeMagnitude bounded shake in {@code [0, 1]}, already zeroed for a reduced-motion
     *     or reduced-shake viewer
     * @param flashIntensity bounded flash in {@code [0, 1]}, already damped for a reduced-flash
     *     viewer
     * @param colorArgb the packed colour, already resolved against the viewer's colour preference
     * @param statusKey the namespaced text status
     */
    public record BridgeFeedback(
            ShieldRegion region,
            ShieldImpactSeverity severity,
            double shakeMagnitude,
            double flashIntensity,
            int colorArgb,
            String statusKey) {

        public BridgeFeedback {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(statusKey, "statusKey");
        }
    }

    private static final class Effect {

        private final ShieldSurfaceAnchor anchor;
        private final ShieldImpactSeverity severity;
        private final boolean collapsed;
        private final long startTick;
        private final long lastHitTick;
        private final AccessibilityConfig config;

        private Effect(
                ShieldSurfaceAnchor anchor,
                ShieldImpactSeverity severity,
                boolean collapsed,
                long startTick,
                AccessibilityConfig config) {
            this(anchor, severity, collapsed, startTick, startTick, config);
        }

        private Effect(
                ShieldSurfaceAnchor anchor,
                ShieldImpactSeverity severity,
                boolean collapsed,
                long startTick,
                long lastHitTick,
                AccessibilityConfig config) {
            this.anchor = anchor;
            this.severity = severity;
            this.collapsed = collapsed;
            this.startTick = startTick;
            this.lastHitTick = lastHitTick;
            this.config = config;
        }

        /**
         * Whether a hit arriving now folds into this effect rather than restarting it: the band
         * must still be live, and the hit must land inside the coalesce window of the previous
         * one. Measured from the previous hit, not the first, so continuous fire is absorbed for
         * the whole band and restarts only once the band has faded.
         */
        private boolean absorbs(long nowTick, ShieldFeedbackTuning tuning) {
            return bandLive(nowTick, tuning)
                    && nowTick - lastHitTick <= tuning.coalesceWindowTicks();
        }

        /**
         * Folds a new hit into this running effect without restarting its animation.
         *
         * <p>Severity is the maximum of the two and {@code collapsed} is the disjunction, because
         * neither may be walked back by a lighter follow-up hit. Everything else takes the newer
         * value: the anchor, so two hits on opposite corners of a face do not both draw at the
         * first corner, and the accessibility settings, so a viewer who changes them mid-combat is
         * not held to the old ones for the rest of the effect's life. Only {@code startTick} is
         * kept, and keeping it is the whole point — it is what stops sustained fire strobing. The
         * hit tick advances, so the coalesce window slides with the fire.
         */
        private Effect absorbing(
                ShieldSurfaceAnchor newAnchor,
                ShieldImpactSeverity newSeverity,
                boolean newCollapsed,
                long hitTick,
                AccessibilityConfig newConfig) {
            ShieldImpactSeverity worst =
                    newSeverity.ordinal() > severity.ordinal() ? newSeverity : severity;
            return new Effect(
                    newAnchor, worst, collapsed || newCollapsed, startTick, hitTick, newConfig);
        }

        private int glowTicks(ShieldFeedbackTuning tuning) {
            return ShieldImpactPresentation.residualGlowTicks(severity, tuning.lifetimeTicks());
        }

        private boolean expired(long nowTick, ShieldFeedbackTuning tuning) {
            return nowTick - startTick >= tuning.lifetimeTicks() + glowTicks(tuning);
        }

        private boolean bandLive(long nowTick, ShieldFeedbackTuning tuning) {
            return nowTick - startTick < tuning.lifetimeTicks();
        }

        /** How far through the band's lifetime, {@code [0, 1]}; held at one through the glow tail. */
        private double age(long nowTick, double partialTick, ShieldFeedbackTuning tuning) {
            double elapsed = (nowTick - startTick) + partialTick;
            return clampUnit(elapsed / tuning.lifetimeTicks());
        }

        /** How far through the residual-glow tail, {@code [0, 1]}; zero while the band is live. */
        private double glowAge(long nowTick, double partialTick, ShieldFeedbackTuning tuning) {
            int tail = glowTicks(tuning);
            if (tail <= 0) {
                return 1.0;
            }
            double elapsed = (nowTick - startTick) + partialTick - tuning.lifetimeTicks();
            return clampUnit(elapsed / tail);
        }

        private Optional<ShieldRippleSpec> spec(
                long nowTick, double partialTick, ShieldFeedbackTuning tuning) {
            double strength = ShieldImpactPresentation.rippleRadius(severity);
            double opacityCeiling = ShieldImpactPresentation.flashIntensity(severity, config);
            if (strength <= 0.0 || opacityCeiling <= 0.0) {
                return Optional.empty();
            }
            double age = age(nowTick, partialTick, tuning);
            double growth = ShieldImpactPresentation.rippleGrowth(age, config);
            double cap = anchor.rippleRadiusCapMetres();
            double finalRadius = Math.min(cap * strength, cap);
            double radius = finalRadius * growth;
            double opacity = clampUnit(opacityCeiling * (1.0 - age));
            // The core is the flash of the hit itself, so it decays fastest: quadratic in age
            // where the band is linear, which is what makes the centre read as a flash that the
            // band spreads out from rather than as a second, smaller band.
            double coreOpacity = clampUnit(
                    ShieldImpactPresentation.coreIntensity(severity, config)
                            * (1.0 - age) * (1.0 - age));
            // The glow holds while the band is live and decays only once the band has gone, so
            // the struck region stays faintly energised after the wavefront has passed over it.
            double glowOpacity = clampUnit(
                    ShieldImpactPresentation.residualGlowIntensity(severity, config)
                            * (1.0 - glowAge(nowTick, partialTick, tuning)));
            if (radius <= 0.0 || (opacity <= 0.0 && coreOpacity <= 0.0 && glowOpacity <= 0.0)) {
                return Optional.empty();
            }
            ShieldRippleLayers layers = new ShieldRippleLayers(
                    cap * ShieldImpactPresentation.coreRadius(severity),
                    coreOpacity,
                    ShieldImpactPalette.coreArgb(severity, config, coreOpacity),
                    finalRadius,
                    glowOpacity,
                    ShieldImpactPalette.argb(severity, config, glowOpacity));
            return Optional.of(new ShieldRippleSpec(
                    anchor.region(),
                    anchor,
                    radius,
                    opacity,
                    collapsed,
                    ShieldImpactPalette.argb(severity, config, opacity),
                    (int) Math.round(age * 1000.0),
                    layers));
        }

        private BridgeFeedback feedback(long nowTick, ShieldFeedbackTuning tuning) {
            double remaining = 1.0 - age(nowTick, 0.0, tuning);
            double shake = clampUnit(
                    ShieldImpactPresentation.shakeMagnitude(severity, config) * remaining);
            double flash = clampUnit(
                    ShieldImpactPresentation.flashIntensity(severity, config) * remaining);
            return new BridgeFeedback(
                    anchor.region(),
                    severity,
                    shake,
                    flash,
                    ShieldImpactPalette.argb(severity, config, flash),
                    ShieldImpactPresentation.statusKey(severity));
        }

        private static double clampUnit(double value) {
            return Math.max(0.0, Math.min(1.0, value));
        }
    }
}
