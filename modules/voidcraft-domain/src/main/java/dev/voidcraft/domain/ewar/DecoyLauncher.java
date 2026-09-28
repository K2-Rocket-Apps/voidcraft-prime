package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMath;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns a decoy launcher that is powered, cool and off cooldown into false contacts in the belief
 * of the crews who can see the hull carrying it.
 *
 * <p>Without this nothing would ever create a {@link SpoofProjection}: the component type, the
 * store, the bounds and the counter-detection policy would all exist and no production caller would
 * reach any of them, which is exactly the placeholder the working agreement forbids.
 *
 * <h2>Where a decoy appears</h2>
 *
 * <p>A projection is offset from <em>what that observer already believes</em> about the emitting
 * hull, never from where the hull actually is. That matters twice over. It keeps this class unable
 * to read the truth it is deceiving somebody about — {@code ShipStatePort} is not a collaborator —
 * and it makes the deception consistent with the rest of the observer's picture: a decoy that
 * appeared beside the hull's true position while the observer's own track was a hundred metres
 * stale would be distinguishable by arithmetic alone.
 *
 * <p>The offset direction is derived deterministically from the launcher, the tick and the
 * observer, on the same replay-safe idiom {@code PointDefenseSystem} uses for its intercept roll:
 * a fresh seed mixed from stable identities, never a shared mutable generator and never wall-clock
 * time. Two observers get decoys in different directions; the same observer re-running the same
 * tick gets the same one.
 *
 * <h2>Who is fooled</h2>
 *
 * <p>Every seat that holds a plotted contact on the emitting hull and is not aboard it. A crew is
 * not fooled by its own countermeasures, which is the minimum rule that stops a decoy launcher
 * being a way to blind your own bridge. Allied crews <em>are</em> fooled: modelling identification
 * between friendly ships is a real feature with its own design questions and inventing half of it
 * here would be worse than leaving it, so it is stated rather than quietly assumed.
 *
 * <p>Whether a given observer actually believes it is the store's decision, not this class's. The
 * discrimination threshold, the per-emitter allowance and the per-observer cap all live there, and
 * an observer whose own suite is good enough simply never accepts one — and is never told that
 * anything was offered.
 */
@CalledOn(ThreadRole.GAME)
public final class DecoyLauncher {

    private static final long SEED_MIX = 0x9E3779B97F4A7C15L;

    private final ComponentRegistry components;
    private final EwarEmitterRuntime runtime;
    private final SpoofProjectionStore store;
    private final KnowledgeLedger ledger;
    private final EwarPowerPort power;
    private final SpoofTuning tuning;

    /**
     * @param components where launchers are found, by capability
     * @param runtime the live launch cooldowns and heat
     * @param store where projections are offered
     * @param ledger whose belief a projection is offset from, and who holds a contact at all
     * @param power the served watts a launcher is getting
     * @param tuning the bounds a projection is built under
     */
    public DecoyLauncher(
            ComponentRegistry components,
            EwarEmitterRuntime runtime,
            SpoofProjectionStore store,
            KnowledgeLedger ledger,
            EwarPowerPort power,
            SpoofTuning tuning) {
        this.components = Objects.requireNonNull(components, "components");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.store = Objects.requireNonNull(store, "store");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.power = Objects.requireNonNull(power, "power");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * Launches whatever one hull's decoy launchers are ready to launch this tick.
     *
     * @param ship the hull whose launchers are being run
     * @param now the current tick
     * @return how many projections were accepted by some observer
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public int launch(ShipKey ship, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(now, "now");
        int accepted = 0;
        for (ComponentRecord launcher : components.byCapability(ship, EwarTypes.EWAR_DECOY)) {
            accepted += launchOne(ship, launcher, now);
        }
        return accepted;
    }

    private int launchOne(ShipKey ship, ComponentRecord launcher, TickStamp now) {
        if (launcher.operatingState() == ComponentOperatingState.INOPERATIVE
                || launcher.operatingState() == ComponentOperatingState.DESTROYED) {
            return 0;
        }
        Optional<EwarEmitterTuning> emitterTuning = EwarTypes.tuningOf(launcher);
        Optional<EwarMode> commanded = launcher.extension()
                .filter(EwarExtension.class::isInstance)
                .map(EwarExtension.class::cast)
                .map(EwarExtension::mode);
        if (emitterTuning.isEmpty() || commanded.isEmpty() || !commanded.get().emitting()) {
            return 0;
        }
        EwarEmitterRuntime.EmitterState state =
                runtime.stateOf(ship, launcher.key(), commanded.get());
        if (!state.readyToLaunchAt(now, tuning.launchIntervalTicksFor(launcher.grade()))) {
            return 0;
        }
        // The same four physical reasons an emitter is silent gate a launch. Reusing the radiated
        // strength rather than re-checking power, heat and health here is what keeps a decoy
        // launcher subject to exactly the conditions a jammer is, with one implementation.
        int radiated = EwarMath.radiatedStrengthPermille(
                emitterTuning.get(),
                commanded.get(),
                healthPermille(launcher.health()),
                power.servedWatts(ship, launcher.key()),
                state.heat(),
                true);
        if (radiated == 0) {
            return 0;
        }

        int accepted = 0;
        boolean launched = false;
        for (ObserverKnowledge knowledge : ledger.all()) {
            if (knowledge.context().ship().equals(ship)) {
                // A crew is not fooled by its own countermeasures.
                continue;
            }
            Optional<ContactRecord> held = knowledge.of(ship);
            if (held.isEmpty() || !held.get().state().plotted()) {
                // An observer who cannot see the hull has nothing for a decoy to be beside, and
                // manufacturing a contact for them would be conjuring a ship out of nothing rather
                // than deceiving them about one they are already tracking.
                continue;
            }
            launched = true;
            int suiteQuality = held.get().confidence().permille();
            if (store.admissionFor(knowledge.context().id(), ship, suiteQuality)
                    != SpoofProjectionStore.Admission.ACCEPTED) {
                // Asked before anything is built. Only an accepted projection is ever merged into
                // the observer's contact stream, and merging is what mints the token that advances
                // the counter they can read off their own next contact. A decoy nobody believes
                // must cost its target nothing observable, or refusing one becomes a way of
                // counting them.
                continue;
            }
            SpoofProjection projection = SpoofProjection.launched(
                    store.mintPhantom(),
                    knowledge.context().id(),
                    ship,
                    decoyEstimate(held.get().estimate(), launcher, knowledge, now),
                    tuning,
                    now);
            if (store.accept(projection, suiteQuality)
                    == SpoofProjectionStore.Admission.ACCEPTED) {
                accepted++;
            }
        }
        if (launched) {
            // The cooldown is spent on the attempt, not on the acceptance. A launcher firing into a
            // formation whose every ship discriminates it has still fired, and letting it retry
            // every tick until somebody was fooled would make the discrimination threshold a delay
            // rather than a defence.
            runtime.put(ship, launcher.key(), state.launchedAt(now));
        }
        return accepted;
    }

    /**
     * Where the decoy appears, relative to what this observer already believes.
     *
     * <p>The sigmas and the size are the observer's own: a decoy that reported a different
     * uncertainty from the track it was launched beside would be distinguishable without ever
     * being looked at.
     *
     * @implNote Examined under Issue #174 and left alone, so the next reader need not re-derive
     *     it. This construction does not quantise: it takes a belief that has already been reduced
     *     and adds an offset of fixed magnitude in a deterministic direction, so the flooring bias
     *     that issue removed has no shape to take here. What a decoy did inherit was the bias in
     *     the belief it is offset from, and that is gone at the source. {@link #axis} draws each
     *     component from {@code [-1, +0.999999]} rather than a symmetric interval — a mean of
     *     about {@code -4.8e-7} per component, on a vector that is then normalised to a fixed
     *     length, so it tilts a direction by one part in two million rather than displacing a
     *     value onto a grid. Not the same defect, and not worth churning every decoy fixture for.
     */
    private ContactEstimate decoyEstimate(
            ContactEstimate believed,
            ComponentRecord launcher,
            ObserverKnowledge knowledge,
            TickStamp now) {
        long seed = SEED_MIX;
        seed = 31L * seed + launcher.key().value();
        seed = 31L * seed + now.tick();
        seed = 31L * seed + knowledge.context().id().value();
        // Three cheap orthogonal components from one seed. A unit direction would need a square
        // root and a rejection loop for a decision whose precision nobody can observe; what matters
        // is that it is deterministic, bounded by the tuned offset, and different per observer.
        double x = axis(seed, 0);
        double y = axis(seed, 21);
        double z = axis(seed, 42);
        double length = Math.sqrt(x * x + y * y + z * z);
        double scale = length > 0.0 ? tuning.offsetMetres() / length : 0.0;
        WorldPoint position = new WorldPoint(
                believed.position().x() + x * scale,
                believed.position().y() + y * scale,
                believed.position().z() + z * scale);
        return new ContactEstimate(
                position,
                believed.velocity(),
                believed.positionSigmaMetres(),
                believed.velocitySigmaMetresPerSecond(),
                believed.sizeMetres());
    }

    /** The same health-to-permille reduction {@code SensorSuiteIndex} applies to an array. */
    private static int healthPermille(ComponentHealth health) {
        if (health.maximum() <= 0) {
            return 0;
        }
        long permille = (long) health.current() * 1000L / health.maximum();
        return (int) Math.max(0L, Math.min(1000L, permille));
    }

    private static double axis(long seed, int shift) {
        long bits = (seed >>> shift) & 0x1FFFFFL;
        return (double) bits / (double) 0x100000L - 1.0;
    }
}
