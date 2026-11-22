package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.atmosphere.AirlockRequestResult;
import dev.voidcraft.domain.atmosphere.DoorRequestResult;
import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.power.PowerCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.helm.HelmThrottle;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The "trigger a supported failure or test scenario" surface: every method calls a real {@code
 * *Commands} class with {@code SERVER} origin — the exact fault-injection lane those classes
 * already document (for example {@code ReactorCommands#injectCoolingDamage}) — and reports back
 * the fault code the domain returned when it refused.
 *
 * <p>{@code SERVER} is not a bypass. It is the same origin production automation and protection
 * systems use; the alternative, {@code CLIENT}, is the one that would go through the rate-limited,
 * lease-checked player lane this tooling is not trying to impersonate.
 */
final class DevMutations {

    /** SERVER-origin calls never need a real per-actor sequence; every call is independent. */
    private static final long SERVER_SEQUENCE = 1L;

    /** Stable trusted principal for explicitly configured server-side developer scenarios. */
    private static final ActorKey DEV_COMMAND_ACTOR = new ActorKey(1L);

    /** Distinct per-process intent sequence; commands may arrive more than once in one game tick. */
    private static final AtomicLong NEXT_HELM_SEQUENCE = new AtomicLong();

    /**
     * The lease id a developer grant binds control to.
     *
     * <p>Positive, because {@code HelmSystem.grant} refuses a non-positive one, and
     * deliberately not any id {@code StationProtocol} mints: this grant is not a station
     * lease and must not be mistaken for one by anything reading the token.
     */
    private static final long DEV_LEASE_ID = -1L >>> 1;

    private DevMutations() {
    }

    static String setBreaker(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey breaker, boolean closed) {
        PowerResult<Integer> result = ctx.powerCommands().setBreaker(
                PowerCommandOrigin.SERVER, ship, actor, breaker, closed, SERVER_SEQUENCE, ctx.tick());
        return "breaker " + breaker + (closed ? " closed" : " opened") + ": " + describe(result);
    }

    /**
     * Cycles one airlock, with the same server-origin grant {@code helmManeuver} uses.
     *
     * <p>It calls the subsystem directly, so it skips the whole ADR-0018 pipeline — authentication,
     * the submission budget, the replay watermark, payload shape, the lifecycle fence, the domain,
     * the lease, the station context, the exterior entitlement, and the audit. What it does not
     * skip is everything below that boundary: the interlock, the pump's watts, the conserved
     * transfer and the revision-fenced commit are the production path unchanged.
     */
    static String airlockCycle(
            DevCommandContext ctx, ShipHandle ship, ComponentKey controller, String side) {
        AirlockSide target;
        try {
            target = AirlockSide.valueOf(side.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DevCommandException(
                    "unknown airlock side '" + side + "'; expected interior or exterior");
        }
        AirlockRequestResult result =
                ctx.airlocks().requestCycle(ship, controller, target, ctx.tick());
        return "airlock " + controller + " -> " + target + ": "
                + result.fault().map(Enum::name).orElse("ACCEPTED");
    }

    /** Hand-cranks one door past its interlock, with the same server-origin grant. */
    static String airlockOverride(
            DevCommandContext ctx, ShipHandle ship, ComponentKey door) {
        DoorRequestResult result = ctx.doorOverride().overrideDoor(ship, door, ctx.tick());
        return "override " + door + ": " + result.fault().map(Enum::name).orElse("ACCEPTED");
    }

    static String setPriority(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey consumer, PowerPriority priority) {
        PowerResult<PowerPriority> result = ctx.allocationCommands().setPriority(
                PowerCommandOrigin.SERVER, ship, actor, consumer, priority, SERVER_SEQUENCE, ctx.tick());
        return "priority " + consumer + " -> " + priority + ": " + describe(result);
    }

    static String scram(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().scram(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "scram " + reactor + ": " + describe(result);
    }

    static String shutdown(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().shutdown(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "shutdown " + reactor + ": " + describe(result);
    }

    static String restart(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().restart(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "restart " + reactor + ": " + describe(result);
    }

    static String setTarget(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor, int targetWatts) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().setTarget(
                PowerCommandOrigin.SERVER, ship, actor, reactor, targetWatts, SERVER_SEQUENCE, ctx.tick());
        return "setTarget " + reactor + " -> " + targetWatts + "W: " + describe(result);
    }

    static String flushCoolant(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().flushCoolant(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "flushCoolant " + reactor + ": " + describe(result);
    }

    static String injectCoolingDamage(DevCommandContext ctx, ShipHandle ship, ComponentKey reactor, int permille) {
        PowerResult<ReactorMode> result =
                ctx.reactorCommands().injectCoolingDamage(PowerCommandOrigin.SERVER, ship, reactor, permille);
        return "injectCoolingDamage " + reactor + " -> " + permille + "‰: " + describe(result);
    }

    /**
     * Writes one actuator's power availability, and says out loud that the write is temporary.
     *
     * <p>{@code PowerAllocationSystem} owns this field: it rewrites every actuator's fraction from
     * the watts that actuator's network served, every tick, in P5. So this override survives
     * exactly until the next solve — which is what a developer needs to know before concluding
     * that setting it to 1.0 and still seeing {@code POWER_STARVED} means propulsion is broken.
     * The reply says so rather than leaving the reader to discover it from a second inspection.
     */
    static String setActuatorPowerFraction(
            DevCommandContext ctx, ShipKey ship, ComponentKey actuator, double fraction) {
        ComponentResult<ComponentRecord> result = ctx.propulsionCommands().setPowerFraction(
                PropulsionCommandOrigin.SERVER, actuator, ship, fraction, ctx.tick());
        if (!result.isAvailable()) {
            return "setPowerFraction " + actuator + " -> " + fraction + ": "
                    + result.fault().orElseThrow().code();
        }
        return "setPowerFraction " + actuator + " -> " + fraction + ": ok, state="
                + result.orElseThrow()
                + " (transient: the next P5 allocation overwrites this from served watts; to starve"
                + " an actuator for longer, cut its supply with 'power breaker')";
    }

    /**
     * The energy a bare {@code shield hit} carries when the operator names none: comfortably above
     * one default-tuned emitter's whole capacity, so a fixture rig visibly overloads rather than
     * producing a hit a reviewer has to squint at an inspector to find.
     */
    static final int DEFAULT_IMPACT_ENERGY = 120;

    /** A valid frequency is still required for this interior-origin blast. */
    private static final int DEV_DAMAGE_FREQUENCY_DECI_GHZ = 500;

    /**
     * Queues one server-authored interior blast through the live P7/P8 damage pipeline.
     *
     * <p>This is deliberately neither a component-registry write nor an external weapon hit. It
     * exercises the production damage resolver and commit path while representing a local failure,
     * so the fixture can test a damaged device without first having to collapse the real shield
     * enclosing it. It is deliberately a primary request with an interior origin: only the engine
     * can mint the privileged internal-secondary ingress from a committed volatile source cell.
     * The block and component are both mutated by the committed plan; a caller cannot choose a
     * component key or health value. The request names the stable developer automation principal,
     * so it remains subject to the real damage-claim policy: a server owner must explicitly
     * authorize {@code actor:1} for the target ship.
     */
    static String damageHit(DevCommandContext ctx, ShipHandle ship, WorldPoint impact, int energy) {
        Optional<Long> frameVersion = ctx.damageDriver().boundFrameVersion(ship);
        if (frameVersion.isEmpty()) {
            throw new DevCommandException("no damage frame is bound yet for " + ship + "; wait a tick and retry");
        }
        DamageRequest request = new DamageRequest(
                ship,
                frameVersion.orElseThrow(),
                impact,
                impact,
                Optional.empty(),
                energy,
                DEV_DAMAGE_FREQUENCY_DECI_GHZ,
                DamageKind.SECONDARY_BLAST,
                DamageIngress.PRIMARY,
                1,
                0,
                "devcommand:damage-hit",
                ctx.damageDriver().state().mintRequestSequence(ship.ship()),
                Optional.of(DamageProvenance.automation(DEV_COMMAND_ACTOR, ship.ship())));
        var result = ctx.damageDriver().submit(DamageOrigin.SERVER, request);
        if (!result.isAvailable()) {
            return "damage hit at " + impact + ": refused, " + result.fault().orElseThrow().code();
        }
        var queued = result.orElseThrow();
        return "damage hit at " + impact + ": queued " + queued.id()
                + " at local " + queued.localImpact().containingCell()
                + " for the next P7/P8 damage resolve";
    }

    static String shieldHit(
            DevCommandContext ctx,
            ShipHandle ship,
            WorldPoint impact,
            int incomingEnergy,
            int attackerFrequencyDeciGhz) {
        Optional<Long> frameVersion = ctx.shields().boundFrameVersion(ship);
        if (frameVersion.isEmpty()) {
            throw new DevCommandException("no shield frame is bound yet for " + ship + "; wait a tick and retry");
        }
        ShieldResult<ShieldHitPlan> resolved = ctx.shieldCommands().resolveImpact(
                ShieldCommandOrigin.SERVER,
                ship,
                frameVersion.get(),
                impact,
                Optional.empty(),
                Optional.empty(),
                ShieldHitCause.FIXTURE,
                "devcommand");
        if (!resolved.isAvailable()) {
            return "shield hit at " + impact + ": resolve refused, " + resolved.fault().orElseThrow().code();
        }
        ShieldResult<ShieldHitResult> committed = ctx.shieldCommands().commit(
                ShieldCommandOrigin.SERVER, ship, resolved.orElseThrow(), ctx.tick());
        if (!committed.isAvailable()) {
            return "shield hit at " + impact + ": commit refused, " + committed.fault().orElseThrow().code();
        }
        ShieldHitResult hit = committed.orElseThrow();
        // The classification above answers "which face, and where on it". This second step is the
        // Issue #22 energy resolution, and it is what makes the hit visible: it drains the region's
        // real charge, may collapse it through the Issue #21 path, and emits the committed impact
        // event the client renderer draws from. Both calls are SERVER origin; neither is reachable
        // from a client.
        ShieldResult<ShieldImpactOutcome> resolvedImpact = ctx.shieldPower().applyTestImpact(
                ship,
                hit.region(),
                Optional.of(hit.localImpact()),
                incomingEnergy,
                attackerFrequencyDeciGhz,
                ctx.tick());
        if (!resolvedImpact.isAvailable()) {
            return "shield hit at " + impact + ": classified " + hit.region()
                    + " but energy resolution refused, "
                    + resolvedImpact.fault().orElseThrow().code();
        }
        ShieldImpactOutcome outcome = resolvedImpact.orElseThrow();
        return "shield hit at " + impact + ": " + hit + "; energy=" + incomingEnergy
                + " attacker=" + attackerFrequencyDeciGhz + "dGHz bypass="
                + outcome.bypassPermille() + "\u2030 absorbed=" + outcome.absorbedEnergy()
                + " overflow=" + outcome.overflowEnergy() + " severity=" + outcome.severity()
                + (outcome.collapsedThisImpact() ? " COLLAPSED" : "")
                // The face as the hit left it, before the next tick's recharge: what an "inspect shield" a moment
                // later can no longer show on a face whose emitters refill it within a few ticks.
                + " charge=" + (long) Math.floor(outcome.next().charge()) + "/" + Math.round(outcome.next().capacity())
                + " emitters=" + outcome.next().emitters().size();
    }

    /**
     * The attacker frequency a bare {@code shield hit} uses: the end of the fixed design range
     * furthest from the region's own commanded target, so the match is deliberately poor and most
     * of the stimulus lands on the shield instead of bypassing it. A developer who wants to watch
     * a good match bypass instead passes an explicit value.
     *
     * @param ctx the live context
     * @param ship the ship
     * @return a frequency inside the design range
     */
    static int defaultAttackerFrequency(DevCommandContext ctx, ShipHandle ship) {
        ShieldResult<ShieldBankSnapshot> bank = ctx.shields().snapshot(ship.ship());
        int midpoint = (ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) / 2;
        if (!bank.isAvailable()) {
            return ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ;
        }
        int highestTarget = bank.orElseThrow().regions().values().stream()
                .mapToInt(ShieldRegionState::targetFrequencyDeciGhz)
                .max()
                .orElse(ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ);
        return highestTarget <= midpoint
                ? ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ
                : ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ;
    }

    /**
     * Takes the stick with a server-origin grant and holds one full-deflection maneuver.
     *
     * <p><b>What this is for, and what it deliberately is not.</b> The Helm console is the
     * operator surface: it opens a station session, acquires a control lease, and submits its
     * intent through {@code StationCommandBus}. That whole path needs a real player standing
     * within reach of a console block, which a dedicated server driven from its own terminal does
     * not have — so without this there is no way to fly a ship without a client, and no way for
     * {@code scripts/helm-flight-smoke.sh} to observe a real hull actually move.
     *
     * <p>So this reaches {@link HelmCommands} with {@code SERVER} origin, exactly as
     * {@code DevCommandFixtureHarness} does and exactly what {@code HelmCommandOrigin.SERVER} is
     * documented for ("an authoritative server-side grant, revoke, disconnect, or test fixture").
     * It <b>bypasses the station lease and nothing else</b>: the intent still goes through
     * {@code HelmSystem}'s token, sequence, and rate checks, {@code FlightController} still turns
     * it into an acceleration request, {@code ControlAllocator} is still the only thing that turns
     * that into force, and P10 still publishes it. Nothing here writes a velocity, a throttle, or
     * a wrench. The station half is proved by {@code HelmForwardPublishedWrenchTest} instead, and
     * a console operator is unaffected — a stick taken here is taken visibly, and the reply says
     * so.
     *
     * @param ctx the dev context
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param maneuver one of the named presets
     * @return what happened
     */
    static String helmManeuver(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, String maneuver) {
        HelmIntent intent = intentFor(maneuver);
        TickStamp now = ctx.tick();
        Optional<ControlToken> held = ctx.helmCommands().tokenOf(ship.ship());
        boolean granted = false;
        if (held.isEmpty() || !held.get().holder().equals(actor)) {
            HelmResult<ControlToken> grant = takeStick(ctx, ship, actor, now);
            if (!grant.isAvailable()) {
                return "refused, " + grant.fault().orElseThrow().code();
            }
            granted = true;
            held = Optional.of(grant.orElseThrow());
        }
        // A tick is not an intent sequence: two command leaves can execute during one game tick.
        // The bridge uses the same process-wide monotonic source; a new grant resets the session
        // watermark to zero, so this remains valid across a developer takeover.
        HelmResult<HelmIntent> submitted = ctx.helmCommands().submitIntent(
                HelmCommandOrigin.SERVER, ship, actor, held.orElseThrow().id(),
                NEXT_HELM_SEQUENCE.incrementAndGet(), intent, now);
        if (!submitted.isAvailable()) {
            return "refused, " + submitted.fault().orElseThrow().code();
        }
        return "ok, holding " + maneuver + " on " + ship.ship()
                + (granted ? " (took the stick with a server grant)" : "")
                + "; the stick is held until another maneuver replaces it. This bypasses the"
                + " station lease a console would hold — see 'inspect flight' for what it does.";
    }

    /**
     * A server-origin grant of the Helm token to the developer. A grant clears whatever stick the
     * previous holder was flying and releases any autopilot it had engaged, which is the same thing
     * a station takeover does, so every caller says so out loud rather than doing it quietly.
     */
    private static HelmResult<ControlToken> takeStick(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, TickStamp now) {
        return ctx.helmCommands().grant(HelmCommandOrigin.SERVER, ship, actor, DEV_LEASE_ID, now);
    }

    /** The token the developer holds, taking it with a server grant when someone else holds it. */
    private static HelmResult<ControlToken> developerToken(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, TickStamp now) {
        Optional<ControlToken> held = ctx.helmCommands().tokenOf(ship.ship());
        if (held.isPresent() && held.get().holder().equals(actor)) {
            return HelmResult.of(held.get());
        }
        return takeStick(ctx, ship, actor, now);
    }

    /**
     * Sets the Helm throttle lever (Issue #283), with the same server-origin grant
     * {@link #helmManeuver} uses and bypassing the same station lease and nothing else: the lever is
     * {@code HelmSystem}'s own, and {@code FlightController} scales the stick by it exactly as it
     * does for a console's {@code helm.set_throttle}.
     *
     * @param ctx the dev context
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param percent the lever's position, 0 to 100
     * @return what happened
     */
    static String helmThrottle(DevCommandContext ctx, ShipHandle ship, ActorKey actor, int percent) {
        if (percent < 0 || percent > 100) {
            throw new DevCommandException("throttle is a percentage from 0 to 100, got " + percent);
        }
        TickStamp now = ctx.tick();
        HelmResult<ControlToken> token = developerToken(ctx, ship, actor, now);
        if (!token.isAvailable()) {
            return "refused, " + token.fault().orElseThrow().code();
        }
        HelmResult<HelmThrottle> set = ctx.helmCommands().setThrottle(
                HelmCommandOrigin.SERVER, ship, actor, token.orElseThrow().id(),
                new HelmThrottle(percent * 10), now);
        if (!set.isAvailable()) {
            return "refused, " + set.fault().orElseThrow().code();
        }
        return "ok, throttle " + percent + "% on " + ship.ship()
                + "; every maneuver's stick is scaled by it, weight support is not. This bypasses the"
                + " station lease a console would hold.";
    }

    /**
     * Sets how hover flies Up and Down (ADR-0064 Amendment 1), with the same server-origin grant {@link #helmManeuver}
     * uses and bypassing the same station lease and nothing else, as a console's {@code helm.set_vertical_mode} does.
     *
     * @param ctx the dev context
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param mode {@code full} or {@code fine}
     * @return what happened
     */
    static String helmVertical(DevCommandContext ctx, ShipHandle ship, ActorKey actor, String mode) {
        dev.voidcraft.model.helm.HoverVertical vertical;
        try {
            vertical = dev.voidcraft.model.helm.HoverVertical.valueOf(mode.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DevCommandException("vertical is full or fine, got " + mode);
        }
        TickStamp now = ctx.tick();
        HelmResult<ControlToken> token = developerToken(ctx, ship, actor, now);
        if (!token.isAvailable()) {
            return "refused, " + token.fault().orElseThrow().code();
        }
        HelmResult<dev.voidcraft.model.helm.HoverVertical> set = ctx.helmCommands().setVertical(
                HelmCommandOrigin.SERVER, ship, actor, token.orElseThrow().id(), vertical, now);
        if (!set.isAvailable()) {
            return "refused, " + set.fault().orElseThrow().code();
        }
        return "ok, vertical " + vertical + " on " + ship.ship()
                + (vertical == dev.voidcraft.model.helm.HoverVertical.FULL
                ? "; Up and Down ask for her full lift and downward thrust" : "; Up and Down fly a steady 10 m/s")
                + ". This bypasses the station lease a console would hold.";
    }

    /**
     * Moves the Helm's power distribution (ADR-0098) with the same server-origin grant
     * {@link #helmManeuver} uses and bypassing the same station lease and nothing else: the
     * distribution is {@code HelmSystem}'s own and every consumer (the shields' recharge demand, the
     * weapons' charge demand, the propulsion samples and the stick) reads it from there exactly as it
     * does after a console's {@code helm.set_power_distribution}.
     *
     * @param ctx the dev context
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param family engines, shields, weapons or balance
     * @param pips the family's pips, 2 to 8
     * @return what happened
     */
    static String helmPower(DevCommandContext ctx, ShipHandle ship, ActorKey actor, String family, int pips) {
        Optional<dev.voidcraft.model.power.PowerFamily> chosen;
        if (family.equals("balance")) {
            chosen = Optional.empty();
        } else {
            try {
                chosen = Optional.of(dev.voidcraft.model.power.PowerFamily.valueOf(
                        family.toUpperCase(java.util.Locale.ROOT)));
            } catch (IllegalArgumentException unknown) {
                throw new DevCommandException("power is engines, shields, weapons or balance, got " + family);
            }
            if (pips < dev.voidcraft.model.power.PowerDistribution.MIN_PIPS
                    || pips > dev.voidcraft.model.power.PowerDistribution.MAX_PIPS) {
                throw new DevCommandException("a family holds " + dev.voidcraft.model.power.PowerDistribution.MIN_PIPS
                        + " to " + dev.voidcraft.model.power.PowerDistribution.MAX_PIPS + " pips, got " + pips);
            }
        }
        TickStamp now = ctx.tick();
        Optional<ControlToken> heldBefore = ctx.helmCommands().tokenOf(ship.ship());
        boolean tookStick = heldBefore.isEmpty() || !heldBefore.get().holder().equals(actor);
        HelmResult<ControlToken> token = developerToken(ctx, ship, actor, now);
        if (!token.isAvailable()) {
            return "refused, " + token.fault().orElseThrow().code();
        }
        dev.voidcraft.model.power.PowerDistribution current = ctx.helmCommands().distributionOf(ship.ship());
        dev.voidcraft.model.power.PowerDistribution next = chosen
                .map(value -> current.with(value, pips))
                .orElse(dev.voidcraft.model.power.PowerDistribution.BALANCED);
        HelmResult<dev.voidcraft.model.power.PowerDistribution> set = ctx.helmCommands().setPowerDistribution(
                HelmCommandOrigin.SERVER, ship, actor, token.orElseThrow().id(), next, now);
        if (!set.isAvailable()) {
            return "refused, " + set.fault().orElseThrow().code();
        }
        dev.voidcraft.model.power.PowerDistribution held = set.orElseThrow();
        return "ok, power E" + held.engines() + " S" + held.shields() + " W" + held.weapons() + " on "
                + ship.ship() + " (factors x" + held.factor(dev.voidcraft.model.power.PowerFamily.ENGINES)
                + " engines, x" + held.factor(dev.voidcraft.model.power.PowerFamily.SHIELDS) + " shields, x"
                + held.factor(dev.voidcraft.model.power.PowerFamily.WEAPONS) + " weapons)"
                + (tookStick ? " (took the stick with a server grant, which cleared the previous holder's stick"
                        + " and autopilot)" : "")
                + ". This bypasses the station lease a console would hold.";
    }

    /**
     * Engages or releases the autopilot (Issue #283), with the same server-origin grant and lease
     * bypass as {@link #helmManeuver}. The autopilot then moves the stick through the production
     * flight controller, allocator and P10, exactly as a console's {@code nav.set_autopilot} does.
     *
     * <p>{@code approach} and {@code follow} need a navigation target, and a server grant has no
     * seat and so no sensor picture of its own. They use the target a crew member seated at this
     * ship's Helm console has selected with <i>Next contact</i> — the same selection, belief and
     * disclosure a console's own Approach key would use — and are refused when nobody has.
     *
     * @param ctx the dev context
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param mode off, hold, goto, approach or follow
     * @param waypoint the world waypoint, for goto only
     * @return what happened
     */
    static String helmAutopilot(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, String mode, Optional<WorldPoint> waypoint) {
        AutopilotOrder order;
        try {
            order = switch (mode.toLowerCase(Locale.ROOT)) {
                case "off" -> AutopilotOrder.OFF;
                case "hold" -> AutopilotOrder.HOLD;
                case "cruise" -> AutopilotOrder.CRUISE;
                case "goto" -> AutopilotOrder.goTo(waypoint.orElseThrow(
                        () -> new DevCommandException("goto needs a waypoint: goto <x> <y> <z>")));
                case "approach" -> AutopilotOrder.approach(
                        AutopilotOrder.DEFAULT_STANDOFF_METRES);
                case "follow" -> AutopilotOrder.follow(
                        AutopilotOrder.DEFAULT_STANDOFF_METRES);
                default -> throw new DevCommandException(
                        "unknown autopilot mode '" + mode + "'; expected off, hold, goto, approach, follow or cruise");
            };
        } catch (IllegalArgumentException outside) {
            throw new DevCommandException("refused: " + outside.getMessage());
        }
        Optional<AutopilotTarget> target = Optional.empty();
        if (order.mode().needsTarget()) {
            target = ctx.navigation().flatMap(navigation -> navigation.selectedAboard(
                    ship.ship(), StationRoles.HELM));
            if (target.isEmpty()) {
                return "refused, no Helm seat aboard " + ship.ship() + " has a navigable contact selected;"
                        + " sit at her Helm console and press NEXT CONTACT first";
            }
        }
        TickStamp now = ctx.tick();
        HelmResult<ControlToken> token = developerToken(ctx, ship, actor, now);
        if (!token.isAvailable()) {
            return "refused, " + token.fault().orElseThrow().code();
        }
        HelmResult<AutopilotOrder> ordered = ctx.helmCommands().orderAutopilot(
                HelmCommandOrigin.SERVER, ship, actor, token.orElseThrow().id(), order, target, now);
        if (!ordered.isAvailable()) {
            return "refused, " + ordered.fault().orElseThrow().code();
        }
        return "ok, autopilot " + order.mode() + " on " + ship.ship()
                + order.waypoint().map(point -> String.format(Locale.ROOT, " to (%.1f, %.1f, %.1f)",
                        point.x(), point.y(), point.z())).orElse("")
                + target.map(chosen -> " on contact #" + chosen.contact().value()).orElse("")
                + "; any maneuver releases it. This bypasses the station lease a console would hold —"
                + " see 'inspect flight' line 1a for what it is doing.";
    }

    /**
     * The same presets the console's keys carry.
     *
     * <p>Written out here rather than read from {@code HelmManeuvers}, which lives in
     * {@code voidcraft-adapter-fabric} and is not on this module's classpath. That makes the two
     * lists able to drift, and a smoke run flying a preset no console produces would still be
     * green — so {@code DevHelmManeuverParityTest} pins them equal instead.
     *
     * @param maneuver the named preset
     * @return the intent to hold
     */
    static HelmIntent intentFor(String maneuver) {
        return switch (maneuver) {
            case "forward" -> translate(0, 0, 1);
            case "back" -> translate(0, 0, -1);
            case "up" -> translate(0, 1, 0);
            case "down" -> translate(0, -1, 0);
            // Right-handed ship axes with the bow at +Z: port is +X, and a turn to port is +Y (ADR-0062).
            case "port" -> translate(1, 0, 0);
            case "starboard" -> translate(-1, 0, 0);
            case "yawleft" -> rotate(0, 1, 0);
            case "yawright" -> rotate(0, -1, 0);
            // Right-handed: a positive turn about +X drops the bow, about +Z lifts the port side.
            case "pitchup" -> rotate(-1, 0, 0);
            case "pitchdown" -> rotate(1, 0, 0);
            case "rollleft" -> rotate(0, 0, -1);
            case "rollright" -> rotate(0, 0, 1);
            case "stop" -> new HelmIntent(
                    ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                    0.0, AssistFlags.HOVER, false);
            case "estop" -> new HelmIntent(
                    ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                    0.0, AssistFlags.HOVER, true);
            // Not a console key: the stick released with weight support off, as a helm nobody has
            // touched is. A hull that is flying falls; one on the ground settles onto it.
            case "idle" -> HelmIntent.IDLE;
            default -> throw new DevCommandException("unknown maneuver '" + maneuver
                    + "'; expected forward, back, up, down, port, starboard, yawleft, yawright,"
                    + " pitchup, pitchdown, rollleft, rollright, stop, estop, or idle");
        };
    }

    private static HelmIntent translate(double x, double y, double z) {
        return new HelmIntent(
                new ModelVector(x, y, z), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.HOVER, false);
    }

    private static HelmIntent rotate(double pitch, double yaw, double roll) {
        return new HelmIntent(
                ModelVector.ZERO, new ModelVector(pitch, yaw, roll), Optional.empty(), Optional.empty(),
                1.0, AssistFlags.HOVER, false);
    }

    private static String describe(PowerResult<?> result) {
        if (result.isAvailable()) {
            return "ok, value=" + result.orElseThrow();
        }
        PowerFault fault = result.fault().orElseThrow();
        return "refused, " + fault.code();
    }
}
