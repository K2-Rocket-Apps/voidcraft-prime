package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.component.ComponentCommandOrigin;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SensorCandidate;
import dev.voidcraft.domain.sensor.SensorWorldView;
import dev.voidcraft.domain.sensor.SpoofEffect;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMath;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorGeometry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The authoritative electronic-warfare system: the thing that turns installed emitters into a
 * degraded picture on somebody else's console.
 *
 * <p><b>It cannot touch the ship it is interfering with, and that is structural rather than
 * checked.</b> Everything this class writes to is on the emitting hull — its own emitters' heat,
 * its own emitters' commanded mode. Everything it produces is a belief: an {@link EwarField} the
 * lock and point-defense systems read, and {@link SpoofEffect}s the sensor sweep applies to returns
 * on their way to an observer. No {@code ShipTruth}, no {@code ShipFrame} and no component record
 * belonging to anybody else is an argument to anything here, so there is nothing for a careless
 * implementation to corrupt.
 *
 * <p><b>Work is bounded twice.</b> Emitters come from
 * {@link ComponentRegistry#byCapability} — an index lookup, so the cost is proportional to
 * installed emitters rather than to hull size. The hulls an emitter is measured against come from
 * {@link SensorWorldView#candidatesNear}, bounded by the emitter's own reach and by
 * {@link #DEFAULT_AFFECTED_HULLS_PER_EMITTER}. Nothing here ever iterates the ships on the server:
 * {@link #buildField} measures exactly the hulls {@link #solve} was called for this tick, which is
 * the pipeline's own bounded ship budget rather than a second one invented here.
 *
 * <p>The tuning lookup is a constructor parameter rather than a direct call to
 * {@link EwarTypes#tuningOf}, so a test can drive hardware the shipped catalog does not contain.
 * The thermal trip below, for instance, cannot be exercised by any tuning this issue ships, because
 * every one of them is deliberately sustainable and {@code EwarTypesTest} asserts it.
 */
@CalledOn(ThreadRole.GAME)
public final class EwarSystem {

    /** How many hulls one emitting ship's field contribution is measured against per tick. */
    public static final int DEFAULT_AFFECTED_HULLS_PER_EMITTER = 16;

    private final ComponentRegistry components;
    private final ComponentCommands commands;
    private final EwarPowerPort power;
    private final SensorWorldView world;
    private final Function<ShipKey, List<ObserverId>> seatsAboard;
    private final Function<ComponentTypeId, Optional<EwarEmitterTuning>> tunings;
    private final int affectedHullsPerEmitter;
    private final EwarEmitterRuntime runtime = new EwarEmitterRuntime();
    private final Map<ShipKey, List<Radiator>> radiating = new LinkedHashMap<>();
    private final Map<SpoofEffect.Link, Integer> barrageLanded = new LinkedHashMap<>();
    private Optional<TickStamp> measuredAt = Optional.empty();
    private EwarField measuredField = EwarField.EMPTY;
    private final Map<ShipKey, Map<ComponentKey, Integer>> demand = new LinkedHashMap<>();

    private Optional<TickStamp> solvedAt = Optional.empty();

    /**
     * @param components the authoritative component registry
     * @param commands the command pipeline every committed component change goes through
     * @param power how many watts an emitter is actually being served
     * @param world where emitting hulls are and what is near them
     * @param seatsAboard which observers are seated on a hull, for keying targeted jamming
     */
    public EwarSystem(
            ComponentRegistry components,
            ComponentCommands commands,
            EwarPowerPort power,
            SensorWorldView world,
            Function<ShipKey, List<ObserverId>> seatsAboard) {
        this(components, commands, power, world, seatsAboard, EwarTypes::tuningOf,
                DEFAULT_AFFECTED_HULLS_PER_EMITTER);
    }

    /**
     * @param components the authoritative component registry
     * @param commands the command pipeline every committed component change goes through
     * @param power how many watts an emitter is actually being served
     * @param world where emitting hulls are and what is near them
     * @param seatsAboard which observers are seated on a hull, for keying targeted jamming
     * @param tunings how an emitter type's configured hardware is looked up
     * @param affectedHullsPerEmitter how many hulls one emitting ship is measured against, positive
     */
    public EwarSystem(
            ComponentRegistry components,
            ComponentCommands commands,
            EwarPowerPort power,
            SensorWorldView world,
            Function<ShipKey, List<ObserverId>> seatsAboard,
            Function<ComponentTypeId, Optional<EwarEmitterTuning>> tunings,
            int affectedHullsPerEmitter) {
        this.components = Objects.requireNonNull(components, "components");
        this.commands = Objects.requireNonNull(commands, "commands");
        this.power = Objects.requireNonNull(power, "power");
        this.world = Objects.requireNonNull(world, "world");
        this.seatsAboard = Objects.requireNonNull(seatsAboard, "seatsAboard");
        this.tunings = Objects.requireNonNull(tunings, "tunings");
        if (affectedHullsPerEmitter < 1) {
            throw new IllegalArgumentException(
                    "affectedHullsPerEmitter must be positive, got " + affectedHullsPerEmitter);
        }
        this.affectedHullsPerEmitter = affectedHullsPerEmitter;
    }

    /**
     * The production binding for {@code seatsAboard}: whoever the knowledge ledger has registered.
     *
     * <p>Resolving out of the ledger rather than out of a second table is the same argument
     * {@code ObserverDirectory.ofLedger} makes — an observer the ledger does not know about holds
     * no contacts and therefore holds no locks, so jamming one would be jamming a seat that cannot
     * be jammed.
     *
     * @param ledger the authoritative knowledge ledger
     * @return a lookup backed by it
     */
    public static Function<ShipKey, List<ObserverId>> seatsOfLedger(KnowledgeLedger ledger) {
        Objects.requireNonNull(ledger, "ledger");
        return ship -> {
            Objects.requireNonNull(ship, "ship");
            List<ObserverId> seats = new ArrayList<>();
            for (ObserverKnowledge knowledge : ledger.all()) {
                if (knowledge.context().ship().equals(ship)) {
                    seats.add(knowledge.context().id());
                }
            }
            return List.copyOf(seats);
        };
    }

    /** @return the live thermal and launch state of the emitters this system drives */
    public EwarEmitterRuntime runtime() {
        return runtime;
    }

    /**
     * Declares one hull's continuous electronic-warfare draw for this tick.
     *
     * <p>An emitter is a load only while it is actually capable of radiating: standby draws
     * nothing, so does a destroyed or disabled emitter, so does one damaged past its tuned floor,
     * and so does one that has saturated. That is what makes "we switched the jammers off to keep
     * the shields up" a decision with a visible cost rather than a described one.
     *
     * <p>The demand is recorded here and read back through {@link #demandOf}, rather than pushed
     * into the allocator, because an emitter draws <em>continuously</em> the way a sensor array
     * does rather than in the same-tick transient idiom a weapon mount uses — and Issue #16's
     * allocator derives a continuous load from the type catalog itself. Publishing the per-emitter
     * number here keeps that derivation honest without this system needing a ship handle it has no
     * other use for.
     *
     * @param ship the hull
     * @param now the current tick
     * @return the total watts this hull's emitters are asking for
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public int declareDemand(ShipKey ship, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(now, "now");
        Map<ComponentKey, Integer> asked = new LinkedHashMap<>();
        int total = 0;
        for (ComponentRecord record : emittersOf(ship)) {
            Optional<Resolved> resolved = resolve(ship, record);
            if (resolved.isEmpty()) {
                continue;
            }
            Resolved emitter = resolved.get();
            if (!emitter.state().mode().emitting()
                    || !operable(record.operatingState())
                    || emitter.healthPermille() < emitter.tuning().minimumHealthPermille()
                    || emitter.state().heat() >= emitter.tuning().heatLimit()
                    || emitter.tuning().powerDrawWatts() <= 0) {
                continue;
            }
            asked.put(record.key(), emitter.tuning().powerDrawWatts());
            total = Math.addExact(total, emitter.tuning().powerDrawWatts());
        }
        if (asked.isEmpty()) {
            demand.remove(ship);
        } else {
            demand.put(ship, Map.copyOf(asked));
        }
        return total;
    }

    /**
     * What one emitter is asking for, as of this tick's {@link #declareDemand}.
     *
     * @param ship the hull
     * @param emitter the emitter
     * @return the watts, zero when it is not currently a load
     */
    public int demandOf(ShipKey ship, ComponentKey emitter) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        return demand.getOrDefault(ship, Map.of()).getOrDefault(emitter, 0);
    }

    /**
     * Advances one hull's emitters: heat made, heat shed, and the one state change that can follow.
     *
     * <p>Heat is made only while an emitter is genuinely radiating — an emitter that is shed,
     * damaged past its floor, or in standby makes none — and cooling is shed unconditionally, so an
     * emitter that stops emitting recovers on its own schedule rather than on a crew's.
     *
     * <p><b>The one committed change is a thermal trip.</b> An emitter whose heat reaches its tuned
     * limit is commanded back to {@link EwarMode#STANDBY} and that mode change is committed through
     * {@link ComponentCommands}, because the mode is persisted state that an operator set and the
     * operator has to be able to see it was taken away. Nothing else is committed: a hot emitter
     * that has not tripped, and an idle one in standby, both write nothing at all. That matters
     * more than it looks — a component rewritten every tick bumps its revision and marks its ship
     * persistence-dirty forever, which is exactly the defect {@code LauncherSystem}'s magazine loop
     * documents. Comparing the commanded mode against the next one is the whole check.
     *
     * <p>A tripped emitter stays in standby until somebody commands it back. An emitter that
     * silently resumed the moment it cooled would make the heat limit a stutter rather than a
     * decision, and a crew would never learn their jammer had been over-run.
     *
     * @param ship the hull
     * @param now the current tick
     * @return how many of its emitters are radiating this tick
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public int solve(ShipKey ship, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(now, "now");
        beginTick(now);
        List<ComponentRecord> emitters = emittersOf(ship);
        List<Radiator> radiators = new ArrayList<>();
        Set<ComponentKey> live = new LinkedHashSet<>();
        for (ComponentRecord record : emitters) {
            live.add(record.key());
            Optional<Resolved> resolved = resolve(ship, record);
            if (resolved.isEmpty()) {
                continue;
            }
            advance(ship, record, resolved.get(), now).ifPresent(radiators::add);
        }
        runtime.retainOnly(ship, live);
        if (radiators.isEmpty()) {
            radiating.remove(ship);
        } else {
            radiating.put(ship, List.copyOf(radiators));
            // A solve after this tick's measurement invalidates it. beginTick only clears across a
            // tick boundary, so without this a hull solved after buildField ran would be a jammer
            // that radiates and yet appears in neither the field nor the overlay for that tick —
            // the same stale answer beginTick exists to prevent, arriving from the other side.
            measuredAt = Optional.empty();
        }
        return radiators.size();
    }

    /**
     * This tick's interference picture, measured from the hulls {@link #solve} has already visited.
     *
     * @param now the current tick
     * @return the field
     */
    public EwarField buildField(TickStamp now) {
        Objects.requireNonNull(now, "now");
        beginTick(now);
        measure(now);
        return measuredField;
    }

    /**
     * Installs this tick's barrage jamming into the sensor overlay.
     *
     * <p>This is the hardware ADR-0031 D15 built {@link SpoofOverlay} for and never had. A hull
     * running {@link EwarMode#BARRAGE} is harder to read, and how much harder depends on who is
     * looking: jamming falls off with range and respects the emitter's arc, so an observer
     * alongside and an observer at the edge of reach are not reading the same hull.
     *
     * <p>An earlier revision keyed the effect by the jamming hull alone and argued that raising
     * your own noise floor is a property of your hull rather than of whoever is looking at it. That
     * was wrong on its own terms: the same emitter's contribution to the interference field applied
     * both falloffs, so one emitter degraded a distant scan fully while telling that observer's
     * suite it was barely affected. Both halves now come from the one set of landed values {@link
     * #measure} computes, so they cannot disagree.
     *
     * <p>Barrage jamming caps depth and confidence and suppresses no field. That is the honest
     * shape of noise: it makes every reading worse without deciding which fact to hide, and an
     * emitter that could choose to hide the shield frequency while leaving the mass signature alone
     * would be doing something no noise source does.
     *
     * <p>Effects expire on the tick they were installed for, so a jammer that switches off, is
     * destroyed, or browns out stops protecting its hull on the next tick without anything having
     * to remember to revoke it. Call this before the sweep runs in the same tick.
     *
     * @param overlay the sensor overlay every observation passes through
     * @param now the current tick
     * @return how many effects were installed
     */
    public int installSpoofEffects(SpoofOverlay overlay, TickStamp now) {
        Objects.requireNonNull(overlay, "overlay");
        Objects.requireNonNull(now, "now");
        beginTick(now);
        measure(now);
        overlay.expire(now);
        int installed = 0;
        for (Map.Entry<SpoofEffect.Link, Integer> entry : barrageLanded.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            // The *aggregate* band this observer's own suite already reports, not this emitter's
            // landed permille. Which pairs get an effect is per emitter; how hard the effect bites
            // is the one number the observer was being told anyway.
            //
            // An adversarial review showed why. A cap derived from one emitter's landed strength
            // steps at a separation that is a strictly monotone function of that emitter's health,
            // so a victim who manoeuvres and bisects the boundary recovers SUBSYSTEM_HEALTH — a
            // DEEP, role-gated field — at BASIC with no grant, and the range to the emitter with
            // it. ADR-0040 D7 forbids exactly that. Banding coarsens a single measurement and does
            // nothing against a repeated one.
            //
            // Reading the aggregate closes it: the suite band is already on this observer's own
            // ScienceProjection every tick, so the overlay now discloses what they already had and
            // nothing further. It also makes the two halves of an emitter's effect agree by
            // construction rather than by arithmetic that happens to match.
            InterferenceBand band =
                    measuredField.bandAgainstSuite(entry.getKey().observerShip(), now);
            if (band == InterferenceBand.NONE) {
                continue;
            }
            overlay.apply(new SpoofEffect(
                    entry.getKey().observerShip(),
                    entry.getKey().target(),
                    tierCapFor(band),
                    Optional.empty(),
                    confidenceCapFor(band),
                    Set.of(),
                    now));
            installed++;
        }
        return installed;
    }

    /**
     * Forgets a hull that is no longer addressable at all.
     *
     * @param ship the hull
     * @return how many emitter entries were dropped
     */
    public int forgetShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        demand.remove(ship);
        radiating.remove(ship);
        return runtime.forgetShip(ship);
    }

    /**
     * How deep a scan of a barrage-jamming hull may still get.
     *
     * <p>The bands rather than the permille, so the cut points a crew is told about and the cut
     * points the simulation uses are the same three numbers.
     */
    /**
     * The best confidence a return off a jammed hull may carry, as a function of the band alone.
     *
     * <p>Derived from the band and never from the strength, and that is a confidentiality decision
     * rather than a modelling one. {@code SpoofOverlay} pins a return's confidence to this cap, and
     * a contact's confidence is an exact number on the wire for every observer at every tier. A cap
     * of {@code 1000 − strength} therefore published the emitter's source strength to anybody who
     * scanned the hull, and since base strength and mode multiplier are fixed catalog constants,
     * that strength divides out into the jammer component's exact health — a deep, role-gated
     * field, handed over at any tier with no role grant and no range term. An adversarial review
     * recovered it exactly.
     *
     * <p>Three values for three bands means the cap discloses the band and nothing else, and the
     * band is what the jammed crew is told anyway.
     *
     * @param band the interference this hull is radiating
     * @return the confidence ceiling a return off it may carry
     */
    private static Confidence confidenceCapFor(InterferenceBand band) {
        return new Confidence(switch (band) {
            case SEVERE -> 300;
            case MODERATE -> 550;
            case LIGHT -> 800;
            case NONE -> 1000;
        });
    }

    private static ScanTier tierCapFor(InterferenceBand band) {
        return switch (band) {
            case SEVERE -> ScanTier.BASIC;
            case MODERATE -> ScanTier.BETTER;
            default -> ScanTier.DEEP;
        };
    }

    /**
     * Drops last tick's measurements the first time a new tick asks for anything.
     *
     * <p>The field is rebuilt rather than updated, so carrying a radiator across a tick boundary
     * would be carrying a jammer that has since been shot off. Every entry point calls this, not
     * just {@link #solve}: a tick on which nothing was solved is a tick on which nothing is
     * radiating, and answering it out of last tick's measurements would be the same stale jammer
     * by another route.
     */
    private void beginTick(TickStamp now) {
        if (solvedAt.isPresent() && solvedAt.get().equals(now)) {
            return;
        }
        radiating.clear();
        barrageLanded.clear();
        measuredAt = Optional.empty();
        measuredField = EwarField.EMPTY;
        solvedAt = Optional.of(now);
    }

    private Optional<Radiator> advance(
            ShipKey ship, ComponentRecord record, Resolved emitter, TickStamp now) {
        EwarEmitterTuning tuning = emitter.tuning();
        EwarMode commanded = emitter.state().mode();
        int radiated = EwarMath.radiatedStrengthPermille(
                tuning,
                commanded,
                emitter.healthPermille(),
                power.servedWatts(ship, record.key()),
                emitter.state().heat(),
                operable(record.operatingState()));
        int made = radiated > 0 ? tuning.heatPerTickIn(commanded) : 0;
        int heat = Math.max(0, emitter.state().heat() + made - tuning.coolingPerTick());
        EwarMode next = heat >= tuning.heatLimit() && commanded.emitting()
                ? EwarMode.STANDBY
                : commanded;
        runtime.put(ship, record.key(), emitter.state().withHeat(heat).inMode(next));
        if (next != commanded) {
            commands.update(
                    ComponentCommandOrigin.SERVER,
                    record.key(),
                    ship,
                    record.revision(),
                    record.health(),
                    record.operatingState(),
                    Optional.of(emitter.extension().inMode(next)),
                    ComponentCause.EXPLICIT_MUTATION,
                    now);
            return Optional.empty();
        }
        if (radiated <= 0) {
            return Optional.empty();
        }
        return Optional.of(new Radiator(record.placement(), tuning, commanded, radiated));
    }

    /**
     * Measures every radiating hull against its neighbours, once per tick.
     *
     * <p>One pass feeds both consumers. The interference field and the sensor overlay are two
     * halves of the same emitter's effect, and they used to be computed separately: the field
     * applied range and aspect falloff, the overlay used raw source strength. The same jammer
     * therefore degraded a distant observer's scans exactly as much as an adjacent one's while
     * telling that observer's suite it was barely being touched. Deriving both from this one set of
     * landed values makes them agree by construction rather than by two call sites staying in step.
     *
     * <p>It also keeps the candidate query bounded at one per emitting hull per tick however many
     * consumers ask, which is the property {@code EwarSystemTest.theCandidateQueryIsBounded} pins.
     *
     * @param now the tick being measured
     */
    private void measure(TickStamp now) {
        if (measuredAt.isPresent() && measuredAt.get().equals(now)) {
            return;
        }
        barrageLanded.clear();
        EwarField.Builder builder = EwarField.builder(now);
        for (Map.Entry<ShipKey, List<Radiator>> entry : radiating.entrySet()) {
            measureAgainstNeighbours(entry.getKey(), entry.getValue(), builder);
        }
        measuredField = builder.build();
        measuredAt = Optional.of(now);
    }

    private void measureAgainstNeighbours(
            ShipKey emittingShip, List<Radiator> radiators, EwarField.Builder builder) {
        Optional<ShipFrame> frame = world.frameOf(emittingShip);
        if (frame.isEmpty()) {
            return;
        }
        int reach = 0;
        for (Radiator radiator : radiators) {
            reach = Math.max(reach, radiator.tuning().rangeMetresIn(radiator.mode()));
        }
        if (reach <= 0) {
            return;
        }
        // The emitting hull's world position; see SensorSweep for why not the model origin.
        WorldPoint anchor = frame.get().worldAnchor();
        List<SensorCandidate> affected =
                world.candidatesNear(emittingShip, anchor, reach, affectedHullsPerEmitter);
        for (SensorCandidate hull : affected) {
            if (hull.ship().equals(emittingShip)) {
                continue;
            }
            int barrage = 0;
            int targeted = 0;
            for (Radiator radiator : radiators) {
                int landed = radiator.landedOn(frame.get(), hull.position());
                if (landed <= 0) {
                    continue;
                }
                if (radiator.mode().degradesScans()) {
                    barrage = EwarMath.combine(barrage, landed);
                }
                if (radiator.mode().disruptsLocks()) {
                    targeted = EwarMath.combine(targeted, landed);
                }
            }
            if (barrage > 0) {
                builder.barrage(hull.ship(), barrage);
                // The same number the field just took, kept per (receiver, jammer) so the overlay
                // can degrade this observer's reading of this hull by what actually reached them.
                barrageLanded.merge(
                        new SpoofEffect.Link(hull.ship(), emittingShip), barrage,
                        EwarMath::combine);
            }
            if (targeted > 0) {
                for (ObserverId seat : seatsAboard.apply(hull.ship())) {
                    builder.targeted(seat, emittingShip, targeted);
                }
            }
        }
    }

    /**
     * One hull's emitters, from the capability index rather than from a scan over its components.
     *
     * <p>Both capabilities, in one deterministic order. A jammer array and a decoy launcher are
     * different hardware to everything downstream and identical to the thermal and power loop here,
     * which is the whole reason the loop is written once.
     */
    private List<ComponentRecord> emittersOf(ShipKey ship) {
        Map<ComponentKey, ComponentRecord> emitters = new LinkedHashMap<>();
        for (ComponentRecord record : components.byCapability(ship, EwarTypes.EWAR_EMITTER)) {
            emitters.put(record.key(), record);
        }
        // Keyed rather than concatenated: a future type that declared both capabilities would
        // otherwise be advanced twice in one tick and make double the heat for one emitter.
        for (ComponentRecord record : components.byCapability(ship, EwarTypes.EWAR_DECOY)) {
            emitters.put(record.key(), record);
        }
        List<ComponentRecord> ordered = new ArrayList<>(emitters.values());
        ordered.sort(Comparator.comparingLong(record -> record.key().value()));
        return ordered;
    }

    /**
     * An emitter whose type the catalog does not know, or whose extension is missing or of the
     * wrong shape, is skipped rather than given a default tuning — a silently defaulted emitter
     * would be a ship that appears to be jamming with hardware it does not have.
     */
    private Optional<Resolved> resolve(ShipKey ship, ComponentRecord record) {
        // The type's hardware in the emitter's own class (Issue #271), applied on top of the
        // lookup so a test's own hardware gets the same class scaling a shipped emitter does.
        Optional<EwarEmitterTuning> tuning = tunings.apply(record.typeId())
                .map(hardware -> hardware.inClass(record.grade()));
        if (tuning.isEmpty()) {
            return Optional.empty();
        }
        Optional<ComponentExtension> extension = record.extension();
        if (extension.isEmpty() || !(extension.get() instanceof EwarExtension emitter)) {
            return Optional.empty();
        }
        if (!EwarTypes.modeSupported(record.typeId(), record.grade(), emitter.mode())) {
            // A light jammer holding TARGETED, which only a hand-built record can: the command
            // path refuses it (EwarModeHandler). It radiates nothing rather than a mode its class
            // does not have, exactly as an emitter this catalog cannot name radiates nothing.
            return Optional.empty();
        }
        return Optional.of(new Resolved(
                tuning.get(),
                emitter,
                runtime.stateOf(ship, record.key(), emitter.mode()),
                healthPermille(record.health())));
    }

    private static boolean operable(ComponentOperatingState state) {
        return state == ComponentOperatingState.OPERATIONAL
                || state == ComponentOperatingState.DEGRADED;
    }

    private static int healthPermille(ComponentHealth health) {
        if (health.maximum() <= 0) {
            return 0;
        }
        long permille = (long) health.current() * 1000L / health.maximum();
        return (int) Math.max(0L, Math.min(1000L, permille));
    }

    /** One emitter resolved against everything that decides whether it works. */
    private record Resolved(
            EwarEmitterTuning tuning,
            EwarExtension extension,
            EwarEmitterRuntime.EmitterState state,
            int healthPermille) {
    }

    /** One emitter that is actually radiating this tick, with the geometry to place it. */
    private record Radiator(
            ComponentPlacement placement,
            EwarEmitterTuning tuning,
            EwarMode mode,
            int radiatedPermille) {

        int landedOn(ShipFrame frame, WorldPoint affected) {
            WorldPoint origin = placement.toWorld(frame);
            WorldVector boresight = placement.forwardInWorld(frame);
            return EwarMath.landedPermille(
                    radiatedPermille,
                    EwarMath.rangeFalloffPermille(
                            origin.distanceTo(affected), tuning.rangeMetresIn(mode)),
                    EwarMath.aspectFalloffPermille(
                            SensorGeometry.aspectDegrees(boresight, origin, affected),
                            tuning.arcDegreesIn(mode),
                            tuning.edgeStrengthPermille()));
        }
    }
}
