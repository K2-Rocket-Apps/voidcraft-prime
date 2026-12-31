package dev.voidcraft.client.shield;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ShieldImpactPalette;
import dev.voidcraft.client.bridge.ShieldImpactPresentation;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldHitEnergyScale;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRippleLayers;
import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayDeque;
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
 * <p><b>One colour per ship.</b> Every committed event carries the struck ship's bubble colour
 * (ADR-0063 D13), and the newest event's colour is the whole bubble's: a crew that recolours its
 * shields mid-fight is seen in the new colour from the next hit on, over every face at once, rather
 * than as a bubble patched in two colours. The colour is kept only while the ship has an effect.
 *
 * <p><b>What struck, and how hard</b> (ADR-0063's 2026-12-28 amendment). Every hit arrives with the
 * weapon or contact behind it and the energy its face absorbed, and each bubble spec carries both: the
 * energy on {@link ShieldHitEnergyScale}. When hits coalesce, the strongest hit of the coalesce window
 * decides both, so a torpedo landing among beam pulses shows as the torpedo at once, the pulses around it
 * do not take the face back from it, and once it is older than the window the fire still landing decides
 * again. Severity, reach and every Legacy value are decided exactly as before. A recovery or a strain glow
 * is no hit: {@link ShieldHitSource#OTHER} at 0. A hit from code that names no energy reads at its own
 * intensity, as {@link ShieldBubbleSpec}'s older constructor does.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance. It is not
 * synchronized, and a caller that needs it from another thread must hand the work over rather
 * than lock it.
 */
public final class ShieldImpactEffects {

    /**
     * The longest a held look — a collapsed region's dark patch, or a strained region's flicker —
     * lasts without a fresh committed event for that region, in client ticks (15 s).
     *
     * <p>Issue #151 holds those looks until the simulation says otherwise, and the simulation says so
     * with a recovery or an overload-cleared event. But that event is sent once, only to players
     * within the broadcast radius, and never when the ship itself goes away: a viewer who flew out
     * of range while a face was down, or watched a scenario delete the ship, never hears it, and the
     * patch used to stay on screen for the rest of the session. A collapsed region recovers ten
     * seconds after it goes down unless it is still overheated, so fifteen seconds without any word
     * about it means the word was missed; the ship-alert HUD, which is a replicated condition rather
     * than an event, still says whether the face is down. Any new event for the region refreshes
     * the hold.
     */
    public static final int HELD_MAX_TICKS = 300;

    private final ShieldFeedbackTuning tuning;
    private final Map<Long, Map<ShieldRegion, Effect>> byShip = new LinkedHashMap<>();
    private final Map<Long, Long> absentSince = new LinkedHashMap<>();
    /** The colour each ship's newest event carried; its whole bubble is drawn in it. */
    private final Map<Long, ShieldColour> colours = new LinkedHashMap<>();
    /** Issue #716: live flak peppers, oldest first, at most {@link #MAX_PEPPERS}. */
    private final ArrayDeque<Pepper> peppers = new ArrayDeque<>();

    /** The most flak peppers alive at once; the oldest is dropped first. */
    public static final int MAX_PEPPERS = 24;

    /** How long one pepper flash's patch of lattice glows, client ticks. */
    public static final int PEPPER_FLASH_TICKS = 8;

    /**
     * One flash of a flak pepper (Issue #716): a point on the struck face, when it fires and how big it is.
     *
     * @param point ship-local, on the face
     * @param delay ticks after the hit
     * @param sizeMetres its patch's radius
     */
    public record PepperFlash(ModelPoint point, int delay, double sizeMetres) {
        public PepperFlash {
            Objects.requireNonNull(point, "point");
            if (delay < 0 || !(sizeMetres > 0.0)) {
                throw new IllegalArgumentException("a pepper flash fires at or after the hit and has a size");
            }
        }
    }

    /**
     * One flak hit's pepper; {@code absorbedEnergy} is the energy the hit's face absorbed, EU, or not a number
     * when the caller named none.
     */
    private record Pepper(long shipId, ShieldSurfaceAnchor anchor, List<PepperFlash> flashes, double strength,
            double absorbedEnergy, ShieldColour colour, AccessibilityConfig config, long tick) {
        boolean expired(long nowTick) {
            int last = 0;
            for (PepperFlash flash : flashes) {
                last = Math.max(last, flash.delay());
            }
            return nowTick - tick > last + PEPPER_FLASH_TICKS;
        }
    }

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
     * Records one committed impact on a ship in the default colour; see
     * {@link #accept(long, ShieldSurfaceAnchor, ShieldImpactSeverity, boolean, ShieldColour, long,
     * AccessibilityConfig)}.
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
        return accept(shipId, anchor, severity, collapsed, ShieldColour.DEFAULT, nowTick, config);
    }

    /**
     * Records one committed impact and returns the one-shot cue a caller should fire for it.
     *
     * @param shipId the renderer's identity for the struck ship
     * @param anchor the server-computed ship-local face anchor
     * @param severity the committed severity
     * @param collapsed whether the impact collapsed the region
     * @param colour the struck ship's bubble colour, as the impact carried it
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     * @return the audio/text cue for this impact, empty when the outcome carries no signal at all
     */
    public Optional<ImpactCue> accept(
            long shipId,
            ShieldSurfaceAnchor anchor,
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldColour colour,
            long nowTick,
            AccessibilityConfig config) {
        return accept(shipId, anchor, severity, collapsed, colour, ShieldHitSource.OTHER, Double.NaN, nowTick, config);
    }

    /**
     * Records one committed impact, naming what struck and how much its face absorbed (ADR-0063's 2026-12-28
     * amendment), and returns the one-shot cue a caller should fire for it.
     *
     * @param shipId the renderer's identity for the struck ship
     * @param anchor the server-computed ship-local face anchor
     * @param severity the committed severity
     * @param collapsed whether the impact collapsed the region
     * @param colour the struck ship's bubble colour, as the impact carried it
     * @param source what struck the face
     * @param absorbedEnergy the energy the face absorbed, EU; not a number when the caller has none, and the
     *     hit then reads at its own intensity
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     * @return the audio/text cue for this impact, empty when the outcome carries no signal at all
     */
    public Optional<ImpactCue> accept(
            long shipId,
            ShieldSurfaceAnchor anchor,
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldColour colour,
            ShieldHitSource source,
            double absorbedEnergy,
            long nowTick,
            AccessibilityConfig config) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(source, "source");
        Hit hit = new Hit(source, absorbedEnergy, nowTick);
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(colour, "colour");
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
        // An OVERLOAD severity without the collapsed flag is a hit that overflowed a region that
        // was already down (or disabled): an enabled, standing region that overflows collapses,
        // and that hit carries COLLAPSE. There is no field there to ripple.
        boolean throughDownedField = !collapsed && severity == ShieldImpactSeverity.OVERLOAD;
        if (existing != null && existing.isImpactPath() && existing.absorbs(nowTick, tuning)) {
            // Inside the window the running ripple absorbs the new hit: it may only get worse,
            // and it does not restart. Restarting here is what would strobe under sustained fire.
            ship.put(anchor.region(),
                    existing.absorbing(anchor, severity, collapsed, nowTick, config, hit, tuning));
        } else if (existing != null && existing.kind == ShieldPresentationKind.COLLAPSE
                && throughDownedField) {
            // A hit through a face that is down keeps the collapsed look — there is nothing to
            // ripple — but the look moves to where this hit landed and its hold is refreshed. Left
            // where the face first went down, it marked a spot the later breaches were nowhere
            // near, which read as a misplaced damage marker.
            ship.put(anchor.region(), existing.followedBy(anchor, nowTick, config));
        } else if (existing != null && existing.kind == ShieldPresentationKind.OVERLOAD
                && !collapsed && !throughDownedField) {
            // A hit the strained region absorbed draws its own ripple where it landed, and the
            // strained look comes back there once the ripple is done. Holding the strain patch
            // through the hit meant sustained fire on a hot face showed no hits at all.
            ship.put(anchor.region(),
                    Effect.impact(anchor, severity, false, nowTick, config, hit).resumingOverload());
        } else {
            // A hit that lands in a region's residual-glow tail restarts it: the decaying glow is
            // replaced by the new hit's own held glow, which can step darker for a lighter hit.
            // Accepted rather than blended — the new band and core are what the eye follows, and
            // the glow is the settling of the field behind them, so it settles to the new hit's.
            ship.put(anchor.region(), Effect.impact(anchor, severity, collapsed, nowTick, config, hit));
        }
        colours.put(shipId, colour);
        enforceCaps(shipId);
        ShieldPresentationKind kind =
                collapsed ? ShieldPresentationKind.COLLAPSE : ShieldPresentationKind.ABSORPTION;
        return Optional.of(new ImpactCue(
                anchor.region(),
                kind,
                severity,
                collapsed,
                ShieldImpactPresentation.audioVolume(severity, config),
                ShieldImpactPresentation.statusKey(severity),
                ShieldImpactPalette.rgb(severity, config)));
    }

    /**
     * Records a committed sustained-overload transition on a ship in the default colour; see
     * {@link #acceptOverload(long, ShieldSurfaceAnchor, boolean, ShieldColour, long, AccessibilityConfig)}.
     *
     * @param shipId the renderer's identity for the affected ship
     * @param anchor the server-computed face-centre anchor for the affected region
     * @param engaged true when the region just entered sustained load, false when it just left it
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     * @return the audio/text cue for this transition
     */
    public Optional<ImpactCue> acceptOverload(
            long shipId,
            ShieldSurfaceAnchor anchor,
            boolean engaged,
            long nowTick,
            AccessibilityConfig config) {
        return acceptOverload(shipId, anchor, engaged, ShieldColour.DEFAULT, nowTick, config);
    }

    /**
     * Records a committed Issue #151 sustained-overload transition and returns the one-shot cue a
     * caller should fire for it.
     *
     * <p>Unlike {@link #accept}, this carries no severity: the server-committed signal is an edge
     * — the region's alarm level entering or leaving sustained load — never a per-hit value, which
     * is what keeps this presentation driven by real emitter state rather than by hit count.
     *
     * @param shipId the renderer's identity for the affected ship
     * @param anchor the server-computed face-centre anchor for the affected region
     * @param engaged true when the region just entered sustained load, false when it just left it
     * @param colour the ship's bubble colour, as the transition carried it
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     * @return the audio/text cue for this transition
     */
    public Optional<ImpactCue> acceptOverload(
            long shipId,
            ShieldSurfaceAnchor anchor,
            boolean engaged,
            ShieldColour colour,
            long nowTick,
            AccessibilityConfig config) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(colour, "colour");
        Objects.requireNonNull(config, "config");
        prune(nowTick);
        Map<ShieldRegion, Effect> ship =
                byShip.computeIfAbsent(shipId, key -> new EnumMap<>(ShieldRegion.class));
        Effect existing = ship.get(anchor.region());
        if (engaged) {
            // A collapsed region stays shown as collapsed; the server-side edge detection already
            // excludes a collapsed region from "overloaded" (ShieldPowerSystem.overloaded), so this
            // guard is a defensive second guard against an inconsistent or reordered arrival. A
            // ripple still running keeps running, and the strain look takes over when it ends.
            if (existing != null && existing.kind == ShieldPresentationKind.ABSORPTION) {
                ship.put(anchor.region(), existing.resumingOverload());
            } else if (existing == null || existing.kind != ShieldPresentationKind.COLLAPSE) {
                ship.put(anchor.region(), Effect.overload(anchor, nowTick, config));
            }
        } else if (existing != null && existing.kind == ShieldPresentationKind.OVERLOAD) {
            ship.remove(anchor.region());
            if (ship.isEmpty()) {
                byShip.remove(shipId);
            }
        } else if (existing != null && existing.resumeOverload) {
            ship.put(anchor.region(), existing.withoutOverloadResume());
        }
        colours.put(shipId, colour);
        enforceCaps(shipId);
        return Optional.of(new ImpactCue(
                anchor.region(),
                ShieldPresentationKind.OVERLOAD,
                ShieldImpactSeverity.OVERLOAD,
                false,
                engaged ? ShieldImpactPresentation.audioVolume(ShieldImpactSeverity.OVERLOAD, config)
                        : 0.0,
                ShieldImpactPresentation.statusKey(ShieldImpactSeverity.OVERLOAD),
                ShieldImpactPalette.rgb(ShieldImpactSeverity.OVERLOAD, config)));
    }

    /**
     * Records a committed recovery on a ship in the default colour; see
     * {@link #acceptRecovery(long, ShieldSurfaceAnchor, ShieldColour, long, AccessibilityConfig)}.
     *
     * @param shipId the renderer's identity for the affected ship
     * @param anchor the server-computed face-centre anchor for the affected region
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     * @return the audio/text cue for this recovery
     */
    public Optional<ImpactCue> acceptRecovery(
            long shipId, ShieldSurfaceAnchor anchor, long nowTick, AccessibilityConfig config) {
        return acceptRecovery(shipId, anchor, ShieldColour.DEFAULT, nowTick, config);
    }

    /**
     * Records a committed recovery: a previously collapsed region has come back up. Returns the
     * one-shot cue the audio pass binds its distinct recovery sample to.
     *
     * <p>Always replaces whatever the region's slot held — collapse's held-dark patch most often,
     * but any other kind too — because recovery is an unambiguous, authoritative "this region is
     * fine now" the server would not send while still collapsed.
     *
     * @param shipId the renderer's identity for the affected ship
     * @param anchor the server-computed face-centre anchor for the affected region
     * @param colour the ship's bubble colour, as the recovery carried it
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     * @return the audio/text cue for this recovery
     */
    public Optional<ImpactCue> acceptRecovery(
            long shipId, ShieldSurfaceAnchor anchor, ShieldColour colour, long nowTick,
            AccessibilityConfig config) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(colour, "colour");
        Objects.requireNonNull(config, "config");
        prune(nowTick);
        Map<ShieldRegion, Effect> ship =
                byShip.computeIfAbsent(shipId, key -> new EnumMap<>(ShieldRegion.class));
        ship.put(anchor.region(), Effect.recovery(anchor, nowTick, config));
        colours.put(shipId, colour);
        enforceCaps(shipId);
        return Optional.of(new ImpactCue(
                anchor.region(),
                ShieldPresentationKind.RECOVERY,
                ShieldImpactSeverity.NONE,
                false,
                ShieldImpactPresentation.recoveryAudioVolume(config),
                ShieldImpactPresentation.recoveryStatusKey(),
                ShieldImpactPalette.recoveryRgb(config)));
    }

    /**
     * Records one committed flak hit's pepper (Issue #716, Stage 6): several small flashes over the struck face,
     * each lighting its own patch of the lattice with the same bubble and ripple geometry an impact uses, a few
     * ticks apart. It sits beside the face's own impact effect, which the same hit's shield packet drives, and is
     * bounded by {@link #MAX_PEPPERS} rather than the per-region slot, so a burst's peppers never evict the face's
     * own ripple. Accessibility damping is the impact's own: a reduced-flash viewer gets dimmer flashes.
     *
     * @param shipId the renderer's identity for the struck ship
     * @param anchor the server-committed anchor the pepper scatters around
     * @param flashes the flashes, from the hit's plan
     * @param strength the hit's share of a full shell, 0 to 1
     * @param colour the struck ship's bubble colour, as the hit carried it
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     */
    public void acceptPepper(long shipId, ShieldSurfaceAnchor anchor, List<PepperFlash> flashes, double strength,
            ShieldColour colour, long nowTick, AccessibilityConfig config) {
        acceptPepper(shipId, anchor, flashes, strength, Double.NaN, colour, nowTick, config);
    }

    /**
     * Records one committed flak hit's pepper, naming how much its face absorbed (ADR-0063's 2026-12-28
     * amendment): every flash's bubble is {@link ShieldHitSource#FLAK} at that energy on
     * {@link ShieldHitEnergyScale}. See {@link #acceptPepper(long, ShieldSurfaceAnchor, List, double,
     * ShieldColour, long, AccessibilityConfig)}.
     *
     * @param shipId the renderer's identity for the struck ship
     * @param anchor the server-committed anchor the pepper scatters around
     * @param flashes the flashes, from the hit's plan
     * @param strength the hit's share of a full shell, 0 to 1
     * @param absorbedEnergy the energy the hit's face absorbed, EU; not a number when unknown, and the flashes
     *     then read at their own intensity
     * @param colour the struck ship's bubble colour, as the hit carried it
     * @param nowTick the current client tick
     * @param config the viewer's accessibility settings
     */
    public void acceptPepper(long shipId, ShieldSurfaceAnchor anchor, List<PepperFlash> flashes, double strength,
            double absorbedEnergy, ShieldColour colour, long nowTick, AccessibilityConfig config) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(flashes, "flashes");
        Objects.requireNonNull(colour, "colour");
        Objects.requireNonNull(config, "config");
        if (flashes.isEmpty()) {
            return;
        }
        double unit = Double.isFinite(strength) ? Math.max(0.0, Math.min(1.0, strength)) : 0.0;
        peppers.addLast(new Pepper(shipId, anchor, List.copyOf(flashes), unit, absorbedEnergy, colour, config,
                nowTick));
        while (peppers.size() > MAX_PEPPERS) {
            peppers.removeFirst();
        }
    }

    /**
     * @param nowTick the current client tick
     * @return how many flak peppers are still showing
     */
    public int activePeppers(long nowTick) {
        peppers.removeIf(pepper -> pepper.expired(nowTick));
        return peppers.size();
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
            List<ShieldBubbleSpec> bubbles = new ArrayList<>(entry.getValue().size());
            ShieldColour colour = colourOf(entry.getKey());
            for (Effect effect : entry.getValue().values()) {
                Optional<ShieldRippleSpec> spec = effect.spec(nowTick, partialTick, tuning);
                spec.ifPresent(specs::add);
                effect.bubble(nowTick, partialTick, spec, colour).ifPresent(bubbles::add);
            }
            if (!specs.isEmpty() || !bubbles.isEmpty()) {
                out.add(new ShipRipples(entry.getKey(), List.copyOf(specs), List.copyOf(bubbles)));
            }
        }
        peppers.removeIf(pepper -> pepper.expired(nowTick));
        if (peppers.isEmpty()) {
            return List.copyOf(out);
        }
        Map<Long, List<ShieldRippleSpec>> pepperSpecs = new LinkedHashMap<>();
        Map<Long, List<ShieldBubbleSpec>> pepperBubbles = new LinkedHashMap<>();
        for (Pepper pepper : peppers) {
            for (PepperFlash flash : pepper.flashes()) {
                double age = (nowTick - pepper.tick() - flash.delay()) + partialTick;
                if (age < 0.0 || age >= PEPPER_FLASH_TICKS) {
                    continue;
                }
                pepperSpec(pepper, flash, age).ifPresent(spec ->
                        pepperSpecs.computeIfAbsent(pepper.shipId(), id -> new ArrayList<>()).add(spec));
                pepperBubbles.computeIfAbsent(pepper.shipId(), id -> new ArrayList<>())
                        .add(pepperBubble(pepper, flash, age));
            }
        }
        List<ShipRipples> merged = new ArrayList<>(out.size() + pepperSpecs.size());
        for (ShipRipples ship : out) {
            List<ShieldRippleSpec> specs = new ArrayList<>(ship.ripples());
            List<ShieldBubbleSpec> bubbles = new ArrayList<>(ship.bubbles());
            specs.addAll(pepperSpecs.getOrDefault(ship.shipId(), List.of()));
            bubbles.addAll(pepperBubbles.getOrDefault(ship.shipId(), List.of()));
            pepperSpecs.remove(ship.shipId());
            pepperBubbles.remove(ship.shipId());
            merged.add(new ShipRipples(ship.shipId(), List.copyOf(specs), List.copyOf(bubbles)));
        }
        java.util.Set<Long> remaining = new java.util.LinkedHashSet<>(pepperBubbles.keySet());
        remaining.addAll(pepperSpecs.keySet());
        for (Long shipId : remaining) {
            merged.add(new ShipRipples(shipId, List.copyOf(pepperSpecs.getOrDefault(shipId, List.of())),
                    List.copyOf(pepperBubbles.getOrDefault(shipId, List.of()))));
        }
        return List.copyOf(merged);
    }

    private static double clampUnit(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }

    /** A pepper flash's fade: a one-tick strike, then an ease out over its life. */
    static double pepperFade(double age) {
        if (age < 0.0 || age >= PEPPER_FLASH_TICKS) {
            return 0.0;
        }
        return age < 1.0 ? 0.6 + 0.4 * age : Math.pow(1.0 - (age - 1.0) / (PEPPER_FLASH_TICKS - 1.0), 1.5);
    }

    private static double pepperCap(Pepper pepper, PepperFlash flash) {
        ShieldSurfaceAnchor anchor = pepper.anchor();
        return Math.max(0.05, Math.min(flash.sizeMetres() * 1.8, anchor.rippleRadiusCapMetres()));
    }

    private static ShieldBubbleSpec pepperBubble(Pepper pepper, PepperFlash flash, double age) {
        double fade = pepperFade(age);
        AccessibilityConfig config = pepper.config();
        double damp = config.flashReduced() ? 0.55 : 1.0;
        double reach = Math.min(0.12, 0.035 + 0.03 * flash.sizeMetres());
        double spread = Math.min(1.0, 0.35 + age / 3.0);
        ShieldImpactSeverity severity = pepper.strength() >= 0.5 ? ShieldImpactSeverity.HEAVY
                : ShieldImpactSeverity.WEAK;
        double intensity = clampUnit((0.55 + 0.45 * pepper.strength()) * fade * damp);
        return new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, pepper.anchor().region(), flash.point(),
                reach * spread, reach, intensity,
                clampUnit(fade * damp), clampUnit(fade * damp),
                ShieldImpactPalette.coreArgb(severity, config, 1.0),
                ShieldImpactPalette.bubbleArgb(config, pepper.colour()),
                ShieldHitSource.FLAK, Hit.energyOf(pepper.absorbedEnergy(), intensity));
    }

    private static Optional<ShieldRippleSpec> pepperSpec(Pepper pepper, PepperFlash flash, double age) {
        ShieldSurfaceAnchor face = pepper.anchor();
        double cap = Math.min(pepperCap(pepper, flash), face.rippleRadiusCapMetres());
        if (!(cap > 0.0)) {
            return Optional.empty();
        }
        ShieldSurfaceAnchor at = new ShieldSurfaceAnchor(face.region(), flash.point(), face.outward(),
                face.tangentU(), face.tangentV(), face.halfExtentU(), face.halfExtentV(),
                Math.min(cap, face.rippleRadiusCapMetres()));
        AccessibilityConfig config = pepper.config();
        double fade = pepperFade(age);
        double damp = config.flashReduced() ? 0.55 : 1.0;
        double progress = age / PEPPER_FLASH_TICKS;
        double radius = Math.max(0.02, at.rippleRadiusCapMetres() * Math.min(1.0, 0.3 + 0.9 * progress));
        double band = clampUnit(0.8 * fade * damp);
        double core = clampUnit(fade * fade * damp);
        double glow = clampUnit(0.45 * fade * damp);
        if (band <= 0.0 && core <= 0.0 && glow <= 0.0) {
            return Optional.empty();
        }
        ShieldImpactSeverity severity = pepper.strength() >= 0.5 ? ShieldImpactSeverity.HEAVY
                : ShieldImpactSeverity.WEAK;
        ShieldRippleLayers layers = new ShieldRippleLayers(at.rippleRadiusCapMetres() * 0.45, core,
                ShieldImpactPalette.coreArgb(severity, config, core), at.rippleRadiusCapMetres(), glow,
                ShieldImpactPalette.fieldArgb(severity, config, glow));
        return Optional.of(new ShieldRippleSpec(at.region(), at, Math.min(radius, at.rippleRadiusCapMetres()), band,
                false, ShieldImpactPalette.argb(severity, config, band), (int) Math.round(progress * 1000.0),
                layers));
    }

    /**
     * The colour a ship's bubble is drawn in: the one its newest event carried.
     *
     * @param shipId the ship
     * @return that colour, or {@link ShieldColour#DEFAULT} when the ship has no effect
     */
    public ShieldColour colourOf(long shipId) {
        return colours.getOrDefault(shipId, ShieldColour.DEFAULT);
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
            // Issue #151's standalone overload and recovery effects carry no per-hit severity and
            // are not "a hit still landing" in the sense this single-line interior status reports;
            // they stay exterior-only, exactly like an ordinary effect's glow tail already does.
            if (!candidate.isImpactPath() || !candidate.bandLive(nowTick, tuning)) {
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
        peppers.clear();
        byShip.clear();
        absentSince.clear();
        colours.clear();
    }

    /**
     * Drops every effect belonging to one ship, for an unload.
     *
     * @param shipId the ship that went away
     */
    public void forget(long shipId) {
        peppers.removeIf(pepper -> pepper.shipId() == shipId);
        byShip.remove(shipId);
        absentSince.remove(shipId);
        colours.remove(shipId);
    }

    /**
     * Forgets the effects of every ship the client has not been able to place for
     * {@code graceTicks} in a row.
     *
     * <p>A ship can be missing from the client for a frame or two — mid load, or an impact packet
     * that beat the ship's own — and dropping its effects at once would lose a real ripple. A ship
     * that stays missing was deleted, unloaded, or left behind in another dimension, and its held
     * looks would otherwise sit in the store, invisible but counted, until they timed out. Cost is
     * one presence test per ship that has an effect, so it is bounded by the store's own caps.
     *
     * @param present whether the client can currently place a ship, by id
     * @param nowTick the current client tick
     * @param graceTicks how long a ship may be missing before its effects are dropped, non-negative
     * @return how many ships' effects were dropped
     */
    public int pruneAbsentShips(java.util.function.LongPredicate present, long nowTick, int graceTicks) {
        Objects.requireNonNull(present, "present");
        if (graceTicks < 0) {
            throw new IllegalArgumentException("grace must not be negative, got " + graceTicks);
        }
        absentSince.keySet().retainAll(byShip.keySet());
        List<Long> gone = new ArrayList<>();
        for (Long shipId : byShip.keySet()) {
            if (present.test(shipId)) {
                absentSince.remove(shipId);
                continue;
            }
            long since = absentSince.computeIfAbsent(shipId, id -> nowTick);
            if (nowTick - since >= graceTicks) {
                gone.add(shipId);
            }
        }
        gone.forEach(this::forget);
        return gone.size();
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
            ship.replaceAll((region, effect) -> effect.next(nowTick, tuning));
            ship.values().removeIf(java.util.Objects::isNull);
            return ship.isEmpty();
        });
        forgetColoursOfShipsWithoutEffects();
    }

    /** A ship's colour is kept only while it has an effect, so the map is bounded by the caps. */
    private void forgetColoursOfShipsWithoutEffects() {
        if (colours.size() > byShip.size() || !byShip.keySet().containsAll(colours.keySet())) {
            colours.keySet().retainAll(byShip.keySet());
        }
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
        forgetColoursOfShipsWithoutEffects();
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

    /**
     * One ship's visible ripples this frame, and what its shield bubble shows.
     *
     * @param shipId the ship
     * @param ripples the local patches, one per region with a live effect
     * @param bubbles each live event's share of the whole-field bubble (ADR-0063 D10)
     */
    public record ShipRipples(long shipId, List<ShieldRippleSpec> ripples, List<ShieldBubbleSpec> bubbles) {

        public ShipRipples {
            Objects.requireNonNull(ripples, "ripples");
            Objects.requireNonNull(bubbles, "bubbles");
            ripples = List.copyOf(ripples);
            bubbles = List.copyOf(bubbles);
        }

        /**
         * Local ripples with no bubble.
         *
         * @param shipId the ship
         * @param ripples the local patches
         */
        public ShipRipples(long shipId, List<ShieldRippleSpec> ripples) {
            this(shipId, ripples, List.of());
        }
    }

    /**
     * The one-shot cue for a newly arrived impact or transition: what to play, what to say, and in
     * what colour.
     *
     * @param region the affected face
     * @param kind which of the four Issue #151 presentations this cue is for, so the audio pass has
     *     a distinct hook per outcome rather than the {@code collapse} flag alone
     * @param severity the committed severity; meaningful for {@link ShieldPresentationKind#ABSORPTION}
     *     and {@link ShieldPresentationKind#COLLAPSE}, a fixed placeholder otherwise since neither
     *     sustained overload nor a recovery is graded by hit energy
     * @param collapse whether the region collapsed
     * @param audioVolume the volume a cue sample should play at, already scaled by the viewer's
     *     volume setting
     * @param statusKey the namespaced text status, always present so colour is never the only
     *     channel
     * @param colorRgb the packed opaque colour this outcome reads as for this viewer
     */
    public record ImpactCue(
            ShieldRegion region,
            ShieldPresentationKind kind,
            ShieldImpactSeverity severity,
            boolean collapse,
            double audioVolume,
            String statusKey,
            int colorRgb) {

        public ImpactCue {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(kind, "kind");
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

    /**
     * One hit as presentation reads it (ADR-0063's 2026-12-28 amendment): what struck, the energy its face
     * absorbed, and when it landed.
     *
     * @param source what struck
     * @param absorbedEnergy the energy the face absorbed, EU; not a number when the caller named none
     * @param tick the client tick it arrived on
     */
    private record Hit(ShieldHitSource source, double absorbedEnergy, long tick) {

        /** What a standing look, a recovery or a strain glow, shows: no hit at all. */
        static Hit none(long tick) {
            return new Hit(ShieldHitSource.OTHER, 0.0, tick);
        }

        /** Whether this hit was at least as hard as {@code other}; a hit of unknown energy is the weakest. */
        boolean atLeastAsHardAs(Hit other) {
            return strength() >= other.strength();
        }

        private double strength() {
            return Double.isNaN(absorbedEnergy) ? Double.NEGATIVE_INFINITY : absorbedEnergy;
        }

        /**
         * The hit's lead over a run: the newcomer when it is at least as hard as the run's strongest, or the
         * strongest is older than the coalesce window; otherwise the strongest stays.
         */
        Hit leadAfter(Hit newcomer, ShieldFeedbackTuning tuning) {
            boolean stale = newcomer.tick() - tick > tuning.coalesceWindowTicks();
            return stale || newcomer.atLeastAsHardAs(this) ? newcomer : this;
        }

        /** The spec's energy: the absorbed energy on the scale, or the given intensity when none was named. */
        double energy(double intensity) {
            return energyOf(absorbedEnergy, intensity);
        }

        static double energyOf(double absorbedEnergy, double intensity) {
            return Double.isNaN(absorbedEnergy)
                    ? Math.max(0.0, Math.min(1.0, intensity))
                    : ShieldHitEnergyScale.of(absorbedEnergy);
        }
    }

    private static final class Effect {

        /** Core radius as a fraction of the held-collapse/overload/recovery patch's own radius. */
        private static final double HELD_CORE_RADIUS_FRACTION = 0.5;

        private final ShieldPresentationKind kind;
        private final ShieldSurfaceAnchor anchor;
        private final ShieldImpactSeverity severity;
        private final boolean collapsed;
        private final long startTick;
        private final long lastHitTick;
        private final AccessibilityConfig config;
        /** Whether this absorption ripple hands its slot back to the strained look when it ends. */
        private final boolean resumeOverload;
        /**
         * When the bubble event this effect shows began: the collapse itself for a collapse, which a
         * later hit through the downed face must not restart; the start for everything else.
         */
        private final long bubbleTick;
        /** The run's strongest hit inside the coalesce window: what the bubble names and how hard. */
        private final Hit hit;

        private Effect(
                ShieldPresentationKind kind,
                ShieldSurfaceAnchor anchor,
                ShieldImpactSeverity severity,
                boolean collapsed,
                long startTick,
                long lastHitTick,
                AccessibilityConfig config,
                Hit hit) {
            this(kind, anchor, severity, collapsed, startTick, lastHitTick, config, false, startTick, hit);
        }

        private Effect(
                ShieldPresentationKind kind,
                ShieldSurfaceAnchor anchor,
                ShieldImpactSeverity severity,
                boolean collapsed,
                long startTick,
                long lastHitTick,
                AccessibilityConfig config,
                boolean resumeOverload,
                long bubbleTick,
                Hit hit) {
            this.hit = hit;
            this.bubbleTick = bubbleTick;
            this.kind = kind;
            this.anchor = anchor;
            this.severity = severity;
            this.collapsed = collapsed;
            this.startTick = startTick;
            this.lastHitTick = lastHitTick;
            this.config = config;
            this.resumeOverload = resumeOverload;
        }

        /** This effect, handing its slot back to the strained look when it ends. */
        private Effect resumingOverload() {
            return new Effect(kind, anchor, severity, collapsed, startTick, lastHitTick, config, true, bubbleTick,
                    hit);
        }

        /** This effect, no longer handing its slot back to the strained look. */
        private Effect withoutOverloadResume() {
            return new Effect(kind, anchor, severity, collapsed, startTick, lastHitTick, config, false,
                    bubbleTick, hit);
        }

        /**
         * This held look moved to where a later hit landed, with its hold refreshed and its
         * animation clock kept, so it neither restarts its flash nor strobes.
         */
        private Effect followedBy(ShieldSurfaceAnchor newAnchor, long hitTick, AccessibilityConfig newConfig) {
            // The look stays the hit that brought the face down: what lands through a downed face meets no field.
            return new Effect(kind, newAnchor, severity, collapsed, startTick, hitTick, newConfig,
                    resumeOverload, bubbleTick, hit);
        }

        /**
         * What this slot holds on {@code nowTick}: this effect while it lives, the strained look it
         * hands back to when it was an absorption ripple on a strained face, or nothing.
         */
        private Effect next(long nowTick, ShieldFeedbackTuning tuning) {
            if (!expired(nowTick, tuning)) {
                return this;
            }
            if (resumeOverload && kind == ShieldPresentationKind.ABSORPTION) {
                return overload(anchor, nowTick, config);
            }
            return null;
        }

        /** A fresh ordinary or collapsing impact: {@link ShieldPresentationKind#ABSORPTION} or
         *  {@link ShieldPresentationKind#COLLAPSE}, decided by {@code collapsed}. */
        private static Effect impact(
                ShieldSurfaceAnchor anchor,
                ShieldImpactSeverity severity,
                boolean collapsed,
                long startTick,
                AccessibilityConfig config,
                Hit hit) {
            ShieldPresentationKind kind = collapsed
                    ? ShieldPresentationKind.COLLAPSE
                    : ShieldPresentationKind.ABSORPTION;
            return new Effect(kind, anchor, severity, collapsed, startTick, startTick, config, hit);
        }

        /** A committed Issue #151 sustained-overload engagement. */
        private static Effect overload(
                ShieldSurfaceAnchor anchor, long startTick, AccessibilityConfig config) {
            return new Effect(ShieldPresentationKind.OVERLOAD, anchor,
                    ShieldImpactSeverity.OVERLOAD, false, startTick, startTick, config, Hit.none(startTick));
        }

        /** A committed Issue #151 recovery fade-in. */
        private static Effect recovery(
                ShieldSurfaceAnchor anchor, long startTick, AccessibilityConfig config) {
            return new Effect(ShieldPresentationKind.RECOVERY, anchor,
                    ShieldImpactSeverity.NONE, false, startTick, startTick, config, Hit.none(startTick));
        }

        /** Whether this effect came from the severity-carrying impact path: absorption or collapse. */
        private boolean isImpactPath() {
            return kind == ShieldPresentationKind.ABSORPTION || kind == ShieldPresentationKind.COLLAPSE;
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
         *
         * <p>What struck and how hard is the strongest hit inside the coalesce window ({@link Hit#leadAfter}):
         * a harder newcomer takes it at once, and a lighter one only once the strongest is older than the
         * window. The anchor is not chosen that way; it is the newest hit's, as before.
         */
        private Effect absorbing(
                ShieldSurfaceAnchor newAnchor,
                ShieldImpactSeverity newSeverity,
                boolean newCollapsed,
                long hitTick,
                AccessibilityConfig newConfig,
                Hit newHit,
                ShieldFeedbackTuning tuning) {
            ShieldImpactSeverity worst =
                    newSeverity.ordinal() > severity.ordinal() ? newSeverity : severity;
            boolean stillCollapsed = collapsed || newCollapsed;
            ShieldPresentationKind newKind = stillCollapsed
                    ? ShieldPresentationKind.COLLAPSE
                    : ShieldPresentationKind.ABSORPTION;
            // The bubble flickers from the moment the face fell, not from the first hit of the run.
            long newBubbleTick = stillCollapsed && !collapsed ? hitTick : bubbleTick;
            return new Effect(newKind, newAnchor, worst, stillCollapsed, startTick, hitTick, newConfig,
                    resumeOverload && !stillCollapsed, newBubbleTick, hit.leadAfter(newHit, tuning));
        }

        private int glowTicks(ShieldFeedbackTuning tuning) {
            return ShieldImpactPresentation.residualGlowTicks(severity, tuning.lifetimeTicks());
        }

        /** Ticks from {@code startTick} to the end of the initial band and its glow tail. */
        private long flashWindowTicks(ShieldFeedbackTuning tuning) {
            return tuning.lifetimeTicks() + glowTicks(tuning);
        }

        /**
         * Whether this effect should be dropped from the store.
         *
         * <p>{@link ShieldPresentationKind#COLLAPSE} and {@link ShieldPresentationKind#OVERLOAD}
         * hold until the simulation reports otherwise (Issue #151) — a fresh hit, a recovery, or an
         * overload-cleared event replaces them — but only for {@link #HELD_MAX_TICKS} without such
         * an event. That event is a one-off packet with no resend, so a hold with no bound was a
         * patch stuck on the hull for good whenever it was missed.
         */
        private boolean expired(long nowTick, ShieldFeedbackTuning tuning) {
            return switch (kind) {
                case COLLAPSE -> nowTick - Math.max(startTick + flashWindowTicks(tuning), lastHitTick)
                        >= HELD_MAX_TICKS;
                case OVERLOAD -> nowTick - lastHitTick >= HELD_MAX_TICKS;
                case ABSORPTION -> nowTick - startTick >= flashWindowTicks(tuning);
                case RECOVERY -> nowTick - startTick >= tuning.lifetimeTicks();
            };
        }

        private boolean bandLive(long nowTick, ShieldFeedbackTuning tuning) {
            return nowTick - startTick < tuning.lifetimeTicks();
        }

        /**
         * Whether this effect is currently drawing its persistent hold rather than a still-live
         * band or glow tail. An overload patch is held from its very first tick — it has no flash
         * phase — while a collapse only starts holding once its own flash and glow tail finish.
         */
        private boolean isHeld(long nowTick, ShieldFeedbackTuning tuning) {
            return switch (kind) {
                case OVERLOAD -> true;
                case COLLAPSE -> nowTick - startTick >= flashWindowTicks(tuning);
                case ABSORPTION, RECOVERY -> false;
            };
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

        /**
         * This event's share of the whole-field bubble this frame (ADR-0063 D10): an absorbed hit's
         * glow spreading part of the way round from the newest hit, with a flash where it landed; a
         * collapse flickering the whole bubble from the moment the face fell; a recovery re-forming
         * it from the face that came back; a strained face breathing a dim glow over itself. Nothing
         * is drawn once the event's own window has passed.
         *
         * @param ripple this effect's local spec this frame, whose core is the flash of the hit
         * @param colour the ship's bubble colour, the newest event's
         */
        private Optional<ShieldBubbleSpec> bubble(
                long nowTick, double partialTick, Optional<ShieldRippleSpec> ripple, ShieldColour colour) {
            int fieldArgb = ShieldImpactPalette.bubbleArgb(config, colour);
            double flash = ripple.map(each -> clampUnit(each.layers().coreIntensity())).orElse(0.0);
            return switch (kind) {
                case ABSORPTION -> {
                    double ticks = (nowTick - lastHitTick) + partialTick;
                    if (ticks >= ShieldImpactPresentation.BUBBLE_IMPACT_TICKS) {
                        yield Optional.empty();
                    }
                    double reach = ShieldImpactPresentation.bubbleReach(severity);
                    double fade = ShieldImpactPresentation.bubbleImpactFade(ticks);
                    double intensity = clampUnit(ShieldImpactPresentation.bubblePeak(severity, config) * fade);
                    double hotSpot = clampUnit(ShieldImpactPresentation.bubbleHotSpot(severity, config) * fade);
                    yield Optional.of(new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, anchor.region(),
                            anchor.point(), reach * ShieldImpactPresentation.bubbleSpread(ticks), reach, intensity,
                            flash, hotSpot, ShieldImpactPalette.coreArgb(severity, config, 1.0), fieldArgb,
                            hit.source(), hit.energy(intensity)));
                }
                case COLLAPSE -> {
                    double ticks = (nowTick - bubbleTick) + partialTick;
                    double intensity = ShieldImpactPresentation.collapseFlicker(ticks, config);
                    if (intensity <= 0.0) {
                        yield Optional.empty();
                    }
                    double reach = ShieldImpactPresentation.bubbleReach(ShieldImpactSeverity.COLLAPSE);
                    yield Optional.of(new ShieldBubbleSpec(ShieldBubbleSpec.Kind.COLLAPSE, anchor.region(),
                            anchor.point(), reach * ShieldImpactPresentation.bubbleSpread(ticks), 1.0,
                            clampUnit(intensity), ticks < ShieldImpactPresentation.BUBBLE_SPREAD_TICKS ? flash : 0.0,
                            0.0, ShieldImpactPalette.argb(ShieldImpactSeverity.COLLAPSE, config, 1.0), fieldArgb,
                            hit.source(), hit.energy(clampUnit(intensity))));
                }
                case RECOVERY -> {
                    double ticks = (nowTick - startTick) + partialTick;
                    double intensity = ShieldImpactPresentation.recoveryBubbleFade(ticks, config);
                    if (intensity <= 0.0) {
                        yield Optional.empty();
                    }
                    yield Optional.of(new ShieldBubbleSpec(ShieldBubbleSpec.Kind.RECOVERY, anchor.region(),
                            anchor.point(), ShieldImpactPresentation.recoverySpread(ticks), 1.0,
                            clampUnit(intensity), 0.0, 0.0, ShieldImpactPalette.recoveryArgb(config, 1.0), fieldArgb,
                            ShieldHitSource.OTHER, 0.0));
                }
                case OVERLOAD -> {
                    double strain = ripple.map(each -> clampUnit(ShieldImpactPresentation.STRAIN_BUBBLE_SHARE
                            * each.intensity())).orElse(0.0);
                    if (strain <= 0.0) {
                        yield Optional.empty();
                    }
                    double reach = ShieldImpactPresentation.bubbleReach(ShieldImpactSeverity.OVERLOAD);
                    yield Optional.of(new ShieldBubbleSpec(ShieldBubbleSpec.Kind.STRAIN, anchor.region(),
                            anchor.point(), reach, reach, strain, 0.0, 0.0,
                            ShieldImpactPalette.argb(ShieldImpactSeverity.OVERLOAD, config, 1.0), fieldArgb,
                            ShieldHitSource.OTHER, 0.0));
                }
            };
        }

        private Optional<ShieldRippleSpec> spec(
                long nowTick, double partialTick, ShieldFeedbackTuning tuning) {
            return switch (kind) {
                case ABSORPTION -> impactSpec(nowTick, partialTick, tuning);
                case COLLAPSE -> collapseSpec(nowTick, partialTick, tuning);
                case OVERLOAD -> overloadSpec(nowTick);
                case RECOVERY -> recoverySpec(nowTick, partialTick, tuning);
            };
        }

        /** The absorption band, its core, and its residual glow — unchanged since Issue #150. */
        private Optional<ShieldRippleSpec> impactSpec(
                long nowTick, double partialTick, ShieldFeedbackTuning tuning) {
            double strength = ShieldImpactPresentation.rippleRadius(severity);
            double opacityCeiling = ShieldImpactPresentation.flashIntensity(severity, config);
            if (strength <= 0.0 || opacityCeiling <= 0.0) {
                return Optional.empty();
            }
            double age = age(nowTick, partialTick, tuning);
            double growth = ShieldImpactPresentation.rippleGrowth(age, config);
            double cap = anchor.rippleRadiusCapMetres();
            double finalRadius = Math.min(cap * ShieldImpactPresentation.bandReach(severity), cap);
            double shellRadius = Math.min(cap * ShieldImpactPresentation.shellReach(severity), cap);
            double radius = finalRadius * growth;
            double opacity = clampUnit(opacityCeiling * (1.0 - age));
            // The core is the flash of the hit itself, so it decays fastest: quadratic in age
            // where the band is linear, which is what makes the centre read as a flash that the
            // band spreads out from rather than as a second, smaller band.
            double coreOpacity = clampUnit(
                    ShieldImpactPresentation.coreIntensity(severity, config)
                            * (1.0 - age) * (1.0 - age));
            // The glow is the struck section of field lighting up: brightest at the hit, easing
            // while the band is live, and settling away only once the band has gone, so the struck
            // region stays energised after the wavefront has passed over it.
            double glowOpacity = clampUnit(
                    ShieldImpactPresentation.residualGlowIntensity(severity, config)
                            * (1.0 - ShieldImpactPresentation.SHELL_EASE * age)
                            * (1.0 - glowAge(nowTick, partialTick, tuning)));
            if (radius <= 0.0 || (opacity <= 0.0 && coreOpacity <= 0.0 && glowOpacity <= 0.0)) {
                return Optional.empty();
            }
            ShieldRippleLayers layers = new ShieldRippleLayers(
                    cap * ShieldImpactPresentation.coreRadius(severity),
                    coreOpacity,
                    ShieldImpactPalette.coreArgb(severity, config, coreOpacity),
                    shellRadius,
                    glowOpacity,
                    ShieldImpactPalette.fieldArgb(severity, config, glowOpacity));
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

        /**
         * A collapsed region's presentation: the same hard flash and glow tail {@link #impactSpec}
         * already draws while the initial window is live, then — instead of vanishing — a small,
         * slowly breathing dark-red patch for as long as the region stays collapsed.
         */
        private Optional<ShieldRippleSpec> collapseSpec(
                long nowTick, double partialTick, ShieldFeedbackTuning tuning) {
            long window = flashWindowTicks(tuning);
            if ((nowTick - startTick) + partialTick < window) {
                return impactSpec(nowTick, partialTick, tuning);
            }
            long ticksSinceHeld = Math.max(0L, nowTick - startTick - window);
            double intensity = ShieldImpactPresentation.collapseHoldIntensity(ticksSinceHeld, config);
            double radius = anchor.rippleRadiusCapMetres()
                    * ShieldImpactPresentation.collapseHoldRadius();
            int coreArgb = ShieldImpactPalette.coreArgb(ShieldImpactSeverity.COLLAPSE, config, intensity);
            int glowArgb = ShieldImpactPalette.argb(ShieldImpactSeverity.COLLAPSE, config, intensity);
            ShieldRippleLayers layers = new ShieldRippleLayers(
                    radius * HELD_CORE_RADIUS_FRACTION, intensity, coreArgb,
                    radius, intensity, glowArgb);
            return Optional.of(new ShieldRippleSpec(
                    anchor.region(), anchor, radius, intensity, true, glowArgb, 1000, layers));
        }

        /**
         * A region under sustained load: a static patch, held at a fixed radius, whose opacity
         * flickers and whose colour desaturates toward grey — both driven only by elapsed ticks
         * since the server's committed engagement, never by how many hits have landed.
         */
        private Optional<ShieldRippleSpec> overloadSpec(long nowTick) {
            long ticksSinceEngaged = Math.max(0L, nowTick - startTick);
            double intensity =
                    ShieldImpactPresentation.overloadFlickerIntensity(ticksSinceEngaged, config);
            double desaturation =
                    ShieldImpactPresentation.overloadDesaturation(ticksSinceEngaged, config);
            double radius = anchor.rippleRadiusCapMetres() * ShieldImpactPresentation.overloadRadius();
            int bandArgb = ShieldImpactPalette.desaturatedArgb(
                    ShieldImpactSeverity.OVERLOAD, config, intensity, desaturation);
            int coreArgb = ShieldImpactPalette.coreArgb(ShieldImpactSeverity.OVERLOAD, config, intensity);
            int glowArgb = ShieldImpactPalette.argb(ShieldImpactSeverity.OVERLOAD, config, intensity);
            ShieldRippleLayers layers = new ShieldRippleLayers(
                    radius * HELD_CORE_RADIUS_FRACTION, intensity, coreArgb,
                    radius, intensity, glowArgb);
            return Optional.of(new ShieldRippleSpec(
                    anchor.region(), anchor, radius, intensity, false, bandArgb, 1000, layers));
        }

        /** A recovering region: the field fading back in, holding at a fixed radius as it brightens. */
        private Optional<ShieldRippleSpec> recoverySpec(
                long nowTick, double partialTick, ShieldFeedbackTuning tuning) {
            double age = clampUnit(((nowTick - startTick) + partialTick) / tuning.lifetimeTicks());
            double intensity = ShieldImpactPresentation.recoveryFadeIntensity(age, config);
            double radius = anchor.rippleRadiusCapMetres() * ShieldImpactPresentation.recoveryRadius();
            int bandArgb = ShieldImpactPalette.recoveryArgb(config, intensity);
            int coreArgb = ShieldImpactPalette.recoveryCoreArgb(config, intensity);
            ShieldRippleLayers layers = new ShieldRippleLayers(
                    radius * HELD_CORE_RADIUS_FRACTION, intensity, coreArgb,
                    radius, intensity, bandArgb);
            return Optional.of(new ShieldRippleSpec(
                    anchor.region(), anchor, radius, intensity, false, bandArgb,
                    (int) Math.round(age * 1000.0), layers));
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
